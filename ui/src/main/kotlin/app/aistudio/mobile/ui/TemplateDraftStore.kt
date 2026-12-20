package app.aistudio.mobile.ui

import android.content.Context
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject

/** Draf editor templat yang persisten (field judul/kategori/system/prompt). */
internal data class TemplateDraftData(
    val title: String,
    val category: String,
    val system: String,
    val prompt: String,
)

/**
 * Penyimpanan durable draf editor templat (Issue #252): satu file JSON
 * per (akun, templat) di `filesDir/template-drafts/<hash-akun>/`.
 *
 * Draf sengaja TIDAK disimpan di saved-instance-state Bundle: payload
 * ketikan sebesar apa pun tidak pernah mendekati batas transaksi Binder,
 * dan draf bertahan saat proses dimatikan sistem. Nama direktori akun
 * adalah hash SHA-256 dari id akun (aman karakter & tidak mengekspos id).
 * Setiap file mengikat (akun, templat, baselineRevision) dan hanya
 * dimuat bila ketiganya cocok dengan editor yang dibuka; ketidakcocokan
 * tidak ditampilkan sebagai draf editor saat ini.
 * File ditulis atomik (tmp + rename) dan semua operasi terserialisasi.
 * Kegagalan I/O diperlakukan fail-soft: tampilkan templat asal, jangan
 * pernah menampilkan isi file rusak sebagai draf.
 */
internal class TemplateDraftStore(private val context: Context) {
    private val lock = Any()
    // Stamp nanoTime dari tulis terakhir per berkas: tulis debounce yang
    // terlambat mendarat tidak boleh menimpa flush dispose yang lebih baru.
    private val writeStamps = mutableMapOf<String, Long>()
    private val root: File get() = File(context.filesDir, ROOT_DIR)

    fun load(accountId: String, templateId: String, baselineRevision: Long): TemplateDraftData? =
        synchronized(lock) {
            runCatching {
                val current = draftFile(accountId, templateId)
                val file = if (current.isFile) current else migrateLegacyDraft(accountId, templateId, current)
                    ?: return@runCatching null
                if (file.length() > MAX_DRAFT_BYTES) return@runCatching null
                val json = JSONObject(file.readText())
                val matches = json.optInt("v") == 1 &&
                    json.optString("account") == accountId &&
                    json.optString("template") == templateId &&
                    json.has("revision") && json.optLong("revision") == baselineRevision
                // A mismatched or stale file is not shown, but is retained: silently
                // deleting a user's unsaved text is not an acceptable conflict policy.
                if (!matches) return@runCatching null
                TemplateDraftData(
                    title = json.optString("title"),
                    category = json.optString("category"),
                    system = json.optString("system"),
                    prompt = json.optString("prompt"),
                )
            }.getOrNull()
        }

    fun save(
        accountId: String,
        templateId: String,
        baselineRevision: Long,
        draft: TemplateDraftData,
        writeStamp: Long = -1L,
    ) {
        synchronized(lock) {
            runCatching {
                val file = draftFile(accountId, templateId)
                val stamp = if (writeStamp < 0) System.nanoTime() else writeStamp
                val path = file.absolutePath
                if (stamp <= (writeStamps[path] ?: Long.MIN_VALUE)) return@runCatching
                writeStamps[path] = stamp
                val dir = accountDir(accountId)
                dir.mkdirs()
                val json = JSONObject()
                    .put("v", 1)
                    .put("account", accountId)
                    .put("template", templateId)
                    .put("revision", baselineRevision)
                    .put("title", draft.title)
                    .put("category", draft.category)
                    .put("system", draft.system)
                    .put("prompt", draft.prompt)
                val tmp = File(dir, "${file.name}.tmp")
                tmp.writeText(json.toString())
                if (!tmp.renameTo(file)) {
                    file.delete()
                    tmp.renameTo(file)
                }
            }
        }
    }

    fun delete(accountId: String, templateId: String) {
        synchronized(lock) {
            runCatching {
                val file = draftFile(accountId, templateId)
                // A delayed debounce captured before this delete must not recreate it.
                writeStamps[file.absolutePath] = System.nanoTime()
                file.delete()
                deleteMatchingLegacyDraft(accountId, templateId)
            }
        }
    }

    fun deleteAccount(accountId: String) {
        synchronized(lock) {
            runCatching {
                val dir = accountDir(accountId)
                writeStamps.keys.retainAll { !it.startsWith(dir.absolutePath) }
                dir.deleteRecursively()
            }
        }
    }

    /** Hapus direktori akun yang tidak ada di [keep] (cleanup sign-out yang tertunda). */
    fun cleanupOrphanAccounts(keep: Set<String>) {
        synchronized(lock) {
            runCatching {
                val keepNames = keep.map { accountDirName(it) }.toSet()
                root.listFiles()?.forEach { dir ->
                    if (dir.isDirectory && dir.name !in keepNames) dir.deleteRecursively()
                }
            }
        }
    }

    private fun accountDir(accountId: String): File = File(root, accountDirName(accountId))

    private fun accountDirName(accountId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(accountId.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun draftFile(accountId: String, templateId: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(templateId.toByteArray(Charsets.UTF_8))
        val name = digest.joinToString("") { "%02x".format(it) }
        return File(accountDir(accountId), "v2-$name.draft")
    }

    private fun legacyDraftFile(accountId: String, templateId: String): File? {
        // Old "new" was shared by the new editor and a literal template id.
        // Its owner cannot be determined from its contents: leave it untouched.
        if (templateId.isEmpty() || templateId == "new") return null
        val safe = templateId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(128).ifEmpty { "draft" }
        return File(accountDir(accountId), "$safe.draft")
    }

    private fun matchingLegacyDraft(accountId: String, templateId: String): File? {
        val legacy = legacyDraftFile(accountId, templateId) ?: return null
        if (!legacy.isFile || legacy.length() > MAX_DRAFT_BYTES) return null
        val json = JSONObject(legacy.readText())
        return legacy.takeIf { json.optInt("v") == 1 && json.optString("account") == accountId &&
            json.optString("template") == templateId }
    }

    private fun migrateLegacyDraft(accountId: String, templateId: String, target: File): File? {
        val legacy = matchingLegacyDraft(accountId, templateId) ?: return null
        return if (legacy.renameTo(target)) target else legacy
    }

    private fun deleteMatchingLegacyDraft(accountId: String, templateId: String) {
        matchingLegacyDraft(accountId, templateId)?.delete()
    }

    private companion object {
        const val ROOT_DIR = "template-drafts"
        const val MAX_DRAFT_BYTES = 16L * 1024 * 1024
    }
}
