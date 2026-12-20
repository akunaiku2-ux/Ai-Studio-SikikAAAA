package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.MarkdownService
import app.aistudio.mobile.contract.MarkdownStream
import app.aistudio.mobile.contract.MdBlock
import app.aistudio.mobile.contract.MdInline

/**
 * Offline catalog subset: paragraphs, ATX headings and triple-backtick fences.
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
    fun inline(text: String): List<MdInline> = listOf(MdInline.Text(text))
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
