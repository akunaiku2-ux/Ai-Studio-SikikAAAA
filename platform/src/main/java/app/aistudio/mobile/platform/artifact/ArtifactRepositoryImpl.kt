package app.aistudio.mobile.platform.artifact

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import app.aistudio.mobile.contract.ArtifactFile
import app.aistudio.mobile.contract.ArtifactRepository
import app.aistudio.mobile.platform.data.db.AiStudioDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArtifactRepositoryImpl(
    context: Context,
    private val db: AiStudioDatabase,
) : ArtifactRepository {

    private val appContext: Context = context.applicationContext

    override fun artifactsOf(sessionId: String): Flow<List<ArtifactFile>> =
        db.artifactDao().observeForSession(sessionId).map { list ->
            list.map { ArtifactFile(path = it.path, language = it.language, content = it.content) }
        }

    /** Ekspor artefak sesi menjadi ZIP di cache dan kembalikan URI FileProvider-nya. */
    override suspend fun export(sessionId: String): String = withContext(Dispatchers.IO) {
        val artifacts = db.artifactDao().listForSession(sessionId)
        val dir = File(appContext.cacheDir, "artifacts").apply { mkdirs() }
        val zipFile = File(dir, "artefak-$sessionId.zip")
        ZipOutputStream(FileOutputStream(zipFile)).use { zip ->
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
        FileProvider.getUriForFile(appContext, authority(), zipFile).toString()
    }

    /** Buka HTML lewat browser eksternal; hanya dipanggil saat pengguna meminta. */
    override fun openInExternalBrowser(html: String) {
        try {
            val dir = File(appContext.cacheDir, "web").apply { mkdirs() }
            val file = File(dir, "pratinjau.html")
            file.writeText(html, Charsets.UTF_8)
            val uri = FileProvider.getUriForFile(appContext, authority(), file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "text/html")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            appContext.startActivity(intent)
        } catch (e: Exception) {
            // Tidak ada browser yang menangani: diam adalah perilaku yang dapat diterima UI.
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
