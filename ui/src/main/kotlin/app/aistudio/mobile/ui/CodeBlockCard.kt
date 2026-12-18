package app.aistudio.mobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun CodeBlockCard(code: String, language: String?, defaultWrap: Boolean) {
    val context = LocalContext.current
    var wrap by rememberSaveable(defaultWrap) { mutableStateOf(defaultWrap) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary
    val styled = remember(code, accent) {
        AnnotatedString.Builder(code).apply {
            codeKeywordSpans(code).forEach { range ->
                addStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold), range.first, range.last + 1)
            }
        }.toAnnotatedString()
    }
    val copyLabel = stringResource(R.string.copy_code)
    val copy = { copyText(context, copyLabel, code) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(language ?: stringResource(R.string.code_label), style = MaterialTheme.typography.labelMedium)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = copy) { Text(copyLabel) }
                TextButton(onClick = { wrap = !wrap }) { Text(stringResource(if (wrap) R.string.code_no_wrap else R.string.code_wrap)) }
                TextButton(onClick = { fullscreen = true }) { Text(stringResource(R.string.code_fullscreen)) }
            }
            CodeText(styled, wrap)
        }
    }
    if (fullscreen) Dialog(onDismissRequest = { fullscreen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(16.dp)) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    TextButton(onClick = { fullscreen = false }) { Text(stringResource(R.string.close_view)) }
                    TextButton(onClick = copy) { Text(copyLabel) }
                    TextButton(onClick = { wrap = !wrap }) { Text(stringResource(if (wrap) R.string.code_no_wrap else R.string.code_wrap)) }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { CodeText(styled, wrap) }
            }
        }
    }
}

@Composable
private fun CodeText(code: AnnotatedString, wrap: Boolean) {
    Text(code, if (wrap) Modifier.fillMaxWidth() else Modifier.horizontalScroll(rememberScrollState()),
        softWrap = wrap, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
}

internal fun copyText(context: Context, label: String, text: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
}

// A deliberately small, language-neutral highlighter; skip huge streaming blocks.
private val codeTokens = Regex("\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'|//[^\\n]*|#[^\\n]*|[A-Za-z_][A-Za-z_0-9]*")
private val codeKeywords = setOf("fun", "val", "var", "class", "interface", "def", "function", "const", "let",
    "return", "if", "else", "for", "while", "import", "export", "true", "false", "null", "None")

internal fun codeKeywordSpans(code: String): List<IntRange> =
    if (code.length > 48_000) emptyList() else codeTokens.findAll(code)
        .filter { it.value in codeKeywords }.map { it.range }.toList()
