package app.aistudio.mobile.ui

import android.content.Context
import android.util.AtomicFile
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

internal enum class DraftWriteResult { SAVED, SUPERSEDED, TOO_LARGE, CONFLICT, FAILED, REVOKED }

/**
 * Penyimpanan durable draf editor templat (Issue #252): satu file JSON
 * per (akun, templat) di `filesDir/template-drafts/<hash-akun>/`.
 *
 * Draf sengaja TIDAK disimpan di saved-instance-state Bundle: payload
 * ketikan sebesar apa pun tidak pernah mendekati batas transaksi Binder,
 * penyimpanan dilakukan best-effort dan tidak menjamin penyelamatan tiap ketikan
 * sebelum proses dimatikan sistem. Nama direktori akun
 * adalah hash SHA-256 dari id akun (aman karakter & tidak mengekspos id).
 * Setiap file mengikat (akun, templat, baselineRevision) dan hanya
 * dimuat bila ketiganya cocok dengan editor yang dibuka; ketidakcocokan
 * tidak ditampilkan sebagai draf editor saat ini.
 * AtomicFile mempertahankan salinan sebelumnya saat penulisan gagal;
 * operasi diserialisasi antar-instance dalam proses ini, bukan antarproses.
 * Kegagalan penulisan dan ukuran melebihi batas dilaporkan ke editor.
 *
 * Pencabutan akun (#352): [deleteAccount] menaikkan epoch pencabutan
 * per-akun (proses-global, di bawah lock yang sama dengan penulisan) dan
 * menghapus file akun tersebut. Editor mengikat epoch lewat
 * [accountEpoch] saat dibuka dan meneruskannya sebagai `expectedEpoch`
 * ke [save]; epoch yang sudah usang ditolak sebagai REVOKED tanpa
 * menyentuh disk, termasuk flush dispose setelah sign-out. User yang
 * sign-in ulang dengan akun sama memakai editor baru ber-epoch baru,
 * sedangkan editor lama tetap tertolak. Switch akun biasa tidak
 * mencabut epoch. Registrasi epoch hanya hidup dalam proses; file yang
 * sudah terhapus tetap tidak ada setelah restart, dan
 * [cleanupOrphanAccounts] tetap menjadi fallback bila penghapusan gagal.
 */
internal class TemplateDraftStore(
    private val context: Context,
    private val writeFile: (File, ByteArray) -> Unit = { file, bytes -> writeDraftAtomically(file, bytes) },
) {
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
        expectedEpoch: Long? = null,
    ): DraftWriteResult = synchronized(lock) {
        try {
            // Pemeriksaan di dalam lock yang sama dengan deleteAccount:
            // penulisan yang sedang berjalan selesai lebih dulu lalu
            // dihapus oleh pencabutan, dan penulis basi sesudahnya
            // ditolak di sini tanpa celah di antaranya (#352).
            if (expectedEpoch != null && expectedEpoch != (accountEpochs[accountId] ?: 0L)) {
                return@synchronized DraftWriteResult.REVOKED
            }
            val file = draftFile(accountId, templateId)
            val stamp = if (writeStamp < 0) System.nanoTime() else writeStamp
            val path = file.absolutePath
            if (stamp <= (writeStamps[path] ?: Long.MIN_VALUE)) return@synchronized DraftWriteResult.SUPERSEDED
            // A failed newer attempt still prevents an older delayed write from winning.
            writeStamps[path] = stamp
            if (file.isFile && !draftMatches(file, accountId, templateId, baselineRevision)) {
                return@synchronized DraftWriteResult.CONFLICT
            }
            val json = JSONObject()
                .put("v", 1)
                .put("account", accountId)
                .put("template", templateId)
                .put("revision", baselineRevision)
                .put("title", draft.title)
                .put("category", draft.category)
                .put("system", draft.system)
                .put("prompt", draft.prompt)
            val bytes = json.toString().toByteArray(Charsets.UTF_8)
            if (bytes.size.toLong() > MAX_DRAFT_BYTES) return@synchronized DraftWriteResult.TOO_LARGE
            val dir = accountDir(accountId)
            check(dir.isDirectory || dir.mkdirs())
            writeFile(file, bytes)
            DraftWriteResult.SAVED
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            DraftWriteResult.FAILED
        }
    }

    fun delete(accountId: String, templateId: String, baselineRevision: Long? = null) {
        synchronized(lock) {
            runCatching {
                val file = draftFile(accountId, templateId)
                // A delayed debounce captured before this delete must not recreate it.
                writeStamps[file.absolutePath] = System.nanoTime()
                if (baselineRevision == null || !file.isFile || draftMatches(file, accountId, templateId, baselineRevision)) {
                    file.delete()
                }
                deleteMatchingLegacyDraft(accountId, templateId, baselineRevision)
            }
        }
    }

    /**
     * Cabut semua draf akun ini (#352): naikkan epoch akun sehingga editor
     * lama ditolak sebagai REVOKED, lalu hapus file fisiknya. Dipanggil
     * segera saat sign-out. Akun lain tidak berubah; editor baru untuk
     * akun yang sama (sign-in ulang) memakai epoch baru.
     */
    fun deleteAccount(accountId: String) {
        synchronized(lock) {
            accountEpochs[accountId] = (accountEpochs[accountId] ?: 0L) + 1
            runCatching {
                val dir = accountDir(accountId)
                writeStamps.keys.retainAll { !it.startsWith(dir.absolutePath) }
                dir.deleteRecursively()
            }
        }
    }

    /** Epoch pencabutan akun saat ini; editor mengikatnya saat dibuka. */
    fun accountEpoch(accountId: String): Long = synchronized(lock) {
        accountEpochs[accountId] ?: 0L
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

    private fun deleteMatchingLegacyDraft(accountId: String, templateId: String, baselineRevision: Long?) {
        val legacy = matchingLegacyDraft(accountId, templateId) ?: return
        if (baselineRevision == null || draftMatches(legacy, accountId, templateId, baselineRevision)) legacy.delete()
    }

    private fun draftMatches(file: File, accountId: String, templateId: String, baselineRevision: Long): Boolean {
        check(file.length() <= MAX_DRAFT_BYTES)
        val json = JSONObject(file.readText())
        return json.optInt("v") == 1 && json.optString("account") == accountId &&
            json.optString("template") == templateId && json.has("revision") &&
            json.optLong("revision") == baselineRevision
    }

    private companion object {
        // Screens may create different store instances for the same files. Share
        // the lock and ordering markers within this process so an old editor
        // cannot overwrite or resurrect a newer editor's work after disposal.
        val lock = Any()
        val writeStamps = mutableMapOf<String, Long>()
        val accountEpochs = mutableMapOf<String, Long>()
        const val ROOT_DIR = "template-drafts"
        const val MAX_DRAFT_BYTES = 16L * 1024 * 1024
    }
}

/** Restore the previous file if any part of the replacement fails. */
internal fun writeDraftAtomically(
    file: File,
    bytes: ByteArray,
    write: (java.io.FileOutputStream, ByteArray) -> Unit = { stream, content -> stream.write(content) },
) {
    val atomic = AtomicFile(file)
    val stream = atomic.startWrite()
    try {
        write(stream, bytes)
        atomic.finishWrite(stream)
    } catch (error: Exception) {
        atomic.failWrite(stream)
        throw error
    }
}
