#![cfg_attr(
    not(test),
    deny(clippy::unwrap_used, clippy::expect_used, clippy::panic)
)]

use crate::error::{CoreError, CoreResult};

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SseEvent {
    pub event: Option<String>,
    pub data: String,
    pub id: Option<String>,
    pub retry: Option<u64>,
}

/// Ordered parser output used by resumable consumers. An ID-only frame changes the
/// resume cursor even though it does not dispatch an application event.
#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) enum SseItem {
    Event(SseEvent),
    IdOnly(String),
}

/// Incremental, byte-buffered WHATWG-compliant SSE parser with no line or event size cap.
/// Safely handles arbitrary chunk splits inside multi-byte UTF-8 sequences and CRLF pairs.
#[derive(Debug, Default)]
pub struct SseParser {
    buf: Vec<u8>,
    started: bool,
    pending_cr: bool,
    event_buf: Vec<u8>,
    has_event: bool,
    data_buf: Vec<u8>,
    has_data: bool,
    pending_id: Option<String>,
    retry: Option<u64>,
    last_event_id: Option<String>,
}

impl SseParser {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn last_event_id(&self) -> Option<&str> {
        self.last_event_id.as_deref()
    }

    /// Returns `true` if bytes from an unfinished non-comment line or an undispatched event are
    /// still buffered (for example, when transport EOF occurs mid-event).
    pub fn has_incomplete_frame(&self) -> bool {
        self.buf.first().is_some_and(|&b| b != b':')
            || self.has_data
            || self.has_event
            || self.pending_id.is_some()
    }

    pub fn push(&mut self, chunk: &[u8]) -> CoreResult<Vec<SseEvent>> {
        Ok(self
            .push_items(chunk)?
            .into_iter()
            .filter_map(|item| match item {
                SseItem::Event(event) => Some(event),
                SseItem::IdOnly(_) => None,
            })
            .collect())
    }

    pub(crate) fn push_items(&mut self, mut chunk: &[u8]) -> CoreResult<Vec<SseItem>> {
        let mut events = Vec::new();
        if chunk.is_empty() {
            return Ok(events);
        }

        if self.pending_cr {
            self.pending_cr = false;
            if chunk[0] == b'\n' {
                chunk = &chunk[1..];
            }
        }

        for &b in chunk {
            if !self.started {
                self.buf.push(b);
                const UTF8_BOM: &[u8] = &[0xEF, 0xBB, 0xBF];
                if self.buf.len() < UTF8_BOM.len() && UTF8_BOM.starts_with(&self.buf) {
                    continue;
                }
                self.started = true;
                let initial = std::mem::take(&mut self.buf);
                let slice = if initial.starts_with(&[0xEF, 0xBB, 0xBF]) {
                    &initial[3..]
                } else {
                    &initial[..]
                };
                self.feed_bytes(slice, &mut events)?;
                continue;
            }
            self.feed_byte(b, &mut events)?;
        }

        Ok(events)
    }

    /// Flushes any buffered BOM-probe bytes or trailing line when the transport reaches EOF.
    /// Per WHATWG EventSource, an event without a terminating blank line is not dispatched.
    pub fn finish(&mut self) -> CoreResult<Vec<SseEvent>> {
        let mut events = Vec::new();
        if !self.started && !self.buf.is_empty() {
            self.started = true;
            let initial = std::mem::take(&mut self.buf);
            self.feed_bytes(&initial, &mut events)?;
        }
        self.pending_cr = false;
        self.buf.clear();
        self.reset_event();
        Ok(events
            .into_iter()
            .filter_map(|item| match item {
                SseItem::Event(event) => Some(event),
                SseItem::IdOnly(_) => None,
            })
            .collect())
    }

    fn feed_bytes(&mut self, bytes: &[u8], events: &mut Vec<SseItem>) -> CoreResult<()> {
        for &b in bytes {
            self.feed_byte(b, events)?;
        }
        Ok(())
    }

    fn feed_byte(&mut self, b: u8, events: &mut Vec<SseItem>) -> CoreResult<()> {
        if self.pending_cr {
            self.pending_cr = false;
            if b == b'\n' {
                return Ok(());
            }
        }
        match b {
            b'\r' => {
                self.pending_cr = true;
                self.flush_line(events)?;
            }
            b'\n' => {
                self.flush_line(events)?;
            }
            _ => self.buf.push(b),
        }
        Ok(())
    }

    fn flush_line(&mut self, events: &mut Vec<SseItem>) -> CoreResult<()> {
        let mut line = std::mem::take(&mut self.buf);
        let res = self.process_line(&line, events);
        line.clear();
        self.buf = line;
        res
    }

    fn process_line(&mut self, line: &[u8], events: &mut Vec<SseItem>) -> CoreResult<()> {
        if line.is_empty() {
            if let Some(ev) = self.dispatch()? {
                events.push(ev);
            }
            return Ok(());
        }
        if line[0] == b':' {
            return Ok(());
        }
        let (field, value) = match line.iter().position(|&b| b == b':') {
            Some(idx) => {
                let mut val = &line[idx + 1..];
                if val.first() == Some(&b' ') {
                    val = &val[1..];
                }
                (&line[..idx], val)
            }
            None => (line, &[][..]),
        };

        match field {
            b"event" => {
                self.event_buf.clear();
                self.event_buf.extend_from_slice(value);
                self.has_event = true;
            }
            b"data" => {
                if self.has_data {
                    self.data_buf.push(b'\n');
                }
                self.data_buf.extend_from_slice(value);
                self.has_data = true;
            }
            b"id" if !value.contains(&0) => {
                let parsed = String::from_utf8(value.to_vec()).map_err(|e| {
                    self.reset_event();
                    CoreError::Parse {
                        detail: format!("invalid UTF-8 in SSE id: {e}"),
                    }
                })?;
                // Do not advance the resume cursor until the terminating blank line.
                // A transport interruption may leave the corresponding data incomplete.
                self.pending_id = Some(parsed);
            }
            b"retry" if !value.is_empty() && value.iter().all(|b| b.is_ascii_digit()) => {
                if let Ok(s) = std::str::from_utf8(value) {
                    if let Ok(ms) = s.parse::<u64>() {
                        self.retry = Some(ms);
                    }
                }
            }
            _ => {}
        }
        Ok(())
    }

    fn dispatch(&mut self) -> CoreResult<Option<SseItem>> {
        if let Some(id) = self.pending_id.as_ref() {
            self.last_event_id = Some(id.clone());
        }
        if !self.has_data {
            let id = self.pending_id.take();
            self.reset_event();
            return Ok(id.map(SseItem::IdOnly));
        }
        let data = String::from_utf8(std::mem::take(&mut self.data_buf)).map_err(|e| {
            self.reset_event();
            CoreError::Parse {
                detail: format!("invalid UTF-8 in SSE data: {e}"),
            }
        })?;
        let event = if self.has_event && !self.event_buf.is_empty() {
            Some(
                String::from_utf8(std::mem::take(&mut self.event_buf)).map_err(|e| {
                    self.reset_event();
                    CoreError::Parse {
                        detail: format!("invalid UTF-8 in SSE event name: {e}"),
                    }
                })?,
            )
        } else {
            self.event_buf.clear();
            None
        };
        let id = self.pending_id.take();
        let retry = self.retry;
        self.reset_event();
        Ok(Some(SseItem::Event(SseEvent {
            event,
            data,
            id,
            retry,
        })))
    }

    fn reset_event(&mut self) {
        self.event_buf.clear();
        self.has_event = false;
        self.data_buf.clear();
        self.has_data = false;
        self.pending_id = None;
        self.retry = None;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn parse_with_chunks(payload: &[u8], splits: &[usize]) -> Vec<SseEvent> {
        let mut parser = SseParser::new();
        let mut out = Vec::new();
        let mut start = 0;
        for &end in splits {
            out.extend(parser.push(&payload[start..end]).unwrap());
            start = end;
        }
        out.extend(parser.push(&payload[start..]).unwrap());
        out.extend(parser.finish().unwrap());
        out
    }

    #[test]
    fn parses_crlf_lf_cr_comments_bom_and_multiline_data() {
        let mut raw = vec![0xEF, 0xBB, 0xBF];
        raw.extend_from_slice(
            b": heartbeat comment\r\nevent: step.delta\r\nid: evt-1\r\nretry: 1500\r\ndata: line1\r\ndata:  line2\r\n\r\n: ignored\ndata:{\"ok\":true}\n\ndata: cr-only\r\rdata: trailing-unterminated",
        );
        let events = parse_with_chunks(&raw, &[]);
        assert_eq!(events.len(), 3);
        assert_eq!(events[0].event.as_deref(), Some("step.delta"));
        assert_eq!(events[0].id.as_deref(), Some("evt-1"));
        assert_eq!(events[0].retry, Some(1500));
        assert_eq!(events[0].data, "line1\n line2");
        assert_eq!(events[1].data, "{\"ok\":true}");
        assert_eq!(events[2].data, "cr-only");
    }

    #[test]
    fn exhaustive_byte_splits_for_multibyte_utf8_and_emoji() {
        let payload = concat!(
            "\u{FEFF}",
            ": keepalive\r\n",
            "event: msg\r\n",
            "data: Halo 🌍🚀👩‍💻 café 日本語 العربية\r\n",
            "data: 2nd line 👨‍👩‍👧‍👦\r\n",
            "\r\n",
            "data: akhir 🎉\n\n"
        )
        .as_bytes();

        let expected = parse_with_chunks(payload, &[]);
        assert_eq!(expected.len(), 2);
        assert_eq!(
            expected[0].data,
            "Halo 🌍🚀👩‍💻 café 日本語 العربية\n2nd line 👨‍👩‍👧‍👦"
        );
        assert_eq!(expected[1].data, "akhir 🎉");

        // Every single 1-cut split across every byte offset.
        for i in 0..=payload.len() {
            assert_eq!(parse_with_chunks(payload, &[i]), expected, "1-cut at {i}");
        }

        // Byte-by-byte streaming (splits inside every UTF-8 char, BOM, and CRLF).
        let single_byte_splits: Vec<usize> = (1..payload.len()).collect();
        assert_eq!(parse_with_chunks(payload, &single_byte_splits), expected);

        // Fixed small stride chunks (2, 3, 5, 7 bytes).
        for stride in [2, 3, 5, 7] {
            let splits: Vec<usize> = (stride..payload.len()).step_by(stride).collect();
            assert_eq!(
                parse_with_chunks(payload, &splits),
                expected,
                "stride={stride}"
            );
        }
    }

    #[test]
    fn handles_unbounded_large_event() {
        let big = "a".repeat(2 * 1024 * 1024);
        let payload = format!("data: {big}\n\n");
        let events = parse_with_chunks(payload.as_bytes(), &[1024, 1_000_000]);
        assert_eq!(events.len(), 1);
        assert_eq!(events[0].data.len(), big.len());
    }

    #[test]
    fn rejects_invalid_utf8_in_data() {
        let mut parser = SseParser::new();
        let err = parser.push(b"data: \xFF\xFE\n\n").unwrap_err();
        assert!(matches!(err, CoreError::Parse { .. }));
    }

    #[test]
    fn ordered_items_keep_id_only_frames_in_wire_order_across_chunks() {
        let payload = b"id: one\ndata: a\n\nid: two\n\nid:\n\ndata: b\n\n";
        let expected = vec![
            SseItem::Event(SseEvent {
                event: None,
                data: "a".into(),
                id: Some("one".into()),
                retry: None,
            }),
            SseItem::IdOnly("two".into()),
            SseItem::IdOnly(String::new()),
            SseItem::Event(SseEvent {
                event: None,
                data: "b".into(),
                id: None,
                retry: None,
            }),
        ];
        for split in 0..=payload.len() {
            let mut parser = SseParser::new();
            let mut items = parser.push_items(&payload[..split]).unwrap();
            items.extend(parser.push_items(&payload[split..]).unwrap());
            assert_eq!(items, expected, "split at {split}");
        }
    }

    #[test]
    fn short_clean_prefixes_do_not_look_like_incomplete_frames() {
        for payload in [b"\n".as_slice(), b"\n\n", b":\n", b"\r\n"] {
            for split in 0..=payload.len() {
                let mut parser = SseParser::new();
                assert!(parser.push(&payload[..split]).unwrap().is_empty());
                assert!(parser.push(&payload[split..]).unwrap().is_empty());
                assert!(
                    !parser.has_incomplete_frame(),
                    "payload={payload:?}, split={split}"
                );
                assert!(parser.finish().unwrap().is_empty());
            }
        }
        for payload in [b"\xef".as_slice(), b"\xef\xbb"] {
            let mut parser = SseParser::new();
            assert!(parser.push(payload).unwrap().is_empty());
            assert!(parser.has_incomplete_frame());
        }
    }

    #[test]
    fn resume_cursor_advances_only_on_complete_frame() {
        let mut parser = SseParser::new();
        let first = parser.push(b"id: e1\ndata: first\n\n").unwrap();
        assert_eq!(first[0].id.as_deref(), Some("e1"));
        assert_eq!(parser.last_event_id(), Some("e1"));

        assert!(parser
            .push(b"id: e2\ndata: unfinished\n")
            .unwrap()
            .is_empty());
        assert!(parser.has_incomplete_frame());
        assert_eq!(parser.last_event_id(), Some("e1"));
        assert!(parser.finish().unwrap().is_empty());
        assert_eq!(parser.last_event_id(), Some("e1"));

        let mut parser = SseParser::new();
        assert!(parser.push(b"id: heartbeat\n").unwrap().is_empty());
        assert!(parser.has_incomplete_frame());
        assert_eq!(parser.last_event_id(), None);
        assert!(parser.push(b"\n").unwrap().is_empty());
        assert_eq!(parser.last_event_id(), Some("heartbeat"));
        assert!(!parser.has_incomplete_frame());
        assert!(parser.push(b"id:\n").unwrap().is_empty());
        assert!(parser.has_incomplete_frame());
        assert!(parser.push(b"\n").unwrap().is_empty());
        assert_eq!(parser.last_event_id(), Some(""));
    }

    #[test]
    fn updates_last_event_id_on_id_only_frame() {
        let mut parser = SseParser::new();
        let evs = parser.push(b"id: hb-42\n\n").unwrap();
        assert!(evs.is_empty());
        assert_eq!(parser.last_event_id(), Some("hb-42"));
        assert!(!parser.has_incomplete_frame());

        assert!(parser.push(b": keep-alive").unwrap().is_empty());
        assert!(!parser.has_incomplete_frame());
        assert!(parser.push(b"\ndata: part\n").unwrap().is_empty());
        assert!(parser.has_incomplete_frame());
        assert_eq!(parser.push(b"\n").unwrap().len(), 1);
        assert!(!parser.has_incomplete_frame());
        assert!(parser.push(b"event: delta").unwrap().is_empty());
        assert!(parser.has_incomplete_frame());
    }
}
