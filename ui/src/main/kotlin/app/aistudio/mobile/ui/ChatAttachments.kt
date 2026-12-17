package app.aistudio.mobile.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.contract.ChatRepository
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.UploadEvent
import app.aistudio.mobile.designsystem.AiModalSheet
import app.aistudio.mobile.designsystem.LocalSheetClose
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.UUID

internal data class PendingAttachment(val id: String, val name: String, val part: Part.FileData)

@Composable
internal fun AttachmentPicker(
    chats: ChatRepository,
    enabled: Boolean,
    onUploaded: (PendingAttachment) -> Unit,
    onBusy: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var show by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun upload(source: AttachmentSource) {
        if (job != null) return
        onBusy(true)
        error = null
        progress = null
        job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            var temp: File? = null
            try {
                val (file, metadata) = withContext(Dispatchers.IO) {
                    val created = File.createTempFile("upload-", ".part", context.cacheDir)
                    temp = created
                    created to source.write(context, created)
                }
                var result: UploadEvent.Done? = null
                chats.upload(file.absolutePath, metadata.mime, metadata.name).collect { event ->
                    when (event) {
                        is UploadEvent.Progress -> progress = uploadFraction(event.sentBytes, event.totalBytes)
                        is UploadEvent.Done -> result = event
                    }
                }
                val done = result ?: error("Upload completed without a file URI")
                onUploaded(PendingAttachment(UUID.randomUUID().toString(), done.name, Part.FileData(done.mimeType, done.fileUri)))
            } catch (e: CancellationException) {
                throw e
            } catch (_: AttachmentLimitExceeded) {
                error = R.string.attachment_limit
            } catch (_: Exception) {
                error = R.string.attachment_error
            } finally {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { temp?.delete() }
                job = null
                onBusy(false)
            }
        }
        job?.start()
    }

    val document = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) upload(AttachmentSource.Document(uri))
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) upload(AttachmentSource.Photo(bitmap))
    }
    Column(Modifier.padding(horizontal = 16.dp)) {
        Row {
            TextButton(enabled = enabled && job == null, onClick = { show = true }) {
                Text(stringResource(R.string.attachment_add))
            }
            if (job != null) TextButton(onClick = { job?.cancel() }) {
                Text(stringResource(R.string.attachment_cancel))
            }
        }
        if (job != null) {
            val fraction = progress
            if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        }
        error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
    }
    if (show) AiModalSheet({ show = false }) {
        val close = LocalSheetClose.current
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            TextButton(onClick = { close(); document.launch(arrayOf("image/*")) }) { Text(stringResource(R.string.attachment_gallery)) }
            TextButton(onClick = { close(); document.launch(arrayOf("application/pdf", "text/*", "application/json")) }) {
                Text(stringResource(R.string.attachment_document))
            }
            TextButton(onClick = { close(); document.launch(arrayOf("audio/*")) }) { Text(stringResource(R.string.attachment_audio)) }
            TextButton(onClick = {
                close()
                try { camera.launch(null) } catch (_: android.content.ActivityNotFoundException) { error = R.string.attachment_camera_unavailable }
            }) { Text(stringResource(R.string.attachment_camera)) }
        }
    }
}

internal fun uploadFraction(sent: Long, total: Long): Float? =
    if (total <= 0L) null else (sent.toDouble() / total).coerceIn(0.0, 1.0).toFloat()

private const val MAX_ATTACHMENT_BYTES = 20L * 1024 * 1024
private class AttachmentLimitExceeded : Exception()
private data class AttachmentMetadata(val name: String, val mime: String)

private sealed interface AttachmentSource {
    fun write(context: Context, target: File): AttachmentMetadata

    data class Document(val uri: Uri) : AttachmentSource {
        override fun write(context: Context, target: File): AttachmentMetadata {
            require(uri.scheme == "content")
            val resolver = context.contentResolver
            val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
            val mime = resolver.getType(uri) ?: "application/octet-stream"
            val safeName = name?.substringAfterLast('/')?.substringAfterLast('\\')?.take(160)
            requireNotNull(resolver.openInputStream(uri)).use { input -> copyBounded(input, target) }
            return AttachmentMetadata(safeName?.takeUnless(String::isBlank) ?: "attachment", mime)
        }
    }

    data class Photo(val bitmap: Bitmap) : AttachmentSource {
        override fun write(context: Context, target: File): AttachmentMetadata {
            target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
            if (target.length() > MAX_ATTACHMENT_BYTES) throw AttachmentLimitExceeded()
            return AttachmentMetadata("camera.jpg", "image/jpeg")
        }
    }
}

private fun copyBounded(input: InputStream, target: File) {
    target.outputStream().use { output ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            if (total > MAX_ATTACHMENT_BYTES) throw AttachmentLimitExceeded()
            output.write(buffer, 0, count)
        }
    }
}
