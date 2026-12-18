package app.aistudio.mobile.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.aistudio.mobile.contract.ChatMessage
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.designsystem.TabularText

@Composable
internal fun MessageActions(message: ChatMessage, enabled: Boolean, onRegenerate: () -> Unit, onEdit: (String) -> Unit) {
    val context = LocalContext.current
    val body = message.parts.filterIsInstance<Part.Text>().filterNot { it.isThought }.joinToString("\n") { it.text }
    var edit by rememberSaveable { mutableStateOf<String?>(null) }
    var showUsage by rememberSaveable { mutableStateOf(false) }
    val copyLabel = stringResource(R.string.copy_markdown)
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        if (message.role == "model") TextButton(enabled = enabled, onClick = onRegenerate) { Text(stringResource(R.string.regenerate)) }
        if (message.role == "user" && body.isNotBlank()) TextButton(enabled = enabled, onClick = { edit = body }) {
            Text(stringResource(R.string.edit_rerun))
        }
        if (body.isNotBlank()) TextButton(onClick = { copyText(context, copyLabel, body) }) { Text(copyLabel) }
        if (message.usage != null) TextButton(onClick = { showUsage = true }) { Text(stringResource(R.string.token_details)) }
    }
    val editText = edit
    if (editText != null) AlertDialog(onDismissRequest = { edit = null },
        title = { Text(stringResource(R.string.edit_rerun)) },
        text = { OutlinedTextField(editText, { edit = it }, maxLines = 6) },
        confirmButton = { TextButton(enabled = enabled && editText.isNotBlank(), onClick = { edit = null; onEdit(editText) }) {
            Text(stringResource(R.string.edit_rerun))
        } },
        dismissButton = { TextButton(onClick = { edit = null }) { Text(stringResource(R.string.close_view)) } },
    )
    val usage = message.usage
    if (showUsage && usage != null) AlertDialog(onDismissRequest = { showUsage = false },
        title = { Text(stringResource(R.string.token_details)) },
        text = { TabularText(stringResource(R.string.token_breakdown, usage.promptTokens, usage.outputTokens, usage.thoughtTokens, usage.totalTokens)) },
        confirmButton = { TextButton(onClick = { showUsage = false }) { Text(stringResource(R.string.close_view)) } },
    )
}
