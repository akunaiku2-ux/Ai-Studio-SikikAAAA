package app.aistudio.mobile.platform.media

import android.content.ContentValues
import android.annotation.SuppressLint
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import app.aistudio.mobile.contract.CoreGateway
import app.aistudio.mobile.contract.MediaEvent
import app.aistudio.mobile.contract.MediaRepository
import app.aistudio.mobile.contract.MediaRequest
import app.aistudio.mobile.platform.data.AuthProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume

class MediaRepositoryImpl(
    context: Context,
    private val core: CoreGateway,
    private val authProvider: AuthProvider,
) : MediaRepository {

    private val appContext: Context = context.applicationContext

    override fun generate(req: MediaRequest): Flow<MediaEvent> = flow {
        val accountId = authProvider.activeAccountId()
            ?: throw IllegalStateException("Belum ada akun aktif.")
        val auth = authProvider.authFor(accountId)
        core.generateMedia(auth, req).collect { event -> emit(event) }
    }

    /**
     * Simpan ke MediaStore (tanpa izin penyimpanan luas di API 29+).
     * Di API 26-28 menulis ke folder aplikasi eksternal lalu memindai MediaScanner.
     */
    override suspend fun saveToGallery(mimeType: String, bytes: ByteArray, name: String): String =
        withContext(Dispatchers.IO) {
            val cleanMimeType = normalizeMimeType(mimeType)
            val safeName = sanitizeFileName(name, cleanMimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveViaMediaStore(cleanMimeType, bytes, safeName)
            } else {
                saveViaExternalFiles(cleanMimeType, bytes, safeName)
            }
        }

    // Hanya dipanggil pada API >= 29 (scoped storage): insert MediaStore
    // milik sendiri tak memerlukan WRITE_EXTERNAL_STORAGE; lint tetap
    // menandainya karena basis izin historis API <= 28.
    @SuppressLint("MissingPermission")
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveViaMediaStore(mimeType: String, bytes: ByteArray, safeName: String): String {
        val (collection, relativePath) = when {
            mimeType.startsWith("image/") ->
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI to
                    "${Environment.DIRECTORY_PICTURES}/AIStudioMobile"
            mimeType.startsWith("video/") ->
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI to
                    "${Environment.DIRECTORY_MOVIES}/AIStudioMobile"
            mimeType.startsWith("audio/") ->
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to
                    "${Environment.DIRECTORY_MUSIC}/AIStudioMobile"
            else ->
                MediaStore.Downloads.EXTERNAL_CONTENT_URI to
                    "${Environment.DIRECTORY_DOWNLOADS}/AIStudioMobile"
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri: Uri = appContext.contentResolver.insert(collection, values)
            ?: throw IllegalStateException("MediaStore menolak membuat berkas baru.")
        try {
            val out = appContext.contentResolver.openOutputStream(uri)
                ?: throw IllegalStateException("Tidak dapat membuka berkas tujuan di MediaStore.")
            out.use { stream -> stream.write(bytes) }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            val published = appContext.contentResolver.update(uri, values, null, null)
            if (published != 1) {
                throw IllegalStateException("MediaStore gagal menerbitkan berkas tujuan.")
            }
        } catch (t: Throwable) {
            // Baris IS_PENDING yang gagal (stream null, tulis/tutup gagal,
            // publikasi ditolak, atau coroutine dibatalkan) dihapus agar
            // tidak menjadi entri yatim di galeri (Issue #130).
            runCatching { appContext.contentResolver.delete(uri, null, null) }
            throw t
        }
        return uri.toString()
    }

    private suspend fun saveViaExternalFiles(mimeType: String, bytes: ByteArray, safeName: String): String {
        val baseDir = appContext.getExternalFilesDir(null)
            ?: throw IllegalStateException("Penyimpanan eksternal tidak tersedia.")
        val typeDir = when {
            mimeType.startsWith("image/") -> "Pictures"
            mimeType.startsWith("video/") -> "Movies"
            mimeType.startsWith("audio/") -> "Music"
            else -> "Download"
        }
        val dir = File(baseDir, "AIStudioMobile/$typeDir")
        dir.mkdirs()
        val file = File(dir, safeName)
        writeBytesDeletingOnFailure(file, bytes)
        return scanFile(file).toString()
    }

    private suspend fun scanFile(file: File): Uri = suspendCancellableCoroutine { continuation ->
        MediaScannerConnection.scanFile(
            appContext,
            arrayOf(file.absolutePath),
            arrayOf(contentMimeFor(file.name)),
        ) { _, uri ->
            continuation.resume(uri ?: Uri.fromFile(file))
        }
    }

    private fun contentMimeFor(name: String): String? = when (name.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "mp4" -> "video/mp4"
        "wav" -> "audio/wav"
        "mp3" -> "audio/mpeg"
        else -> null
    }

    private fun sanitizeFileName(name: String, mimeType: String): String {
        val clean = name.replace(Regex("[/\\\\:*?\"<>|\\n\\r]"), "_").trim()
        val base = clean.ifBlank { "aistudio-media" }
        if (base.contains('.')) return base.take(120)
        val extension = when (mimeType) {
            "image/png" -> "png"
            "image/jpeg" -> "jpg"
            "image/webp" -> "webp"
            "video/mp4" -> "mp4"
            "audio/wav" -> "wav"
            "audio/mpeg" -> "mp3"
            else -> mimeType.substringAfterLast('/', "bin")
        }
        return "$base.$extension"
    }
}

/**
 * Tulis berkas biner; bila gagal di tengah (buka/tulis/tutup, termasuk
 * pembatalan pemanggil), berkas parsial dihapus agar tidak tertinggal
 * (Issue #130, jalur API 26–28).
 */
internal fun writeBytesDeletingOnFailure(file: File, bytes: ByteArray) {
    try {
        FileOutputStream(file).use { it.write(bytes) }
    } catch (t: Throwable) {
        runCatching { file.delete() }
        throw t
    }
}

/** Normalisasi MIME dari inti (mis. `audio/L16;codec=pcm;rate=24000`) untuk MediaStore & nama berkas (Issue #16.4). */
internal fun normalizeMimeType(mimeType: String): String =
    mimeType.substringBefore(';').trim().lowercase()
