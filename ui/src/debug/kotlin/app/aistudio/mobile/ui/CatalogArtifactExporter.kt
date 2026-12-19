package app.aistudio.mobile.ui

import android.content.Context
import androidx.core.content.FileProvider
import app.aistudio.mobile.contract.ArtifactFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

/** Separate debug-only authority, so it never overrides Platform's production FileProvider. */
internal class CatalogFileProvider : FileProvider()

/** Delete an unreturned ZIP if creation, authorization, or the caller's cancellation fails. */
internal suspend fun exportCatalogArtifacts(
    context: Context,
    files: List<ArtifactFile>,
    validateBeforeReturn: suspend () -> Unit = {},
): String {
    val directory = File(context.cacheDir, "ui-catalog-artifacts")
    val zipFile = File(directory, "catalog-${UUID.randomUUID()}.zip")
    try {
        withContext(Dispatchers.IO) {
            check(directory.isDirectory || directory.mkdirs())
            val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            directory.listFiles()?.filter { it.isFile && it.lastModified() < cutoff }?.forEach { it.delete() }
            ZipOutputStream(zipFile.outputStream()).use { zip ->
                val used = mutableSetOf<String>()
                files.forEach { file ->
                    coroutineContext.ensureActive()
                    val parts = file.path.split('/')
                    require(parts.all { it.isNotBlank() && it != "." && it != ".." && '\\' !in it })
                    require(used.add(file.path))
                    zip.putNextEntry(ZipEntry(file.path).apply { time = 0 })
                    zip.write(file.content.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
            }
            coroutineContext.ensureActive()
        }
        validateBeforeReturn()
        coroutineContext.ensureActive()
        val uri = withContext(Dispatchers.IO) {
            FileProvider.getUriForFile(context, "${context.packageName}.ui-catalog", zipFile).toString()
        }
        validateBeforeReturn()
        coroutineContext.ensureActive()
        return uri
    } catch (error: Throwable) {
        // Retain the original error even if best-effort cleanup is denied.
        withContext(NonCancellable + Dispatchers.IO) {
            try { zipFile.delete() } catch (_: SecurityException) { }
        }
        throw error
    }
}
