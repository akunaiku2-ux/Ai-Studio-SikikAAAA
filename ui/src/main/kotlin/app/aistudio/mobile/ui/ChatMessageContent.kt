package app.aistudio.mobile.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.designsystem.StudioProgress
import app.aistudio.mobile.designsystem.TabularText
import app.aistudio.mobile.contract.*

@Composable
internal fun ChatMessageContent(message: ChatMessage, markdown: MarkdownService, wrapCode: Boolean, observedThinkingMillis: Long? = null) {
    val textParts = message.parts.filterIsInstance<Part.Text>()
    val body = textParts.filterNot { it.isThought }.joinToString("\n") { it.text }
    val attachmentTypes = remember(message.parts) { attachmentMimeTypes(message.parts) }
    if (message.role == "user") {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (body.isNotEmpty()) Text(body, style = MaterialTheme.typography.bodyLarge)
                AttachmentDescriptions(attachmentTypes)
            }
        }
        return
    }
    val thoughts = textParts.filter { it.isThought }.joinToString("\n") { it.text }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val renderer = remember(markdown, message.id) { MarkdownSnapshot(markdown) }
    val blocks = remember(renderer, body, message.isStreaming) { renderer.render(body, message.isStreaming) }
    val context = LocalContext.current
    var linkFailed by remember(message.id) { mutableStateOf(false) }
    val openLink: (String) -> Unit = { url -> linkFailed = !openWebLink(context, url) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (thoughts.isNotEmpty()) {
            TextButton(onClick = { expanded = !expanded }) {
                Text(stringResource(if (expanded) R.string.hide_thoughts else R.string.show_thoughts))
            }
            observedThinkingMillis?.let { TabularText(stringResource(R.string.thinking_observed_duration, it / 1000)) }
            if (expanded) Text(thoughts, style = MaterialTheme.typography.bodyMedium)
        }
        if (message.isStreaming) StudioProgress(Modifier.fillMaxWidth())
        MarkdownBlocks(blocks, wrapCode, openLink)
        if (linkFailed) Text(stringResource(R.string.citation_open_error), color = MaterialTheme.colorScheme.error)
        AttachmentDescriptions(attachmentTypes)
        CitationLinks(message.citations)
    }
}

@Composable
private fun AttachmentDescriptions(mimeTypes: List<String>) {
    mimeTypes.forEach { mime ->
        Text(stringResource(R.string.chat_attachment_type, mime), style = MaterialTheme.typography.labelMedium)
    }
}

internal fun attachmentMimeTypes(parts: List<Part>): List<String> = parts.mapNotNull { part ->
    when (part) {
        is Part.FileData -> part.mimeType
        is Part.InlineData -> part.mimeType
        else -> null
    }
}.map { it.ifBlank { "application/octet-stream" } }

@Composable
private fun MarkdownBlocks(blocks: List<MdBlock>, wrapCode: Boolean, onLinkClick: (String) -> Unit) {
    val linkColor = MaterialTheme.colorScheme.primary
    for (block in blocks) when (block) {
        is MdBlock.Heading -> Text(styled(block.inlines, linkColor, onLinkClick), style = if (block.level == 1)
            MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium)
        is MdBlock.Paragraph -> Text(styled(block.inlines, linkColor, onLinkClick), style = MaterialTheme.typography.bodyLarge)
        is MdBlock.CodeBlock -> CodeBlockCard(block.code, block.language, wrapCode)
        is MdBlock.ListBlock -> block.items.forEachIndexed { i, item ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (block.ordered) "${i + 1}." else "•")
                Column(Modifier.weight(1f)) { MarkdownBlocks(item, wrapCode, onLinkClick) }
            }
        }
        is MdBlock.Quote -> Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(12.dp)) { MarkdownBlocks(block.children, wrapCode, onLinkClick) }
        }
        is MdBlock.Table -> Column(Modifier.horizontalScroll(rememberScrollState())) {
            for ((index, cells) in (listOf(block.header) + block.rows).withIndex()) {
                Row {
                    for (cell in cells) Text(styled(cell, linkColor, onLinkClick), Modifier.width(144.dp).padding(8.dp),
                        fontWeight = if (index == 0) FontWeight.Bold else FontWeight.Normal)
                }
                HorizontalDivider()
            }
        }
        is MdBlock.MathBlock -> Text(block.latex, fontFamily = FontFamily.Monospace)
        MdBlock.Rule -> HorizontalDivider()
    }
}

@Composable
private fun CitationLinks(citations: List<Citation>) {
    val context = LocalContext.current
    var failed by remember(citations) { mutableStateOf(false) }
    val links = remember(citations) { citations.filter { isWebCitation(it.uri) }.distinctBy { it.uri } }
    if (links.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        links.forEach { citation ->
            val uri = Uri.parse(citation.uri)
            AssistChip(onClick = {
                failed = !openWebLink(context, citation.uri)
            }, label = { Text((citation.title?.takeUnless(String::isBlank) ?: uri.host.orEmpty()).take(70), maxLines = 1) })
        }
    }
    if (failed) Text(stringResource(R.string.citation_open_error), color = MaterialTheme.colorScheme.error)
}

private fun openWebLink(context: android.content.Context, url: String): Boolean {
    if (!isWebCitation(url)) return false
    return try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

internal fun isWebCitation(value: String): Boolean = try {
    val uri = java.net.URI(value)
    (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) && !uri.host.isNullOrBlank() && uri.userInfo == null
} catch (_: java.net.URISyntaxException) {
    false
}

internal fun styled(inlines: List<MdInline>, linkColor: Color, onLinkClick: (String) -> Unit) = buildAnnotatedString {
    fun emit(nodes: List<MdInline>, insideLink: Boolean = false) {
        for (node in nodes) when (node) {
            is MdInline.Text -> append(node.text)
            is MdInline.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { emit(node.children, insideLink) }
            is MdInline.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { emit(node.children, insideLink) }
            is MdInline.Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(node.text) }
            is MdInline.Link -> if (!insideLink && isWebCitation(node.url)) {
                val link = LinkAnnotation.Url(node.url,
                    styles = TextLinkStyles(style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)),
                    linkInteractionListener = LinkInteractionListener { onLinkClick(node.url) })
                withLink(link) { emit(node.children, insideLink = true) }
            } else emit(node.children, insideLink)
        }
    }
    emit(inlines)
}
