#![cfg_attr(
    not(test),
    deny(clippy::unwrap_used, clippy::expect_used, clippy::panic)
)]

use std::ops::Range;

use pulldown_cmark::{CodeBlockKind, Event, HeadingLevel, Options, Parser, Tag, TagEnd};

use crate::types::{FfiMdBlock, FfiMdBlockList, FfiMdInline, FfiMdInlineList, FfiMdTableRow};

/// Incremental CommonMark + GFM Table + Math lexer built on `pulldown-cmark`.
///
/// Commits completed top-level blocks at provably safe boundaries so streaming parses only the
/// active tail in O(tail) time while guaranteeing exact equivalence with single-pass parsing on
/// [`MarkdownLexer::finish`].
#[derive(Debug, Default)]
pub struct MarkdownLexer {
    committed_blocks: Vec<FfiMdBlock>,
    immutable_block_count: usize,
    committed_text: String,
    committed_has_bracket: bool,
    pending: String,
    // A conservative fast path for an initial plain paragraph only. Once Markdown
    // syntax or a newline arrives, permanently fall back to the full parser.
    plain_ineligible: bool,
    // Initial unindented, language-free backtick fence. 0..=3 matches the
    // opening bytes, 4 is its body, 5 permanently falls back to the parser.
    simple_fence_state: u8,
    simple_fence_line_start: bool,
    scan_pos: usize,
    // Start searching here on the next append; scan_pos still marks the start of the
    // incomplete line so it can be interpreted in full once a newline arrives.
    newline_search_pos: usize,
    in_fence: Option<(u8, usize)>,
    in_math: bool,
    saw_multiline_html: bool,
    pending_in_html_until_blank: bool,
    pending_has_container: bool,
    pending_para_has_bracket: bool,
    pending_has_link_def: bool,
    pending_has_content: bool,
    last_blank_end: Option<usize>,
    #[cfg(test)]
    total_bytes_parsed: usize,
    #[cfg(test)]
    total_bytes_scanned: usize,
}

impl MarkdownLexer {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn append(&mut self, chunk: &str) -> Vec<FfiMdBlock> {
        if !chunk.is_empty() {
            for ch in chunk.chars() {
                match self.simple_fence_state {
                    0..=3 if ch == ['`', '`', '`', '\n'][self.simple_fence_state as usize] => {
                        self.simple_fence_state += 1;
                        if self.simple_fence_state == 4 {
                            self.simple_fence_line_start = true;
                        }
                    }
                    4 if !matches!(ch, '`' | '\r' | '\0')
                        && !(self.simple_fence_line_start && matches!(ch, ' ' | '\t')) =>
                    {
                        self.simple_fence_line_start = ch == '\n';
                    }
                    _ => self.simple_fence_state = 5,
                }
            }
            if self.pending.is_empty() && !chunk.chars().next().is_some_and(char::is_alphabetic) {
                self.plain_ineligible = true;
            }
            if !chunk.chars().all(is_plain_paragraph_char) {
                self.plain_ineligible = true;
            }
            self.pending.push_str(chunk);
            self.advance_scanner(false);
        }
        let mut snapshot = self.committed_blocks.clone();
        if !self.pending.is_empty() {
            if self.simple_fence_state == 4 {
                snapshot.push(FfiMdBlock::CodeBlock {
                    language: None,
                    code: self.pending[4..].to_owned(),
                    closed: false,
                });
            } else if !self.plain_ineligible {
                let text = self.pending.trim_end_matches(' ');
                snapshot.push(FfiMdBlock::Paragraph {
                    inlines: vec![FfiMdInline::Text {
                        text: text.to_owned(),
                    }],
                });
            } else {
                #[cfg(test)]
                {
                    self.total_bytes_parsed += self.pending.len();
                }
                snapshot.extend(parse_markdown(&self.pending));
            }
        }
        snapshot
    }

    pub fn finish(&mut self) -> Vec<FfiMdBlock> {
        // A subsequent append is no longer the beginning of the document.
        self.simple_fence_state = 5;
        if !self.pending.is_empty() {
            self.advance_scanner(true);
            let tail = std::mem::take(&mut self.pending);
            #[cfg(test)]
            {
                self.total_bytes_parsed += tail.len();
            }
            self.record_committed_text(&tail);
            self.committed_blocks.extend(parse_markdown(&tail));
            self.reset_pending_state();
        }
        self.committed_blocks.clone()
    }

    fn record_committed_text(&mut self, segment: &str) {
        if !self.committed_has_bracket {
            if segment.contains('[') {
                self.committed_has_bracket = true;
                self.immutable_block_count = self.committed_blocks.len();
                self.committed_text.push_str(segment);
            }
        } else {
            self.committed_text.push_str(segment);
        }
    }

    fn reset_pending_state(&mut self) {
        self.scan_pos = 0;
        self.newline_search_pos = 0;
        self.in_fence = None;
        self.in_math = false;
        self.saw_multiline_html = false;
        self.pending_in_html_until_blank = false;
        self.pending_has_container = false;
        self.pending_para_has_bracket = false;
        self.pending_has_link_def = false;
        self.pending_has_content = false;
        self.last_blank_end = None;
    }

    fn advance_scanner(&mut self, eof: bool) {
        let mut candidate_splits: Vec<usize> = Vec::new();
        let mut trigger_full_reparse = false;

        let mut pos = self.scan_pos;
        let mut search_pos = self.newline_search_pos;
        loop {
            let next_newline = self.pending[search_pos..].find('\n');
            #[cfg(test)]
            {
                self.total_bytes_scanned += next_newline
                    .map(|offset| offset + 1)
                    .unwrap_or(self.pending.len() - search_pos);
            }
            let Some(rel_nl) = next_newline else {
                break;
            };
            let newline_pos = search_pos + rel_nl;
            let line_end = newline_pos + 1;
            let raw_line = &self.pending[pos..newline_pos];
            search_pos = line_end;
            let line = raw_line.strip_suffix('\r').unwrap_or(raw_line);
            pos = line_end;

            if let Some((fc, flen)) = self.in_fence {
                if self.pending_has_container {
                    if starts_multiline_html(line) {
                        self.saw_multiline_html = true;
                    }
                    if looks_like_link_ref_def(line, true) {
                        self.pending_has_link_def = true;
                        candidate_splits.clear();
                        if self.committed_has_bracket && !self.committed_text.is_empty() {
                            trigger_full_reparse = true;
                            break;
                        }
                    }
                }
                if is_closing_fence(line, fc, flen) {
                    self.in_fence = None;
                }
                self.pending_has_content = true;
                continue;
            }

            if self.in_math {
                if starts_multiline_html(line) {
                    self.saw_multiline_html = true;
                }
                if starts_html_line(line) {
                    self.pending_in_html_until_blank = true;
                }
                let trimmed = line.trim();
                let allow_indented = self.pending_has_container || self.pending_para_has_bracket;
                if trimmed.is_empty() {
                    self.pending_para_has_bracket = false;
                    self.pending_in_html_until_blank = false;
                } else if looks_like_link_ref_def(line, allow_indented) {
                    self.pending_has_link_def = true;
                    candidate_splits.clear();
                    if self.committed_has_bracket && !self.committed_text.is_empty() {
                        trigger_full_reparse = true;
                        break;
                    }
                }
                if count_double_dollar(line) % 2 == 1 {
                    self.in_math = false;
                }
                if !trimmed.is_empty() && line.contains('[') {
                    self.pending_para_has_bracket = true;
                }
                self.pending_has_content = true;
                continue;
            }

            let trimmed = line.trim();
            if trimmed.is_empty() {
                if self.pending_has_content {
                    self.last_blank_end = Some(line_end);
                }
                self.pending_para_has_bracket = false;
                self.pending_in_html_until_blank = false;
                continue;
            }

            // A retroactive link reference definition can alter earlier `[label]` blocks.
            let allow_indented = self.pending_has_container || self.pending_para_has_bracket;
            if looks_like_link_ref_def(line, allow_indented) {
                self.pending_has_link_def = true;
                candidate_splits.clear();
                if self.committed_has_bracket && !self.committed_text.is_empty() {
                    trigger_full_reparse = true;
                    break;
                }
            }

            if let Some(split) = self.last_blank_end {
                if !self.saw_multiline_html
                    && !self.pending_has_link_def
                    && is_safe_commit_trigger(line)
                {
                    candidate_splits.push(split);
                }
                self.last_blank_end = None;
            }

            if starts_multiline_html(line) {
                self.saw_multiline_html = true;
            }
            if starts_html_line(line) {
                self.pending_in_html_until_blank = true;
            }
            if !self.pending_has_container {
                let (_, qd, li) = strip_opening_container(line);
                if qd > 0 || li > 0 || starts_tab_or_empty_list_marker(line) {
                    self.pending_has_container = true;
                }
            }

            if !self.saw_multiline_html {
                if let Some(fence) = parse_opening_fence(line) {
                    if self.pending_in_html_until_blank {
                        self.saw_multiline_html = true;
                    } else {
                        self.in_fence = Some(fence);
                    }
                } else if count_double_dollar(line) % 2 == 1 {
                    if self.pending_in_html_until_blank {
                        self.saw_multiline_html = true;
                    } else {
                        self.in_math = true;
                    }
                }
            }
            if self.in_fence.is_none() && line.contains('[') {
                self.pending_para_has_bracket = true;
            }

            self.pending_has_content = true;
        }
        self.scan_pos = pos;
        self.newline_search_pos = self.pending.len();

        // At EOF, inspect an unterminated trailing line for a retroactive link ref definition.
        let can_exit_fence = self.in_fence.is_none() || self.pending_has_container;
        if eof && !trigger_full_reparse && pos < self.pending.len() && can_exit_fence {
            let tail_line = self.pending[pos..]
                .strip_suffix('\r')
                .unwrap_or(&self.pending[pos..]);
            let allow_indented = self.pending_has_container || self.pending_para_has_bracket;
            if looks_like_link_ref_def(tail_line, allow_indented) {
                self.pending_has_link_def = true;
                candidate_splits.clear();
                if self.committed_has_bracket && !self.committed_text.is_empty() {
                    trigger_full_reparse = true;
                }
            }
        }

        if trigger_full_reparse {
            let mut full = std::mem::take(&mut self.committed_text);
            full.push_str(&self.pending);
            self.committed_blocks.truncate(self.immutable_block_count);
            self.committed_has_bracket = false;
            self.pending = full;
            self.reset_pending_state();
            self.pending_has_link_def = true;
            return;
        }

        let mut commit_at: Option<(usize, Vec<FfiMdBlock>)> = None;
        for split in candidate_splits.into_iter().rev() {
            let prefix = &self.pending[..split];
            #[cfg(test)]
            {
                self.total_bytes_parsed += prefix.len();
            }
            let parsed = parse_markdown(prefix);
            if !ends_with_unclosed_code_block(&parsed) {
                commit_at = Some((split, parsed));
                break;
            }
        }

        if let Some((split, parsed)) = commit_at {
            let rest = self.pending.split_off(split);
            let prefix = std::mem::replace(&mut self.pending, rest);
            self.record_committed_text(&prefix);
            self.committed_blocks.extend(parsed);
            self.reset_pending_state();
            self.advance_scanner(eof);
        }
    }
}

// These punctuation marks cannot introduce Markdown inline syntax without characters that
// force the full parser (such as brackets, backslashes, ampersands or angle brackets).
// Newlines and leading punctuation are also excluded by the caller.
fn is_plain_paragraph_char(c: char) -> bool {
    c.is_alphanumeric() || c == ' ' || ".,!?;:'\"()-/".contains(c)
}

fn markdown_options() -> Options {
    Options::ENABLE_TABLES | Options::ENABLE_MATH
}

/// Parses a complete Markdown document into contract-aligned [`FfiMdBlock`] nodes.
pub fn parse_markdown(src: &str) -> Vec<FfiMdBlock> {
    if src.is_empty() {
        return Vec::new();
    }
    let parser = Parser::new_ext(src, markdown_options()).into_offset_iter();
    let mut builder = AstBuilder::new(src);
    for (event, range) in parser {
        builder.handle(event, range);
    }
    builder.finish()
}

fn is_safe_commit_trigger(line: &str) -> bool {
    let Some(first) = line.chars().next() else {
        return false;
    };
    if first.is_alphabetic() {
        return true;
    }
    if first == '#' {
        let hashes = line.bytes().take_while(|&b| b == b'#').count();
        if (1..=6).contains(&hashes) {
            return matches!(line.as_bytes().get(hashes), None | Some(b' ' | b'\t'));
        }
    }
    false
}

fn strip_up_to_three_spaces(line: &str) -> Option<&str> {
    let bytes = line.as_bytes();
    let mut i = 0;
    while i < bytes.len() && i < 3 && bytes[i] == b' ' {
        i += 1;
    }
    if bytes.get(i) == Some(&b' ') || bytes.get(i) == Some(&b'\t') {
        return None;
    }
    Some(&line[i..])
}

fn parse_opening_fence(line: &str) -> Option<(u8, usize)> {
    let rest = strip_up_to_three_spaces(line)?;
    let first = *rest.as_bytes().first()?;
    if first != b'`' && first != b'~' {
        return None;
    }
    let count = rest.bytes().take_while(|&b| b == first).count();
    if count < 3 {
        return None;
    }
    let info = &rest[count..];
    if first == b'`' && info.as_bytes().contains(&b'`') {
        return None;
    }
    Some((first, count))
}

fn is_closing_fence(line: &str, fc: u8, min_len: usize) -> bool {
    let Some(rest) = strip_up_to_three_spaces(line) else {
        return false;
    };
    let count = rest.bytes().take_while(|&b| b == fc).count();
    count >= min_len && rest[count..].bytes().all(|b| b == b' ' || b == b'\t')
}

fn count_double_dollar(line: &str) -> usize {
    let bytes = line.as_bytes();
    let mut count = 0;
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'\\' {
            i += 2;
            continue;
        }
        if bytes[i] == b'`' {
            let tick_start = i;
            while i < bytes.len() && bytes[i] == b'`' {
                i += 1;
            }
            let ticks = i - tick_start;
            // Skip inline code span if a matching closing backtick run exists on the same line.
            let mut j = i;
            while j < bytes.len() {
                if bytes[j] == b'`' {
                    let close_start = j;
                    while j < bytes.len() && bytes[j] == b'`' {
                        j += 1;
                    }
                    if j - close_start == ticks {
                        i = j;
                        break;
                    }
                } else {
                    j += 1;
                }
            }
            continue;
        }
        if i + 1 < bytes.len() && bytes[i] == b'$' && bytes[i + 1] == b'$' {
            count += 1;
            i += 2;
        } else {
            i += 1;
        }
    }
    count
}

fn starts_tab_or_empty_list_marker(line: &str) -> bool {
    let trimmed = line.trim_start_matches(' ');
    if matches!(trimmed, "-" | "*" | "+")
        || trimmed.starts_with("-\t")
        || trimmed.starts_with("*\t")
        || trimmed.starts_with("+\t")
    {
        return true;
    }
    let digits = trimmed.bytes().take_while(u8::is_ascii_digit).count();
    if (1..=9).contains(&digits) {
        let rest = &trimmed[digits..];
        return matches!(rest, "." | ")") || rest.starts_with(".\t") || rest.starts_with(")\t");
    }
    false
}

fn looks_like_link_ref_def(line: &str, in_container: bool) -> bool {
    if !line.contains("]:") {
        return false;
    }
    if in_container || starts_tab_or_empty_list_marker(line) {
        return true;
    }
    let (inner, qd, li) = strip_opening_container(line);
    if qd > 0 || li > 0 {
        return true;
    }
    strip_up_to_three_spaces(inner).is_some()
}

fn starts_html_line(line: &str) -> bool {
    strip_up_to_three_spaces(line).is_some_and(|rest| rest.starts_with('<'))
}

fn starts_multiline_html(line: &str) -> bool {
    let Some(rest) = strip_up_to_three_spaces(line) else {
        return false;
    };
    let lower = rest.to_ascii_lowercase();
    lower.starts_with("<!--")
        || lower.starts_with("<?")
        || lower.starts_with("<!")
        || lower.starts_with("<pre")
        || lower.starts_with("<script")
        || lower.starts_with("<style")
        || lower.starts_with("<textarea")
}

fn ends_with_unclosed_code_block(blocks: &[FfiMdBlock]) -> bool {
    match blocks.last() {
        Some(FfiMdBlock::CodeBlock { closed: false, .. }) => true,
        Some(FfiMdBlock::Quote { children }) => ends_with_unclosed_code_block(children),
        Some(FfiMdBlock::ListBlock { items, .. }) => items
            .last()
            .is_some_and(|item| ends_with_unclosed_code_block(&item.blocks)),
        _ => false,
    }
}

fn fenced_block_is_closed(src: &str, range: &Range<usize>) -> bool {
    let line_start = src
        .get(..range.start)
        .and_then(|s| s.rfind('\n'))
        .map_or(0, |i| i + 1);
    let slice = src.get(line_start..range.end).unwrap_or_default();
    let trimmed_end = slice.trim_end_matches(['\r', '\n']);
    let mut lines = trimmed_end.lines();
    let Some(first_raw) = lines.next() else {
        return false;
    };
    let Some(last_raw) = lines.last() else {
        return false;
    };
    let first_line = first_raw.strip_suffix('\r').unwrap_or(first_raw);
    let last_line = last_raw.strip_suffix('\r').unwrap_or(last_raw);
    let (first_stripped, quote_depth, list_indent) = strip_opening_container(first_line);
    let first_indent = first_stripped.bytes().take_while(|&b| b == b' ').count();
    let extra_indent = first_indent.saturating_sub(3);
    let first = &first_stripped[extra_indent..];
    let Some((fc, flen)) = parse_opening_fence(first) else {
        return true;
    };
    let last_after_quotes = strip_n_blockquotes(last_line, quote_depth);
    let last_leading = last_after_quotes.bytes().take_while(|&b| b == b' ').count();
    let container_indent = list_indent.saturating_add(extra_indent);
    let trim_last = last_leading.min(container_indent);
    let last = &last_after_quotes[trim_last..];
    is_closing_fence(last, fc, flen)
}

/// Strips blockquote (`>`) and list item (`- `, `* `, `+ `, `1. `, `1) `) container markers from
/// an opening fence line, returning `(remaining, quote_depth, list_columns)`.
fn strip_opening_container(mut line: &str) -> (&str, usize, usize) {
    let mut quote_depth = 0usize;
    let mut list_indent = 0usize;
    loop {
        let leading_spaces = line.bytes().take_while(|&b| b == b' ').count();
        let trimmed = &line[leading_spaces..];
        if let Some(after) = trimmed.strip_prefix('>') {
            quote_depth += 1;
            list_indent = 0;
            line = after.strip_prefix(' ').unwrap_or(after);
            continue;
        }
        if let Some(after) = trimmed
            .strip_prefix("- ")
            .or_else(|| trimmed.strip_prefix("* "))
            .or_else(|| trimmed.strip_prefix("+ "))
        {
            list_indent = list_indent.saturating_add(leading_spaces + 2);
            line = after;
            continue;
        }
        let digits = trimmed.bytes().take_while(u8::is_ascii_digit).count();
        if digits > 0 {
            let rest = &trimmed[digits..];
            if let Some(after) = rest.strip_prefix(". ").or_else(|| rest.strip_prefix(") ")) {
                list_indent = list_indent.saturating_add(leading_spaces + digits + 2);
                line = after;
                continue;
            }
        }
        return (line, quote_depth, list_indent);
    }
}

fn strip_n_blockquotes(mut line: &str, count: usize) -> &str {
    for _ in 0..count {
        let trimmed = line.trim_start_matches([' ', '\t']);
        if let Some(after) = trimmed.strip_prefix('>') {
            line = after.strip_prefix(' ').unwrap_or(after);
        } else {
            break;
        }
    }
    line
}

enum InlineContainer {
    Bold(Vec<FfiMdInline>),
    Italic(Vec<FfiMdInline>),
    Link {
        url: String,
        children: Vec<FfiMdInline>,
    },
}

enum BlockContainer {
    Root(Vec<FfiMdBlock>),
    Quote(Vec<FfiMdBlock>),
    List {
        ordered: bool,
        items: Vec<FfiMdBlockList>,
    },
    ListItem(Vec<FfiMdBlock>),
    Table {
        header: Vec<FfiMdInlineList>,
        rows: Vec<FfiMdTableRow>,
    },
    TableHead(Vec<FfiMdInlineList>),
    TableRow(Vec<FfiMdInlineList>),
    Heading {
        level: i32,
        inlines: Vec<FfiMdInline>,
    },
    Paragraph(Vec<FfiMdInline>),
    TableCell(Vec<FfiMdInline>),
    CodeBlock {
        language: Option<String>,
        code: String,
        fenced: bool,
        start_offset: usize,
    },
}

struct AstBuilder<'a> {
    src: &'a str,
    blocks: Vec<BlockContainer>,
    inlines: Vec<InlineContainer>,
}

impl<'a> AstBuilder<'a> {
    fn new(src: &'a str) -> Self {
        Self {
            src,
            blocks: vec![BlockContainer::Root(Vec::new())],
            inlines: Vec::new(),
        }
    }

    fn finish(mut self) -> Vec<FfiMdBlock> {
        while self.blocks.len() > 1 {
            if let Some(frame) = self.blocks.pop() {
                self.commit_frame(frame, None);
            }
        }
        match self.blocks.pop() {
            Some(BlockContainer::Root(v)) => v,
            _ => Vec::new(),
        }
    }

    fn handle(&mut self, event: Event<'_>, range: Range<usize>) {
        match event {
            Event::Start(tag) => match tag {
                Tag::Heading { level, .. } => {
                    self.blocks.push(BlockContainer::Heading {
                        level: heading_level(level),
                        inlines: Vec::new(),
                    });
                }
                Tag::Paragraph => self.blocks.push(BlockContainer::Paragraph(Vec::new())),
                Tag::BlockQuote(_) => self.blocks.push(BlockContainer::Quote(Vec::new())),
                Tag::CodeBlock(kind) => {
                    let (language, fenced) = match kind {
                        CodeBlockKind::Fenced(info) => {
                            let lang = info
                                .split_whitespace()
                                .next()
                                .filter(|s| !s.is_empty())
                                .map(ToOwned::to_owned);
                            (lang, true)
                        }
                        CodeBlockKind::Indented => (None, false),
                    };
                    self.blocks.push(BlockContainer::CodeBlock {
                        language,
                        code: String::new(),
                        fenced,
                        start_offset: range.start,
                    });
                }
                Tag::List(start) => self.blocks.push(BlockContainer::List {
                    ordered: start.is_some(),
                    items: Vec::new(),
                }),
                Tag::Item => self.blocks.push(BlockContainer::ListItem(Vec::new())),
                Tag::Table(_) => self.blocks.push(BlockContainer::Table {
                    header: Vec::new(),
                    rows: Vec::new(),
                }),
                Tag::TableHead => self.blocks.push(BlockContainer::TableHead(Vec::new())),
                Tag::TableRow => self.blocks.push(BlockContainer::TableRow(Vec::new())),
                Tag::TableCell => self.blocks.push(BlockContainer::TableCell(Vec::new())),
                Tag::Strong => self.inlines.push(InlineContainer::Bold(Vec::new())),
                Tag::Emphasis => self.inlines.push(InlineContainer::Italic(Vec::new())),
                Tag::Link { dest_url, .. } | Tag::Image { dest_url, .. } => {
                    self.inlines.push(InlineContainer::Link {
                        url: dest_url.into_string(),
                        children: Vec::new(),
                    });
                }
                _ => {}
            },
            Event::End(tag_end) => match tag_end {
                TagEnd::Strong | TagEnd::Emphasis | TagEnd::Link | TagEnd::Image => {
                    if let Some(frame) = self.inlines.pop() {
                        let node = match frame {
                            InlineContainer::Bold(children) => FfiMdInline::Bold { children },
                            InlineContainer::Italic(children) => FfiMdInline::Italic { children },
                            InlineContainer::Link { url, children } => {
                                FfiMdInline::Link { url, children }
                            }
                        };
                        self.push_inline(node);
                    }
                }
                TagEnd::Heading(_)
                | TagEnd::Paragraph
                | TagEnd::BlockQuote(_)
                | TagEnd::CodeBlock
                | TagEnd::List(_)
                | TagEnd::Item
                | TagEnd::Table
                | TagEnd::TableHead
                | TagEnd::TableRow
                | TagEnd::TableCell => {
                    if let Some(frame) = self.blocks.pop() {
                        self.commit_frame(frame, Some(range));
                    }
                }
                _ => {}
            },
            Event::Text(text) | Event::Html(text) | Event::InlineHtml(text) => {
                if let Some(BlockContainer::CodeBlock { code, .. }) = self.blocks.last_mut() {
                    code.push_str(&text);
                } else {
                    self.push_text(&text);
                }
            }
            Event::Code(code) => {
                self.push_inline(FfiMdInline::Code {
                    text: code.into_string(),
                });
            }
            Event::InlineMath(latex) => {
                self.push_text(&format!("${latex}$"));
            }
            Event::DisplayMath(latex) => {
                let keep_inline = !self.inlines.is_empty()
                    || matches!(
                        self.blocks.last(),
                        Some(BlockContainer::TableCell(_) | BlockContainer::Heading { .. })
                    );
                if keep_inline {
                    self.push_text(&format!("$${latex}$$"));
                } else {
                    let flushed = match self.blocks.last_mut() {
                        Some(BlockContainer::Paragraph(inlines)) if !inlines.is_empty() => {
                            Some(std::mem::take(inlines))
                        }
                        _ => None,
                    };
                    if let Some(inlines) = flushed {
                        self.push_block_past_paragraph(FfiMdBlock::Paragraph { inlines });
                    }
                    self.push_block_past_paragraph(FfiMdBlock::MathBlock {
                        latex: latex.trim().to_owned(),
                    });
                }
            }
            Event::SoftBreak | Event::HardBreak => {
                self.push_text("\n");
            }
            Event::Rule => {
                self.push_block(FfiMdBlock::Rule);
            }
            _ => {}
        }
    }

    fn commit_frame(&mut self, frame: BlockContainer, end_range: Option<Range<usize>>) {
        match frame {
            BlockContainer::Root(v) => {
                self.blocks.push(BlockContainer::Root(v));
            }
            BlockContainer::Quote(children) => {
                self.push_block(FfiMdBlock::Quote { children });
            }
            BlockContainer::List { ordered, items } => {
                self.push_block(FfiMdBlock::ListBlock { ordered, items });
            }
            BlockContainer::ListItem(blocks) => {
                if let Some(BlockContainer::List { items, .. }) = self.blocks.last_mut() {
                    items.push(FfiMdBlockList { blocks });
                }
            }
            BlockContainer::Table { header, rows } => {
                self.push_block(FfiMdBlock::Table { header, rows });
            }
            BlockContainer::TableHead(cells) => {
                if let Some(BlockContainer::Table { header, .. }) = self.blocks.last_mut() {
                    *header = cells;
                }
            }
            BlockContainer::TableRow(cells) => {
                if let Some(BlockContainer::Table { rows, .. }) = self.blocks.last_mut() {
                    rows.push(FfiMdTableRow { cells });
                }
            }
            BlockContainer::TableCell(inlines) => {
                let cell = FfiMdInlineList { inlines };
                match self.blocks.last_mut() {
                    Some(BlockContainer::TableHead(cells))
                    | Some(BlockContainer::TableRow(cells)) => cells.push(cell),
                    _ => {}
                }
            }
            BlockContainer::Heading { level, inlines } => {
                self.push_block(FfiMdBlock::Heading { level, inlines });
            }
            BlockContainer::Paragraph(inlines) => {
                if !inlines.is_empty() {
                    self.push_block(FfiMdBlock::Paragraph { inlines });
                }
            }
            BlockContainer::CodeBlock {
                language,
                code,
                fenced,
                start_offset,
            } => {
                let closed = if !fenced {
                    true
                } else {
                    let end = end_range.map(|r| r.end).unwrap_or(self.src.len());
                    fenced_block_is_closed(self.src, &(start_offset..end))
                };
                self.push_block(FfiMdBlock::CodeBlock {
                    language,
                    code,
                    closed,
                });
            }
        }
    }

    fn push_block(&mut self, block: FfiMdBlock) {
        match self.blocks.last_mut() {
            Some(BlockContainer::Root(v))
            | Some(BlockContainer::Quote(v))
            | Some(BlockContainer::ListItem(v)) => v.push(block),
            _ => {}
        }
    }

    fn push_block_past_paragraph(&mut self, block: FfiMdBlock) {
        for frame in self.blocks.iter_mut().rev() {
            match frame {
                BlockContainer::Root(v)
                | BlockContainer::Quote(v)
                | BlockContainer::ListItem(v) => {
                    v.push(block);
                    return;
                }
                _ => {}
            }
        }
    }

    fn push_text(&mut self, text: &str) {
        if text.is_empty() {
            return;
        }
        let target = self.current_inline_vec();
        if let Some(target) = target {
            if let Some(FfiMdInline::Text { text: prev }) = target.last_mut() {
                prev.push_str(text);
                return;
            }
            target.push(FfiMdInline::Text {
                text: text.to_owned(),
            });
        }
    }

    fn push_inline(&mut self, node: FfiMdInline) {
        if let Some(target) = self.current_inline_vec() {
            target.push(node);
        }
    }

    fn current_inline_vec(&mut self) -> Option<&mut Vec<FfiMdInline>> {
        if let Some(frame) = self.inlines.last_mut() {
            return Some(match frame {
                InlineContainer::Bold(v)
                | InlineContainer::Italic(v)
                | InlineContainer::Link { children: v, .. } => v,
            });
        }
        match self.blocks.last_mut() {
            Some(BlockContainer::Heading { inlines, .. })
            | Some(BlockContainer::Paragraph(inlines))
            | Some(BlockContainer::TableCell(inlines)) => Some(inlines),
            Some(BlockContainer::ListItem(blocks))
            | Some(BlockContainer::Quote(blocks))
            | Some(BlockContainer::Root(blocks)) => {
                if !matches!(blocks.last(), Some(FfiMdBlock::Paragraph { .. })) {
                    blocks.push(FfiMdBlock::Paragraph {
                        inlines: Vec::new(),
                    });
                }
                match blocks.last_mut() {
                    Some(FfiMdBlock::Paragraph { inlines }) => Some(inlines),
                    _ => None,
                }
            }
            _ => None,
        }
    }
}

fn heading_level(level: HeadingLevel) -> i32 {
    match level {
        HeadingLevel::H1 => 1,
        HeadingLevel::H2 => 2,
        HeadingLevel::H3 => 3,
        HeadingLevel::H4 => 4,
        HeadingLevel::H5 => 5,
        HeadingLevel::H6 => 6,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use proptest::prelude::*;

    #[test]
    fn parses_all_supported_blocks_and_unclosed_fence() {
        let mut lexer = MarkdownLexer::new();
        let snap1 = lexer.append("# Judul\n\nParagraf **tebal** *miring* `kode` [link](https://a.id)\n\n```rust\nfn main() {\n");
        assert!(matches!(snap1[0], FfiMdBlock::Heading { level: 1, .. }));
        assert!(matches!(snap1[1], FfiMdBlock::Paragraph { .. }));
        assert!(matches!(
            &snap1[2],
            FfiMdBlock::CodeBlock { language: Some(l), closed: false, .. } if l == "rust"
        ));

        let snap2 = lexer.append("}\n```\n\n> Kutipan\n\n- satu\n  1. sub\n\n| A | B |\n|---|---|\n| 1 | 2 |\n\n$$\nx^2 + y^2 = z^2\n$$\n\n---\n");
        let final_blocks = lexer.finish();
        assert_eq!(snap2, final_blocks);

        assert!(matches!(
            final_blocks[2],
            FfiMdBlock::CodeBlock { closed: true, .. }
        ));
        assert!(matches!(final_blocks[3], FfiMdBlock::Quote { .. }));
        assert!(matches!(
            final_blocks[4],
            FfiMdBlock::ListBlock { ordered: false, .. }
        ));
        assert!(matches!(final_blocks[5], FfiMdBlock::Table { .. }));
        assert!(
            matches!(&final_blocks[6], FfiMdBlock::MathBlock { latex } if latex == "x^2 + y^2 = z^2")
        );
        assert!(matches!(final_blocks[7], FfiMdBlock::Rule));
    }

    #[test]
    fn plain_paragraph_fast_path_matches_every_snapshot_and_falls_back() {
        let mut lexer = MarkdownLexer::new();
        let mut doc = String::new();
        for chunk in [
            "Hello",
            "  ",
            "world",
            " ",
            "123",
            "**bold**",
            "\n\n# title",
        ] {
            doc.push_str(chunk);
            assert_eq!(lexer.append(chunk), parse_markdown(&doc));
        }
        assert_eq!(lexer.finish(), parse_markdown(&doc));
    }

    #[test]
    fn plain_punctuation_matches_every_snapshot_before_markup() {
        for doc in [
            "Hello, world! It is 2026-12-17.",
            "Visit https://example.com/path?x=42!",
            "Quote: \"Hello, friend!\" (it is safe).",
            "你好，世界", // Non-ASCII punctuation falls back to the full parser.
        ] {
            let mut lexer = MarkdownLexer::new();
            let mut prefix = String::new();
            for c in doc.chars() {
                prefix.push(c);
                assert_eq!(lexer.append(&c.to_string()), parse_markdown(&prefix));
            }
            assert_eq!(lexer.finish(), parse_markdown(doc));
        }
    }

    #[test]
    fn plain_paragraph_does_not_reparse_each_new_character() {
        let mut lexer = MarkdownLexer::new();
        let mut doc = String::new();
        for _ in 0..1_024 {
            doc.push('a');
            let snapshot = lexer.append("a");
            assert_eq!(snapshot, parse_markdown(&doc));
        }
        assert_eq!(lexer.total_bytes_parsed, 0);
        assert_eq!(lexer.finish(), parse_markdown(&doc));
    }

    #[test]
    fn simple_unclosed_fence_matches_each_snapshot_and_closing_fallback() {
        for doc in [
            "```\nHello world\nsecond line\n```\nAfter",
            "```\n\nUnicode 🌏 and tabs\t here\n```",
            "```\ncontent with `inline` backticks\n```",
            "```\n   \nindented blank line\n```",
            "```\n  indented text\n```",
            "```rust\nnot the simple fence\n```",
            "```\nline with carriage\r\n```",
        ] {
            let mut lexer = MarkdownLexer::new();
            let mut prefix = String::new();
            for ch in doc.chars() {
                prefix.push(ch);
                assert_eq!(
                    lexer.append(&ch.to_string()),
                    parse_markdown(&prefix),
                    "{prefix:?}"
                );
            }
            assert_eq!(lexer.finish(), parse_markdown(doc));
        }
    }

    #[test]
    fn simple_unclosed_fence_avoids_reparsing_each_character() {
        let mut lexer = MarkdownLexer::new();
        lexer.append("```\n");
        let initial = lexer.total_bytes_parsed;
        let mut doc = String::from("```\n");
        for _ in 0..1_024 {
            doc.push('a');
            lexer.append("a");
        }
        assert_eq!(lexer.total_bytes_parsed, initial);
        assert_eq!(lexer.append("\n"), parse_markdown(&(doc.clone() + "\n")));
        doc.push('\n');
        assert_eq!(lexer.finish(), parse_markdown(&doc));
        assert_eq!(lexer.append("More"), {
            let mut expected = parse_markdown(&doc);
            expected.extend(parse_markdown("More"));
            expected
        });
    }

    #[test]
    fn newline_search_only_scans_new_bytes_of_a_long_incomplete_line() {
        let mut lexer = MarkdownLexer::new();
        let chunk = "🌍";
        for _ in 0..1_024 {
            lexer.append(chunk);
        }
        assert_eq!(lexer.total_bytes_scanned, chunk.len() * 1_024);
        let snapshot = lexer.append("\n\nNext paragraph");
        let expected = format!("{}\n\nNext paragraph", chunk.repeat(1_024));
        assert_eq!(snapshot, parse_markdown(&expected));
        assert_eq!(lexer.finish(), parse_markdown(&expected));
    }

    #[test]
    fn newline_search_preserves_retroactive_links_across_fragmented_lines() {
        let mut lexer = MarkdownLexer::new();
        let doc = "See [ref]\n\nText\n\n[ref]: https://example.com\n";
        for c in doc.chars() {
            lexer.append(&c.to_string());
        }
        assert_eq!(lexer.finish(), parse_markdown(doc));
    }

    #[test]
    fn incremental_parsing_is_subquadratic_for_large_stream() {
        let mut lexer = MarkdownLexer::new();
        let mut doc = String::new();
        for i in 0..400 {
            let para = format!("Paragraph number {i} with some **bold** text and `code`.\n\n");
            doc.push_str(&para);
            lexer.append(&para);
        }
        let blocks = lexer.finish();
        assert_eq!(blocks.len(), 400);
        // Quadratic re-parsing would parse ~400*400/2 * 56 = ~4.5 MB; incremental stays < 6x doc len.
        assert!(
            lexer.total_bytes_parsed < doc.len() * 6,
            "parsed {} bytes for {} byte doc",
            lexer.total_bytes_parsed,
            doc.len()
        );
    }

    #[test]
    fn single_append_of_large_doc_is_linear() {
        let mut doc = String::new();
        for i in 0..400 {
            doc.push_str(&format!("Paragraph number {i} with **bold** text.\n\n"));
        }
        let mut lexer = MarkdownLexer::new();
        let snap = lexer.append(&doc);
        assert_eq!(snap.len(), 400);
        assert_eq!(snap, lexer.finish());
        assert!(
            lexer.total_bytes_parsed < doc.len() * 3,
            "single append parsed {} bytes for {} byte doc",
            lexer.total_bytes_parsed,
            doc.len()
        );
    }

    #[test]
    fn single_append_resolves_link_ref_def_after_multiple_paragraphs() {
        let doc = "See [ref]\n\nMiddle paragraph.\n\n[ref]: https://example.com\n";
        let mut lexer = MarkdownLexer::new();
        let snap = lexer.append(doc);
        let expected = parse_markdown(doc);
        assert_eq!(snap, expected);
        assert_eq!(lexer.finish(), expected);
    }

    #[test]
    fn handles_retroactive_link_reference_definition() {
        let mut lexer = MarkdownLexer::new();
        lexer.append("See [guide] for details.\n\nAnother paragraph.\n\n");
        lexer.append("[guide]: https://example.com\n");
        let inc = lexer.finish();
        let full = parse_markdown(
            "See [guide] for details.\n\nAnother paragraph.\n\n[guide]: https://example.com\n",
        );
        assert_eq!(inc, full);

        // Multiline link reference definition.
        let ml = "See [long\nlabel].\n\nMiddle.\n\n[long\nlabel]: https://example.com\n";
        let mut ml_lexer = MarkdownLexer::new();
        ml_lexer.append("See [long\nlabel].\n\nMiddle.\n\n");
        ml_lexer.append("[long\nlabel]: https://example.com\n");
        assert_eq!(ml_lexer.finish(), parse_markdown(ml));

        // 4-space-indented fenced code block inside list continuation is reported closed.
        let nested = "- item\n\n    ```rust\n    let x = 1;\n    ```\n";
        let blocks = parse_markdown(nested);
        assert!(!ends_with_unclosed_code_block(&blocks));

        // 4-space-indented backticks inside an unindented fence remain unclosed.
        let unclosed = "```rust\n    ```\n";
        assert!(ends_with_unclosed_code_block(&parse_markdown(unclosed)));

        // Unclosed fence whose last line contains container markers must remain unclosed.
        assert!(ends_with_unclosed_code_block(&parse_markdown(
            "```rust\n> ```\n"
        )));
        assert!(ends_with_unclosed_code_block(&parse_markdown(
            "```rust\n- ```\n"
        )));

        // Nested list-item fenced block closed at the list's content column is reported closed.
        let nested_item = "- outer\n  - ```rust\n    let x = 1;\n    ```\n";
        assert!(!ends_with_unclosed_code_block(&parse_markdown(nested_item)));

        // Trailing link ref definition at EOF without a final newline still resolves.
        let eof_doc = "Intro.\n\nSee [eof] now.\n\nMiddle.\n\n[eof]: https://example.com";
        let mut eof_lexer = MarkdownLexer::new();
        eof_lexer.append("Intro.\n\nSee [eof] now.\n\nMiddle.\n\n");
        eof_lexer.append("[eof]: https://example.com");
        assert_eq!(eof_lexer.finish(), parse_markdown(eof_doc));

        // DisplayMath inside a heading stays inline rather than reordering before the heading.
        let heading_math = parse_markdown("# Title $$x^2$$");
        assert!(matches!(
            heading_math.as_slice(),
            [FfiMdBlock::Heading { level: 1, .. }]
        ));

        // Escaped `$$` and inline code `` `$$` `` do not falsely toggle math state.
        assert_eq!(count_double_dollar("use `$$` literally and \\$$ here"), 0);
        assert_eq!(count_double_dollar("b$$ and $$c"), 2);

        // Blockquote-wrapped retroactive link ref definition and idempotent finish().
        let quoted_ref = "See [q] here.\n\nMiddle.\n\n> [q]: https://example.com\n";
        let mut q_lexer = MarkdownLexer::new();
        q_lexer.append("See [q] here.\n\nMiddle.\n\n");
        q_lexer.append("> [q]: https://example.com\n");
        let q_first = q_lexer.finish();
        assert_eq!(q_first, parse_markdown(quoted_ref));
        assert_eq!(q_lexer.finish(), q_first);

        // Documents without `[` do not duplicate committed text in memory.
        let mut plain_lexer = MarkdownLexer::new();
        plain_lexer.append("First paragraph.\n\nSecond paragraph.\n\n");
        assert!(plain_lexer.committed_text.is_empty());

        // Retroactive link ref defs after fences/math inside HTML comments or unclosed containers.
        let edge_cases = [
            "See [ref]\n\nMiddle.\n\n<!--\n```\n-->\n\n[ref]: https://example.com\n",
            "See [ref]\n\nMiddle.\n\n<!--\n$$\n-->\n\n[ref]: https://example.com\n",
            "See [ref]\n\nMiddle.\n\n- item\n  ```\n  x\n\n[ref]: https://example.com",
            "See [ref]\n\nMiddle.\n\n$$\nx = 1\n\n[ref]: https://example.com",
            "See [ref]\n\nMiddle.\n\n10. first\n\n    [ref]: https://example.com\n",
            "See [ref]\n\nMiddle.\n\n- a\n  - b\n\n      [ref]: https://example.com\n",
            "See [ref]\n\nMiddle.\n\n10. first\n\n\t[ref]: https://example.com\n",
            "See [ref]\n\nMiddle.\n\n-\t[ref]: https://example.com\n",
            "See [ref]\n\nMiddle.\n\n10.\n    [ref]: https://example.com\n",
            "See [ref]\n\nMiddle.\n\n  -\n    [ref]: https://example.com\n",
            "See [ref]\n\nMiddle.\n\n10)\n\t[ref]: https://example.com\n",
        ];
        for doc in edge_cases {
            let mut l = MarkdownLexer::new();
            l.append("See [ref]\n\nMiddle.\n\n");
            l.append(&doc["See [ref]\n\nMiddle.\n\n".len()..]);
            assert_eq!(l.finish(), parse_markdown(doc), "doc={doc:?}");
        }
        assert!(!looks_like_link_ref_def("    let x = a[0]: b;", false));

        // Link ref def between two unclosed list-contained fences before `[ref]` is used.
        let fwd = concat!(
            "- item\n  ```\n  x\n\n",
            "[ref]: https://example.com\n\n",
            "- item\n  ```\n  x\n\n",
            "1. first\n2. second\n\n",
            "Paragraph [ref] text.\n\n",
        );
        let mut fwd_l = MarkdownLexer::new();
        fwd_l.append(fwd);
        assert_eq!(fwd_l.finish(), parse_markdown(fwd));
    }

    fn markdown_block_strategy() -> impl Strategy<Value = String> {
        prop_oneof![
            Just("# Heading 1\n\n".to_owned()),
            Just("## Heading 2\n\n".to_owned()),
            Just("Plain paragraph with **bold**, *italic*, `code`, and emoji 🚀.\n\n".to_owned()),
            Just("Paragraph [ref] text.\n\n".to_owned()),
            Just("[ref]: https://example.com\n\n".to_owned()),
            Just("```kotlin\nval x = 1\n```\n\n".to_owned()),
            Just("~~~\nraw\n\ntilde\n~~~\n\n".to_owned()),
            Just("> quoted line\n\n".to_owned()),
            Just("- item one\n- item two\n  - nested\n\n".to_owned()),
            Just("- item\n  ```\n  x\n\n".to_owned()),
            Just("1. first\n2. second\n\n".to_owned()),
            Just("| K | V |\n|---|---|\n| a | b |\n\n".to_owned()),
            Just("$$\na + b\n$$\n\n".to_owned()),
            Just("---\n\n".to_owned()),
            Just("Line with\r\nCRLF break.\r\n\r\n".to_owned()),
            Just("<!-- html\n\ncomment -->\n\n".to_owned()),
            Just("<!--\n```\n-->\n\n".to_owned()),
            Just("10. first\n\n    [ref]: https://example.com\n\n".to_owned()),
            Just("10.\n    [ref]: https://example.com\n\n".to_owned()),
            Just("See [foo bar].\n\n".to_owned()),
            Just("[foo\n    bar]: https://example.com\n\n".to_owned()),
            Just("[foo\n\tbar]: https://example.com\n\n".to_owned()),
            Just("<div>\n```\n</div>\n\n".to_owned()),
            Just("<https://example.com>\n```rust\nfoo\n```\n\n".to_owned()),
        ]
    }

    #[test]
    fn incremental_handles_html_block_containing_fence_before_link_ref() {
        for doc in [
            "See [a].\n\nHello\n\n<div>\n```\n</div>\n\n[a]: https://example.com\n",
            "See [a].\n\nHello\n\n<span>\n~~~\n\n[a]: https://example.com",
            "See [a].\n\n<https://example.com>\n```rust\nfoo\n\nbar\n```\n\n[a]: https://example.com\n",
            "See [a].\n\nHello\n\n<div>\n$$\n</div>\n\n[a]: https://example.com\n",
            "See [a].\n\nHello\n\n<div>\n```\n</div>\n\nWorld\n\n```\n[a]: https://example.com\n```\n",
        ] {
            let mut lexer = MarkdownLexer::new();
            for line in doc.split_inclusive('\n') {
                lexer.append(line);
            }
            assert_eq!(lexer.finish(), parse_markdown(doc), "doc={doc:?}");
        }
    }

    #[test]
    fn incremental_handles_indented_multiline_link_ref_continuation() {
        for doc in [
            "See [foo bar].\n\nHello\n\n[foo\n    bar]: https://example.com\n\nWorld\n",
            "See [foo bar].\n\nHello\n\n[foo\n    bar]: https://example.com",
            "See [foo bar].\n\nHello\n\n[foo\n\tbar]: https://example.com\n",
        ] {
            let mut lexer = MarkdownLexer::new();
            for line in doc.split_inclusive('\n') {
                lexer.append(line);
            }
            assert_eq!(lexer.finish(), parse_markdown(doc), "doc={doc:?}");
        }
    }

    proptest! {
        #[test]
        fn plain_fast_path_matches_single_pass_for_all_prefixes(
            tail in "[A-Za-z0-9 ]{0,60}",
            suffix in prop_oneof![Just("**bold**"), Just("_em_"), Just("\n# heading"), Just("é"), Just("!")],
        ) {
            let mut lexer = MarkdownLexer::new();
            let mut doc = String::new();
            for c in format!("A{tail}").chars() {
                doc.push(c);
                prop_assert_eq!(lexer.append(&c.to_string()), parse_markdown(&doc));
            }
            prop_assert_eq!(lexer.total_bytes_parsed, 0);
            doc.push_str(suffix);
            prop_assert_eq!(lexer.append(suffix), parse_markdown(&doc));
            prop_assert_eq!(lexer.finish(), parse_markdown(&doc));
        }

        #[test]
        fn plain_punctuation_fast_path_matches_every_snapshot(
            chars in prop::collection::vec(
                prop::sample::select(vec!['a', 'é', '中', '١', ' ', '.', ',', '!', '?', ';', ':', '\'', '"', '(', ')', '-', '/']),
                0..80,
            ),
            suffix in prop_oneof![Just("**bold**"), Just("[link](https://e.test)"), Just("&amp;"), Just("\n# heading")],
        ) {
            let mut lexer = MarkdownLexer::new();
            let mut doc = String::from("A");
            prop_assert_eq!(lexer.append(&doc), parse_markdown(&doc));
            for c in chars {
                doc.push(c);
                prop_assert_eq!(lexer.append(&c.to_string()), parse_markdown(&doc));
            }
            prop_assert_eq!(lexer.total_bytes_parsed, 0);
            doc.push_str(suffix);
            prop_assert_eq!(lexer.append(suffix), parse_markdown(&doc));
            prop_assert_eq!(lexer.finish(), parse_markdown(&doc));
        }

        #[test]
        fn unicode_plain_fast_path_matches_every_snapshot(
            chars in prop::collection::vec(
                prop::sample::select(vec!['a', 'é', '中', '文', 'ह', 'م', '١', 'ẞ', '𐐷', ' ']),
                0..60,
            ),
            suffix in prop_oneof![Just("!"), Just("_em_"), Just("\n# heading"), Just("🌍")],
        ) {
            let mut lexer = MarkdownLexer::new();
            let mut doc = String::from("文");
            prop_assert_eq!(lexer.append(&doc), parse_markdown(&doc));
            for c in chars {
                doc.push(c);
                prop_assert_eq!(lexer.append(&c.to_string()), parse_markdown(&doc));
            }
            prop_assert_eq!(lexer.total_bytes_parsed, 0);
            doc.push_str(suffix);
            prop_assert_eq!(lexer.append(suffix), parse_markdown(&doc));
            prop_assert_eq!(lexer.finish(), parse_markdown(&doc));
        }

        #[test]
        fn simple_fence_matches_full_parser_for_random_unicode_prefixes(
            chars in prop::collection::vec(
                any::<char>().prop_filter("excluded fence, carriage return and NUL", |c| !matches!(c, '`' | '\r' | '\0')),
                0..60,
            ),
            suffix in prop_oneof![Just("```"), Just("\n```\nAfter"), Just("\r\ntext")],
        ) {
            let mut lexer = MarkdownLexer::new();
            let mut doc = String::from("```\n");
            prop_assert_eq!(lexer.append(&doc), parse_markdown(&doc));
            for ch in chars {
                doc.push(ch);
                prop_assert_eq!(lexer.append(&ch.to_string()), parse_markdown(&doc));
            }
            if lexer.simple_fence_state == 4 {
                prop_assert_eq!(lexer.total_bytes_parsed, 0);
            }
            doc.push_str(suffix);
            prop_assert_eq!(lexer.append(suffix), parse_markdown(&doc));
            prop_assert_eq!(lexer.finish(), parse_markdown(&doc));
        }

        #[test]
        fn incremental_matches_single_pass_across_random_splits(
            parts in prop::collection::vec(markdown_block_strategy(), 1..15),
            raw_cuts in prop::collection::vec(any::<usize>(), 0..30),
            trim_trailing_nl in any::<bool>(),
        ) {
            let mut doc = parts.concat();
            if trim_trailing_nl {
                while doc.ends_with(['\n', '\r']) {
                    doc.pop();
                }
            }
            let char_offsets: Vec<usize> = doc.char_indices().map(|(i, _)| i).chain(std::iter::once(doc.len())).collect();
            let mut cuts: Vec<usize> = raw_cuts
                .into_iter()
                .map(|c| char_offsets[c % char_offsets.len()])
                .collect();
            cuts.sort_unstable();
            cuts.dedup();

            let mut lexer = MarkdownLexer::new();
            let mut prev = 0;
            for cut in cuts {
                lexer.append(&doc[prev..cut]);
                prev = cut;
            }
            lexer.append(&doc[prev..]);
            let inc = lexer.finish();
            let full = parse_markdown(&doc);
            prop_assert_eq!(inc, full);
        }
    }
}
