package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.MarkdownService
import app.aistudio.mobile.contract.MarkdownStream
import app.aistudio.mobile.contract.MdBlock
import app.aistudio.mobile.contract.MdInline

/**
 * Offline catalog subset: paragraphs, ATX headings, triple-backtick fences,
 * and simple non-nested bold, italic, inline code and links.
 * This is not a CommonMark implementation or a substitute for the Rust parser.
 * Reparse the accumulated demo text so a delimiter split between chunks works.
 */
internal class CatalogMarkdown : MarkdownService {
    override fun newStream(): MarkdownStream = object : MarkdownStream {
        private val text = StringBuilder()
        override fun append(chunk: String): List<MdBlock> {
            text.append(chunk)
            return parseCatalogMarkdown(text.toString())
        }
        override fun finish(): List<MdBlock> = parseCatalogMarkdown(text.toString())
    }
}

internal fun parseCatalogMarkdown(input: String): List<MdBlock> {
    if (input.isEmpty()) return emptyList()
    val blocks = mutableListOf<MdBlock>()
    val paragraph = mutableListOf<String>()
    val code = mutableListOf<String>()
    var inFence = false
    var language: String? = null
    fun inline(text: String): List<MdInline> = parseCatalogInline(text)
    fun flushParagraph() {
        if (paragraph.isNotEmpty()) {
            blocks.add(MdBlock.Paragraph(inline(paragraph.joinToString("\n"))))
            paragraph.clear()
        }
    }
    for (line in input.split('\n')) {
        if (inFence) {
            if (line.trim() == "```") {
                blocks.add(MdBlock.CodeBlock(language, code.joinToString("\n"), closed = true))
                code.clear()
                inFence = false
                language = null
            } else code.add(line)
        } else if (line.startsWith("```") && !line.drop(3).contains('`')) {
            flushParagraph()
            inFence = true
            language = line.drop(3).trim().ifEmpty { null }
        } else {
            val marks = line.takeWhile { it == '#' }.length
            when {
                line.isBlank() -> flushParagraph()
                marks in 1..6 && line.length > marks && line[marks] == ' ' -> {
                    flushParagraph()
                    blocks.add(MdBlock.Heading(marks, inline(line.drop(marks + 1))))
                }
                else -> paragraph.add(line)
            }
        }
    }
    flushParagraph()
    if (inFence) blocks.add(MdBlock.CodeBlock(language, code.joinToString("\n"), closed = false))
    return blocks
}

/** Simple non-nested tokens only; this is not a CommonMark inline parser. */
internal fun parseCatalogInline(text: String): List<MdInline> {
    // The catalog reparses streaming snapshots on the UI thread. Bound the
    // regex subset and preserve larger inputs literally rather than stalling.
    if (text.length > 4096) return listOf(MdInline.Text(text))
    val result = mutableListOf<MdInline>()
    var start = 0
    for (match in catalogInlineToken.findAll(text)) {
        if (match.range.first > start) result.add(MdInline.Text(text.substring(start, match.range.first)))
        val groups = match.groupValues
        result.add(when {
            groups[1].isNotEmpty() -> MdInline.Bold(listOf(MdInline.Text(groups[1])))
            groups[2].isNotEmpty() -> MdInline.Italic(listOf(MdInline.Text(groups[2])))
            groups[3].isNotEmpty() -> MdInline.Code(groups[3])
            else -> MdInline.Link(groups[5], listOf(MdInline.Text(groups[4])))
        })
        start = match.range.last + 1
    }
    if (start < text.length) result.add(MdInline.Text(text.substring(start)))
    return result
}

private val catalogInlineToken = Regex(
    "\\*\\*([^*\\n]+)\\*\\*|\\*([^*\\n]+)\\*|`([^`\\n]+)`|\\[([^\\]\\n]+)\\]\\(([^\\s)]+)\\)"
)
