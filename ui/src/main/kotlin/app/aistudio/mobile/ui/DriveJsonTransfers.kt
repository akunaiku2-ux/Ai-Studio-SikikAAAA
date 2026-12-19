package app.aistudio.mobile.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.LibraryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withContext
import java.io.InputStream

@Composable
internal fun DriveJsonTransfers(library: LibraryRepository, activeSession: String?, openChat: (String) -> Unit) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Int?>(null) }
    var failed by remember { mutableStateOf(false) }
    // Do not restore a pending picker across account changes or process death.
    var importing by remember { mutableStateOf(false) }
    var exportSession by remember { mutableStateOf<String?>(null) }

    fun transfer(action: suspend () -> Unit) {
        busy = true
        failed = false
        message = null
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: JsonSizeLimit) { failed = true; message = R.string.settings_json_limit }
            catch (e: Exception) { failed = true; message = jsonTransferErrorMessage(e) }
            finally { busy = false }
        }
    }

    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val ready = importing
        importing = false
        if (ready && uri?.scheme == "content") transfer {
            val json = withContext(Dispatchers.IO) {
                val readContext = coroutineContext
                requireNotNull(resolver.openInputStream(uri)).use { input ->
                    readPromptJson(input) { readContext.ensureActive() }
                }
            }
            importJsonAndOpen(library, json, openChat)
        }
    }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val session = exportSession
        exportSession = null
        if (session != null && uri?.scheme == "content") transfer {
            exportJsonAndWrite(library, session) { json ->
                withContext(Dispatchers.IO) {
                    requireNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter(Charsets.UTF_8).use { it.write(json) }
                }
            }
            message = R.string.settings_json_saved
        }
    }

    Text(stringResource(R.string.settings_json_title), style = MaterialTheme.typography.titleMedium)
    val enabled = !busy && !importing && exportSession == null
    Column {
        TextButton(enabled = enabled, onClick = {
            importing = true
            failed = false
            message = null
            if (!launchJsonPicker { importPicker.launch(arrayOf("application/json", "text/plain")) }) {
                importing = false; failed = true; message = R.string.settings_json_failure
            }
        }) { Text(stringResource(R.string.settings_json_import)) }
        TextButton(enabled = enabled && activeSession != null, onClick = {
            val session = activeSession ?: return@TextButton
            exportSession = session
            failed = false
            message = null
            if (!launchJsonPicker { exportPicker.launch("ai-studio-prompt.json") }) {
                exportSession = null; failed = true; message = R.string.settings_json_failure
            }
        }) { Text(stringResource(R.string.settings_json_export)) }
    }
    if (activeSession == null) Text(stringResource(R.string.settings_json_no_session))
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))
    message?.let { Text(stringResource(it), Modifier.politeStatus(), color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) }
}

/** Only expected picker-availability errors become user-facing failures. */
internal fun launchJsonPicker(launch: () -> Unit): Boolean = try {
    launch()
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

internal class JsonSizeLimit : Exception()

internal fun readPromptJson(
    input: InputStream, limit: Int = 4 * 1024 * 1024, checkCancellation: () -> Unit = {},
): String {
    require(limit > 0)
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var remaining = limit
    while (true) {
        checkCancellation()
        val count = input.read(buffer)
        checkCancellation()
        if (count < 0) break
        if (count == 0) {
            // A broken or non-blocking provider may return zero despite a non-empty buffer.
            // Consume one byte to guarantee progress instead of spinning forever.
            val byte = input.read()
            checkCancellation()
            if (byte < 0) break
            if (remaining == 0) throw JsonSizeLimit()
            output.write(byte)
            remaining--
        } else {
            if (count > remaining) throw JsonSizeLimit()
            output.write(buffer, 0, count)
            remaining -= count
        }
    }
    checkCancellation()
    return Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(output.toByteArray())).toString().removePrefix("\uFEFF")
}

/** A repository may return after its caller has been cancelled (e.g. a blocking provider).
 * Do not navigate or begin writing with that stale result. This cannot undo repository side effects. */
internal suspend fun importJsonAndOpen(library: LibraryRepository, json: String, openChat: (String) -> Unit) {
    val session = library.importJson(json)
    coroutineContext.ensureActive()
    openChat(session.id)
}

internal suspend fun exportJsonAndWrite(library: LibraryRepository, session: String, write: suspend (String) -> Unit) {
    val json = library.exportJson(session)
    coroutineContext.ensureActive()
    write(json)
    coroutineContext.ensureActive()
}

/** Safe, actionable transfer errors; never include JSON or provider exception details. */
internal fun jsonTransferErrorMessage(error: Throwable): Int = when (error) {
    is CoreError.Unauthorized, is CoreError.Forbidden -> R.string.settings_auth_error
    is CoreError.Network, is CoreError.Timeout -> R.string.chat_network_error
    is CoreError.RateLimited -> R.string.chat_quota_error
    is CoreError.Parse, is java.nio.charset.CharacterCodingException -> R.string.settings_json_invalid
    is SecurityException -> R.string.settings_json_permission
    else -> R.string.settings_json_failure
}
