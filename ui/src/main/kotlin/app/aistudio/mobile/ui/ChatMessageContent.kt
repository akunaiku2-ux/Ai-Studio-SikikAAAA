package app.aistudio.mobile.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.contract.*

@Composable
internal fun ChatMessageContent(message: ChatMessage, markdown: MarkdownService) {
    val textParts = message.parts.filterIsInstance<Part.Text>()
    val body = textParts.filterNot { it.isThought }.joinToString("\n") { it.text }
    if (message.role == "user") {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.large) {
            Text(body, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyLarge)
        }
        return
    }
    val thoughts = textParts.filter { it.isThought }.joinToString("\n") { it.text }
    var expanded by rememberSaveable { mutableStateOf(false) }
    // A contract snapshot can replace earlier text, so build an AST from that snapshot.
    val blocks = remember(markdown, body, message.isStreaming) {
        if (body.isEmpty()) emptyList() else try {
            val stream = markdown.newStream()
            val snapshot = stream.append(body)
            if (message.isStreaming) snapshot else stream.finish()
        } catch (_: CoreError) {
            listOf(MdBlock.Paragraph(listOf(MdInline.Text(body))))
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (thoughts.isNotEmpty()) {
            TextButton(onClick = { expanded = !expanded }) {
                Text(stringResource(if (expanded) R.string.hide_thoughts else R.string.show_thoughts))
            }
            if (expanded) Text(thoughts, style = MaterialTheme.typography.bodyMedium)
        }
        if (message.isStreaming) LinearProgressIndicator(Modifier.fillMaxWidth())
        MarkdownBlocks(blocks)
    }
}

@Composable
private fun MarkdownBlocks(blocks: List<MdBlock>) {
    for (block in blocks) when (block) {
        is MdBlock.Heading -> Text(styled(block.inlines), style = if (block.level == 1)
            MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium)
        is MdBlock.Paragraph -> Text(styled(block.inlines), style = MaterialTheme.typography.bodyLarge)
        is MdBlock.CodeBlock -> Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium) {
            Column(Modifier.padding(12.dp)) {
                block.language?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                Text(block.code, Modifier.horizontalScroll(rememberScrollState()), fontFamily = FontFamily.Monospace)
            }
        }
        is MdBlock.ListBlock -> block.items.forEachIndexed { i, item ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (block.ordered) "${i + 1}." else "•")
                Column(Modifier.weight(1f)) { MarkdownBlocks(item) }
            }
        }
        is MdBlock.Quote -> Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(12.dp)) { MarkdownBlocks(block.children) }
        }
        is MdBlock.Table -> Column(Modifier.horizontalScroll(rememberScrollState())) {
            for ((index, cells) in (listOf(block.header) + block.rows).withIndex()) {
                Row {
                    for (cell in cells) Text(styled(cell), Modifier.width(144.dp).padding(8.dp),
                        fontWeight = if (index == 0) FontWeight.Bold else FontWeight.Normal)
                }
                HorizontalDivider()
            }
        }
        is MdBlock.MathBlock -> Text(block.latex, fontFamily = FontFamily.Monospace)
        MdBlock.Rule -> HorizontalDivider()
    }
}

private fun styled(inlines: List<MdInline>) = buildAnnotatedString {
    fun emit(nodes: List<MdInline>) {
        for (node in nodes) when (node) {
            is MdInline.Text -> append(node.text)
            is MdInline.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { emit(node.children) }
            is MdInline.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { emit(node.children) }
            is MdInline.Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(node.text) }
            is MdInline.Link -> emit(node.children)
        }
    }
    emit(inlines)
}
