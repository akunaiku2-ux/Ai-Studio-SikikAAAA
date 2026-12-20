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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.contract.ChatRepository
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.UploadEvent
import app.aistudio.mobile.designsystem.AiModalSheet
import app.aistudio.mobile.designsystem.LocalSheetClose
import app.aistudio.mobile.designsystem.StudioProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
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
    // The external picker is part of the attachment operation. Lock submission
    // until it returns so a late result cannot land on an already-sent draft.
    var pendingPicker by rememberSaveable { mutableStateOf<String?>(null) }
    SideEffect { onBusy(pendingPicker != null || job != null) }
    // Restored pending state may still receive a result after rotation or process
    // recreation; it does not prove that the platform lost the callback.
    // Recovery releases send, but quarantine that picker kind until its old
    // callback arrives. Reusing its launcher sooner could misattribute a stale
    // result to a new request, because ActivityResult carries no request token.
    var abandonedDocument by rememberSaveable { mutableStateOf(false) }
    var abandonedCamera by rememberSaveable { mutableStateOf(false) }
    var pickerLaunchedHere by remember { mutableStateOf(false) }
    var showPickerRecovery by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (pendingPicker != null && !pickerLaunchedHere) showPickerRecovery = true
    }

    fun upload(source: AttachmentSource) {
        if (job != null) return
        onBusy(true)
        error = null
        progress = null
        job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            var temp: File? = null
            try {
                val (file, metadata) = withContext(Dispatchers.IO) {
                    val copyContext = coroutineContext
                    val created = File.createTempFile("upload-", ".part", context.cacheDir)
                    temp = created
                    created to source.write(context, created) { copyContext.ensureActive() }
                }
                deliverCompletedUpload(upload = {
                    coroutineContext.ensureActive()
                    var result: UploadEvent.Done? = null
                    chats.upload(file.absolutePath, metadata.mime, metadata.name).collect { event ->
                        coroutineContext.ensureActive()
                        when (event) {
                            is UploadEvent.Progress -> progress = uploadFraction(event.sentBytes, event.totalBytes)
                            is UploadEvent.Done -> result = event
                        }
                    }
                    result ?: error("Upload completed without a file URI")
                }, onUploaded = onUploaded)
            } catch (e: CancellationException) {
                throw e
            } catch (_: AttachmentLimitExceeded) {
                coroutineContext.ensureActive()
                error = R.string.attachment_limit
            } catch (_: Exception) {
                coroutineContext.ensureActive()
                error = R.string.attachment_error
            } finally {
                cleanupAttachmentAndReset(cleanup = {
                    try { temp?.delete() } catch (_: SecurityException) { /* Best effort. */ }
                }, reset = { job = null; onBusy(false) })
            }
        }
        job?.start()
    }

    val document = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (abandonedDocument) {
            abandonedDocument = false
        } else if (pendingPicker == "document") {
            val accept = acceptAttachmentPickerResult(pendingPicker, "document", enabled, uri != null)
            pendingPicker = null
            if (accept && uri != null) upload(AttachmentSource.Document(uri)) else onBusy(job != null)
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (abandonedCamera) {
            abandonedCamera = false
        } else if (pendingPicker == "camera") {
            val accept = acceptAttachmentPickerResult(pendingPicker, "camera", enabled, bitmap != null)
            pendingPicker = null
            if (accept && bitmap != null) upload(AttachmentSource.Photo(bitmap)) else onBusy(job != null)
        }
    }
    fun launchPicker(kind: String, failure: Int, launch: () -> Unit) {
        if (pendingPicker != null || job != null || !enabled ||
            (kind == "document" && abandonedDocument) || (kind == "camera" && abandonedCamera)) return
        pendingPicker = kind
        pickerLaunchedHere = true
        showPickerRecovery = false
        onBusy(true)
        try { launch() }
        catch (_: android.content.ActivityNotFoundException) { pendingPicker = null; onBusy(false); error = failure }
        catch (_: SecurityException) { pendingPicker = null; onBusy(false); error = failure }
    }
    fun openDocument(mimeTypes: Array<String>) {
        launchPicker("document", R.string.attachment_error) { document.launch(mimeTypes) }
    }
    Column(Modifier.padding(horizontal = 16.dp)) {
        Row {
            TextButton(enabled = enabled && job == null && pendingPicker == null, onClick = { show = true }) {
                Text(stringResource(R.string.attachment_add))
            }
            if (job != null) TextButton(onClick = { job?.cancel() }) {
                Text(stringResource(R.string.attachment_cancel))
            }
        }
        if (showPickerRecovery && pendingPicker != null) {
            TextButton(onClick = {
                when (pendingPicker) {
                    "document" -> abandonedDocument = true
                    "camera" -> abandonedCamera = true
                }
                pendingPicker = null
                showPickerRecovery = false
                error = null
                onBusy(job != null)
            }) { Text(stringResource(R.string.attachment_picker_recover)) }
        }
        if (abandonedDocument || abandonedCamera) {
            Text(stringResource(R.string.attachment_picker_waiting_old), Modifier.politeStatus(),
                color = MaterialTheme.colorScheme.error)
        }
        if (job != null) {
            StudioProgress(Modifier.fillMaxWidth(), fraction = progress)
        }
        error?.let { Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error) }
    }
    if (show) AiModalSheet({ show = false }) {
        val close = LocalSheetClose.current
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            TextButton(enabled = !abandonedDocument, onClick = { close(); openDocument(arrayOf("image/*")) }) { Text(stringResource(R.string.attachment_gallery)) }
            TextButton(enabled = !abandonedDocument, onClick = { close(); openDocument(arrayOf("application/pdf", "text/*", "application/json")) }) {
                Text(stringResource(R.string.attachment_document))
            }
            TextButton(enabled = !abandonedDocument, onClick = { close(); openDocument(arrayOf("audio/*")) }) { Text(stringResource(R.string.attachment_audio)) }
            TextButton(enabled = !abandonedCamera, onClick = {
                close()
                launchPicker("camera", R.string.attachment_camera_unavailable) { camera.launch(null) }
            }) { Text(stringResource(R.string.attachment_camera)) }
        }
    }
}

/** Ignore unsolicited results and results returned after the composer becomes unavailable. */
internal fun acceptAttachmentPickerResult(pending: String?, kind: String, enabled: Boolean, hasResult: Boolean): Boolean =
    pending == kind && enabled && hasResult

/** A non-cooperative uploader may return after cancellation; never attach that stale result. */
internal suspend fun deliverCompletedUpload(
    upload: suspend () -> UploadEvent.Done,
    onUploaded: (PendingAttachment) -> Unit,
) {
    val done = upload()
    coroutineContext.ensureActive()
    onUploaded(PendingAttachment(UUID.randomUUID().toString(), done.name, Part.FileData(done.mimeType, done.fileUri)))
}

/** Return from IO inside NonCancellable before resetting UI; a cancelled caller must not skip reset. */
internal suspend fun cleanupAttachmentAndReset(cleanup: suspend () -> Unit, reset: () -> Unit) {
    withContext(kotlinx.coroutines.NonCancellable) {
        try { withContext(Dispatchers.IO) { cleanup() } } finally { reset() }
    }
}

internal fun uploadFraction(sent: Long, total: Long): Float? =
    if (total <= 0L) null else (sent.toDouble() / total).coerceIn(0.0, 1.0).toFloat()

private const val MAX_ATTACHMENT_BYTES = 20L * 1024 * 1024
internal class AttachmentLimitExceeded : Exception()
private data class AttachmentMetadata(val name: String, val mime: String)

private sealed interface AttachmentSource {
    fun write(context: Context, target: File, checkCancellation: () -> Unit): AttachmentMetadata

    data class Document(val uri: Uri) : AttachmentSource {
        override fun write(context: Context, target: File, checkCancellation: () -> Unit): AttachmentMetadata {
            require(uri.scheme == "content")
            val resolver = context.contentResolver
            val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
            val mime = resolver.getType(uri) ?: "application/octet-stream"
            val safeName = name?.substringAfterLast('/')?.substringAfterLast('\\')?.take(160)
            requireNotNull(resolver.openInputStream(uri)).use { input ->
                target.outputStream().use { output -> copyAttachmentBounded(input, output, checkCancellation = checkCancellation) }
            }
            return AttachmentMetadata(safeName?.takeUnless(String::isBlank) ?: "attachment", mime)
        }
    }

    data class Photo(val bitmap: Bitmap) : AttachmentSource {
        override fun write(context: Context, target: File, checkCancellation: () -> Unit): AttachmentMetadata {
            checkCancellation()
            target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
            checkCancellation()
            if (target.length() > MAX_ATTACHMENT_BYTES) throw AttachmentLimitExceeded()
            return AttachmentMetadata("camera.jpg", "image/jpeg")
        }
    }
}

internal fun copyAttachmentBounded(
    input: InputStream, output: OutputStream, limit: Long = MAX_ATTACHMENT_BYTES,
    checkCancellation: () -> Unit = {},
) {
    require(limit > 0)
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var remaining = limit
    while (true) {
        checkCancellation()
        val count = input.read(buffer)
        checkCancellation()
        if (count < 0) break
        if (count == 0) {
            // Some document providers return no bytes for a non-empty read. Force progress.
            val byte = input.read()
            checkCancellation()
            if (byte < 0) break
            if (remaining == 0L) throw AttachmentLimitExceeded()
            output.write(byte)
            remaining--
        } else {
            if (count.toLong() > remaining) throw AttachmentLimitExceeded()
            output.write(buffer, 0, count)
            remaining -= count
        }
    }
}
