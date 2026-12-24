package app.aistudio.mobile.rustbridge

import app.aistudio.mobile.contract.MarkdownStream
import app.aistudio.mobile.contract.MdBlock
import app.aistudio.mobile.contract.MdInline

internal class JvmMarkdownStream : MarkdownStream {
    private val buffer = StringBuilder()

    override fun append(chunk: String): List<MdBlock> {
        buffer.append(chunk)
        return parseBlocks(buffer.toString())
    }

    override fun finish(): List<MdBlock> = parseBlocks(buffer.toString())

    private fun parseBlocks(source: String): List<MdBlock> {
        if (source.isEmpty()) return emptyList()
        val lines = source.split('\n')
        val blocks = mutableListOf<MdBlock>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i].trimEnd('\r')
            when {
                line.isBlank() -> i++
                line.startsWith("```") || line.startsWith("~~~") -> {
                    val fence = line.substring(0, 3)
                    val lang = line.substring(3).trim().ifEmpty { null }
                    val codeLines = mutableListOf<String>()
                    i++
                    var closed = false
                    while (i < lines.size) {
                        val cur = lines[i].trimEnd('\r')
                        if (cur.trimStart().startsWith(fence) && cur.trim().all { it == fence[0] }) {
                            closed = true
                            i++
                            break
                        }
                        codeLines.add(cur)
                        i++
                    }
                    blocks.add(MdBlock.CodeBlock(lang, codeLines.joinToString("\n"), closed))
                }
                line.trim() == "$$" -> {
                    val mathLines = mutableListOf<String>()
                    i++
                    while (i < lines.size) {
                        val cur = lines[i].trimEnd('\r')
                        if (cur.trim() == "$$") {
                            i++
                            break
                        }
                        mathLines.add(cur)
                        i++
                    }
                    blocks.add(MdBlock.MathBlock(mathLines.joinToString("\n")))
                }
                RULE_REGEX.matches(line) -> {
                    blocks.add(MdBlock.Rule)
                    i++
                }
                HEADING_REGEX.matchEntire(line) != null -> {
                    val m = HEADING_REGEX.matchEntire(line)!!
                    blocks.add(MdBlock.Heading(m.groupValues[1].length, parseInlines(m.groupValues[2].trim())))
                    i++
                }
                line.trimStart().startsWith(">") -> {
                    val quoteLines = mutableListOf<String>()
                    while (i < lines.size) {
                        val cur = lines[i].trimEnd('\r')
                        val trimmed = cur.trimStart()
                        if (!trimmed.startsWith(">")) break
                        quoteLines.add(trimmed.removePrefix(">").removePrefix(" "))
                        i++
                    }
                    blocks.add(MdBlock.Quote(parseBlocks(quoteLines.joinToString("\n"))))
                }
                isTableHeader(lines, i) -> {
                    val headerCells = splitTableRow(lines[i].trimEnd('\r')).map { parseInlines(it) }
                    i += 2 // skip header and separator
                    val rows = mutableListOf<List<List<MdInline>>>()
                    while (i < lines.size) {
                        val cur = lines[i].trimEnd('\r')
                        if (!cur.contains('|') || cur.isBlank()) break
                        rows.add(splitTableRow(cur).map { parseInlines(it) })
                        i++
                    }
                    blocks.add(MdBlock.Table(headerCells, rows))
                }
                UNORDERED_ITEM_REGEX.matchEntire(line) != null -> {
                    val items = mutableListOf<List<MdBlock>>()
                    while (i < lines.size) {
                        val cur = lines[i].trimEnd('\r')
                        val m = UNORDERED_ITEM_REGEX.matchEntire(cur) ?: break
                        items.add(listOf(MdBlock.Paragraph(parseInlines(m.groupValues[1]))))
                        i++
                    }
                    blocks.add(MdBlock.ListBlock(ordered = false, items = items))
                }
                ORDERED_ITEM_REGEX.matchEntire(line) != null -> {
                    val items = mutableListOf<List<MdBlock>>()
                    while (i < lines.size) {
                        val cur = lines[i].trimEnd('\r')
                        val m = ORDERED_ITEM_REGEX.matchEntire(cur) ?: break
                        items.add(listOf(MdBlock.Paragraph(parseInlines(m.groupValues[1]))))
                        i++
                    }
                    blocks.add(MdBlock.ListBlock(ordered = true, items = items))
                }
                else -> {
                    val paraLines = mutableListOf<String>()
                    while (i < lines.size) {
                        val cur = lines[i].trimEnd('\r')
                        if (cur.isBlank() ||
                            cur.startsWith("```") ||
                            cur.startsWith("~~~") ||
                            cur.trim() == "$$" ||
                            HEADING_REGEX.matches(cur) ||
                            RULE_REGEX.matches(cur) ||
                            cur.trimStart().startsWith(">") ||
                            UNORDERED_ITEM_REGEX.matches(cur) ||
                            ORDERED_ITEM_REGEX.matches(cur) ||
                            isTableHeader(lines, i)
                        ) {
                            break
                        }
                        paraLines.add(cur)
                        i++
                    }
                    blocks.add(MdBlock.Paragraph(parseInlines(paraLines.joinToString("\n"))))
                }
            }
        }
        return blocks
    }

    private fun isTableHeader(lines: List<String>, index: Int): Boolean {
        if (index + 1 >= lines.size) return false
        val header = lines[index].trimEnd('\r')
        val sep = lines[index + 1].trimEnd('\r')
        return header.contains('|') && TABLE_SEP_REGEX.matches(sep)
    }

    private fun splitTableRow(row: String): List<String> =
        row.trim().trim('|').split('|').map { it.trim() }

    private fun parseInlines(text: String): List<MdInline> {
        if (text.isEmpty()) return emptyList()
        val result = mutableListOf<MdInline>()
        val plain = StringBuilder()

        fun flushPlain() {
            if (plain.isNotEmpty()) {
                result.add(MdInline.Text(plain.toString()))
                plain.clear()
            }
        }

        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                ch == '`' -> {
                    val end = text.indexOf('`', i + 1)
                    if (end != -1) {
                        flushPlain()
                        result.add(MdInline.Code(text.substring(i + 1, end)))
                        i = end + 1
                    } else {
                        plain.append(ch)
                        i++
                    }
                }
                ch == '[' -> {
                    val closeBracket = text.indexOf(']', i + 1)
                    if (closeBracket != -1 && closeBracket + 1 < text.length && text[closeBracket + 1] == '(') {
                        val closeParen = text.indexOf(')', closeBracket + 2)
                        if (closeParen != -1) {
                            flushPlain()
                            val label = text.substring(i + 1, closeBracket)
                            val url = text.substring(closeBracket + 2, closeParen).trim()
                            result.add(MdInline.Link(url, parseInlines(label)))
                            i = closeParen + 1
                        } else {
                            plain.append(ch)
                            i++
                        }
                    } else {
                        plain.append(ch)
                        i++
                    }
                }
                text.startsWith("**", i) || text.startsWith("__", i) -> {
                    val marker = text.substring(i, i + 2)
                    val end = text.indexOf(marker, i + 2)
                    if (end != -1) {
                        flushPlain()
                        result.add(MdInline.Bold(parseInlines(text.substring(i + 2, end))))
                        i = end + 2
                    } else {
                        plain.append(ch)
                        i++
                    }
                }
                ch == '*' || ch == '_' -> {
                    val end = text.indexOf(ch, i + 1)
                    if (end != -1 && end > i + 1) {
                        flushPlain()
                        result.add(MdInline.Italic(parseInlines(text.substring(i + 1, end))))
                        i = end + 1
                    } else {
                        plain.append(ch)
                        i++
                    }
                }
                else -> {
                    plain.append(ch)
                    i++
                }
            }
        }
        flushPlain()
        return result
    }

    private companion object {
        val HEADING_REGEX = Regex("^(#{1,6})\\s+(.*)$")
        val RULE_REGEX = Regex("^\\s*([-*_])(?:\\s*\\1){2,}\\s*$")
        val UNORDERED_ITEM_REGEX = Regex("^\\s*[-*+]\\s+(.*)$")
        val ORDERED_ITEM_REGEX = Regex("^\\s*\\d+\\.\\s+(.*)$")
        val TABLE_SEP_REGEX = Regex("^\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)+\\|?\\s*$")
    }
}
