package app.aistudio.mobile.ui

import android.content.Context
import androidx.core.content.FileProvider
import app.aistudio.mobile.contract.ArtifactFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Separate debug-only authority, so it never overrides Platform's production FileProvider. */
internal class CatalogFileProvider : FileProvider()

internal suspend fun exportCatalogArtifacts(context: Context, files: List<ArtifactFile>): String = withContext(Dispatchers.IO) {
    val directory = File(context.cacheDir, "ui-catalog-artifacts")
    check(directory.isDirectory || directory.mkdirs())
    val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
    directory.listFiles()?.filter { it.isFile && it.lastModified() < cutoff }?.forEach { it.delete() }
    val zipFile = File(directory, "catalog-${UUID.randomUUID()}.zip")
    try {
        ZipOutputStream(zipFile.outputStream()).use { zip ->
            val used = mutableSetOf<String>()
            files.forEach { file ->
                val parts = file.path.split('/')
                require(parts.all { it.isNotBlank() && it != "." && it != ".." && '\\' !in it })
                require(used.add(file.path))
                zip.putNextEntry(ZipEntry(file.path).apply { time = 0 })
                zip.write(file.content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        FileProvider.getUriForFile(context, "${context.packageName}.ui-catalog", zipFile).toString()
    } catch (e: Exception) {
        zipFile.delete()
        throw e
    }
}
