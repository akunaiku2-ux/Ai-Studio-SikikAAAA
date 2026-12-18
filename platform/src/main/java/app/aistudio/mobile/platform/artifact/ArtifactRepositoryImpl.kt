package app.aistudio.mobile.platform.artifact

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import app.aistudio.mobile.contract.ArtifactFile
import app.aistudio.mobile.contract.ArtifactRepository
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.platform.data.AuthProvider
import app.aistudio.mobile.platform.data.db.AiStudioDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArtifactRepositoryImpl(
    context: Context,
    private val db: AiStudioDatabase,
    private val authProvider: AuthProvider,
) : ArtifactRepository {

    private val appContext: Context = context.applicationContext

    // Ter-scope akun aktif (Issue #165/D34): mengalir mengikuti akun aktif —
    // berganti akun mengganti sumber artefak, tanpa akun aktif kosong.
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun artifactsOf(sessionId: String): Flow<List<ArtifactFile>> =
        db.accountDao().observeActive().flatMapLatest { account ->
            if (account == null) {
                flowOf(emptyList())
            } else {
                db.artifactDao().observeForSessionAndAccount(sessionId, account.id).map { list ->
                    list.map { ArtifactFile(path = it.path, language = it.language, content = it.content) }
                }
            }
        }

    /**
     * Ekspor artefak sesi menjadi ZIP di cache dan kembalikan URI FileProvider-nya.
     * Guard kepemilikan mengikuti pola D27/D30: tanpa akun aktif ditolak, sesi
     * milik akun lain (atau tak dikenal) ditolak sebagai "tidak ditemukan".
     * ZIP ditulis ke berkas sementara lalu diganti-atomik ke nama final —
     * kegagalan tulis tidak meninggalkan ZIP parsial di jalur final, dan
     * pergantian akun selama penulisan membatalkan penyerahan berkas.
     */
    override suspend fun export(sessionId: String): String = withContext(Dispatchers.IO) {
        val accountId = authProvider.activeAccountId()
            ?: throw IllegalStateException("Belum ada akun aktif.")
        val session = db.sessionDao().getById(sessionId)
        if (session == null || session.accountId != accountId) {
            throw IllegalStateException("Sesi tidak ditemukan.")
        }
        val artifacts = db.artifactDao().listForSessionAndAccount(sessionId, accountId)
        val dir = File(appContext.cacheDir, "artifacts").apply { mkdirs() }
        val safeSessionId = sessionId.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val zipFile = File(dir, "artefak-$safeSessionId.zip")
        val tmpFile = File(dir, "artefak-$safeSessionId.zip.tmp")
        try {
            ZipOutputStream(FileOutputStream(tmpFile)).use { zip ->
                val usedNames = mutableSetOf<String>()
                for (artifact in artifacts) {
                    var entryName = sanitizeEntryPath(artifact.path)
                    var counter = 1
                    while (!usedNames.add(entryName)) {
                        counter++
                        entryName = sanitizeEntryPath(artifact.path) + "-$counter"
                    }
                    zip.putNextEntry(ZipEntry(entryName))
                    zip.write(artifact.content.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
            }
            if (!tmpFile.renameTo(zipFile)) {
                tmpFile.copyTo(zipFile, overwrite = true)
                tmpFile.delete()
            }
        } catch (e: Exception) {
            tmpFile.delete()
            throw e
        }
        if (authProvider.activeAccountId() != accountId) {
            zipFile.delete()
            throw IllegalStateException("Ekspor dibatalkan karena akun aktif berubah.")
        }
        FileProvider.getUriForFile(appContext, authority(), zipFile).toString()
    }

    /**
     * Buka HTML lewat browser eksternal; hanya dipanggil saat pengguna meminta.
     * Kegagalan dipropagasi sebagai [CoreError] aman (Issue #93) agar UI dapat
     * memberi umpan balik — pesan generik, tanpa path berkas atau konten HTML.
     */
    @Suppress("DEPRECATION")
    override fun openInExternalBrowser(html: String) {
        val uri = try {
            val dir = File(appContext.cacheDir, "web").apply { mkdirs() }
            val file = File(dir, "pratinjau.html")
            file.writeText(html, Charsets.UTF_8)
            FileProvider.getUriForFile(appContext, authority(), file)
        } catch (e: Exception) {
            throw CoreError.Internal("Pratinjau artefak tidak dapat disiapkan.")
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "text/html")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (appContext.packageManager.resolveActivity(intent, 0) == null) {
            throw CoreError.Internal("Tidak ada aplikasi yang dapat membuka pranala ini.")
        }
        try {
            appContext.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            throw CoreError.Internal("Tidak ada aplikasi yang dapat membuka pranala ini.")
        } catch (e: SecurityException) {
            throw CoreError.Internal("Pranala tidak dapat dibuka di aplikasi lain.")
        }
    }

    private fun authority(): String = "${appContext.packageName}.fileprovider"

    private fun sanitizeEntryPath(path: String): String {
        val clean = path.replace('\\', '/').trimStart('/')
            .split('/')
            .filter { it.isNotBlank() && it != ".." && it != "." }
            .joinToString("/")
        return clean.ifBlank { "berkas.txt" }
    }
}
