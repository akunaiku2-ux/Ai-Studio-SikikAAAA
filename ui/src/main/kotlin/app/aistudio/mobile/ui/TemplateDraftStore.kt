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

/** Identity and in-process revocation for one editor's asynchronous writes. */
internal class TemplateDraftWriter {
    internal val id: String = java.util.UUID.randomUUID().toString()
    internal var revoked: Boolean = false // accessed only under TemplateDraftStore's shared lock
}

internal data class TemplateDraftRead(val data: TemplateDraftData?, val conflict: Boolean = false)

internal enum class DraftWriteResult { SAVED, SUPERSEDED, TOO_LARGE, CONFLICT, REVOKED, FAILED }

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
 */
internal class TemplateDraftStore(
    private val context: Context,
    private val writeFile: (File, ByteArray) -> Unit = { file, bytes -> writeDraftAtomically(file, bytes) },
    private val beforeLoad: () -> Unit = {},
    private val removeAccountDirectory: (File) -> Boolean = { it.deleteRecursively() },
) {
    private val root: File get() = File(context.filesDir, ROOT_DIR)

    fun load(accountId: String, templateId: String, baselineRevision: Long): TemplateDraftData? =
        loadForEditor(accountId, templateId, baselineRevision).getOrNull()?.data

    /** Surface read failures to the editor, so it does not silently start empty. */
    fun loadForEditor(accountId: String, templateId: String, baselineRevision: Long): Result<TemplateDraftRead> =
        runCatching {
            beforeLoad()
            synchronized(lock) {
                val current = draftFile(accountId, templateId)
                recoverAtomicBackup(current)
                guardOrphanAtomicWrite(current)
                val file = if (current.isFile) current else migrateLegacyDraft(accountId, templateId, current)
                    ?: return@runCatching TemplateDraftRead(null)
                if (file.length() > MAX_DRAFT_BYTES) throw java.io.IOException("Draft exceeds size limit")
                val json = JSONObject(file.readText())
                val matches = json.optInt("v") == 1 &&
                    json.optString("account") == accountId &&
                    json.optString("template") == templateId &&
                    json.has("revision") && json.optLong("revision") == baselineRevision
                // A mismatched or stale file is not shown, but is retained: silently
                // deleting a user's unsaved text is not an acceptable conflict policy.
                if (!matches) return@runCatching TemplateDraftRead(null, conflict = true)
                TemplateDraftRead(TemplateDraftData(
                    title = json.optString("title"),
                    category = json.optString("category"),
                    system = json.optString("system"),
                    prompt = json.optString("prompt"),
                ))
            }
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }

    fun save(
        accountId: String,
        templateId: String,
        baselineRevision: Long,
        draft: TemplateDraftData,
        writeStamp: Long = -1L,
        lease: Long? = acquireWriteLease(accountId),
        writer: TemplateDraftWriter? = null,
    ): DraftWriteResult = synchronized(lock) {
        try {
            val validLease = synchronized(gateLock) {
                val gate = accountGate(accountId)
                lease != null && gate.signOuts == 0 && lease == gate.generation
            }
            if (!validLease || writer?.revoked == true) return@synchronized DraftWriteResult.REVOKED
            val file = draftFile(accountId, templateId)
            val stamp = if (writeStamp < 0) nextStampLocked() else writeStamp
            // Stamp eksplisit dari panggilan lama ikut menaikkan sequencer
            // agar stamp terbitan berikutnya selalu lebih besar darinya,
            // termasuk bila jam monotonik stagnan pada nilai yang sama.
            synchronized(stampLock) { if (stamp > lastIssuedStamp) lastIssuedStamp = stamp }
            val path = file.absolutePath
            if (stamp <= (writeStamps[path] ?: Long.MIN_VALUE)) return@synchronized DraftWriteResult.SUPERSEDED
            // A failed newer attempt still prevents an older delayed write from winning.
            writeStamps[path] = stamp
            // A legacy AtomicFile backup is authoritative even if the base
            // file is absent. Restore it before the revision guard.
            recoverAtomicBackup(file)
            guardOrphanAtomicWrite(file)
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
            if (writer != null) json.put("writer", writer.id)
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
                writeStamps[file.absolutePath] = nextStampLocked()
                if (baselineRevision != null) {
                    recoverAtomicBackup(file)
                    guardOrphanAtomicWrite(file)
                }
                if (baselineRevision == null || !file.isFile || draftMatches(file, accountId, templateId, baselineRevision)) {
                    AtomicFile(file).delete()
                }
                deleteMatchingLegacyDraft(accountId, templateId, baselineRevision)
            }
        }
    }

    /** Revoke this editor's pending writes and remove only its own persisted snapshot.
     * Other editors (including those with the same revision) and legacy files are retained.
     * The shared lock makes the ownership check and deletion atomic within this process.
     */
    fun finishSavedEditor(accountId: String, templateId: String, baselineRevision: Long, writer: TemplateDraftWriter) {
        synchronized(lock) {
            writer.revoked = true
            runCatching {
                val file = draftFile(accountId, templateId)
                recoverAtomicBackup(file)
                guardOrphanAtomicWrite(file)
                if (file.isFile && draftMatches(file, accountId, templateId, baselineRevision) &&
                    JSONObject(file.readText()).optString("writer") == writer.id) {
                    AtomicFile(file).delete()
                }
            }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
        }
    }

    /**
     * Terbitkan stamp penulisan yang monoton ketat dalam proses ini.
     * nanoTime mentah dapat stagnan (mis. jam virtual lingkungan tes)
     * sehingga stamp retry/flush yang sah akan sama dengan stamp tercatat
     * dan ditolak sebagai SUPERSEDED selamanya. Sequencer ini menjamin
     * setiap stamp yang diterbitkan lebih besar dari semua stamp sebelumnya,
     * sementara stamp explicit lama dari panggilan lama tetap ditolak.
     * The sequencer has its own short lock: issuing a stamp from the UI must
     * not wait for a potentially slow filesystem operation holding [lock].
     */
    internal fun newWriteStamp(): Long = nextStampLocked()

    private fun nextStampLocked(): Long = synchronized(stampLock) {
        val now = System.nanoTime()
        val next = maxOf(now, if (lastIssuedStamp == Long.MAX_VALUE) Long.MAX_VALUE else lastIssuedStamp + 1)
        lastIssuedStamp = next
        next
    }

    /** Capture once when an editor opens; old editors cannot write after sign-out. */
    fun acquireWriteLease(accountId: String): Long? = synchronized(gateLock) {
        accountGate(accountId).let { if (it.signOuts == 0) it.generation else null }
    }

    /** Refresh only a lease from the same pre-existing session after failed sign-out.
     * Never promote an editor that predates a successful sign-out to a new session.
     */
    fun refreshWriteLease(accountId: String, previous: Long?): Long? = synchronized(gateLock) {
        val gate = accountGate(accountId)
        if (previous != null && previous >= gate.lastSuccessfulGeneration &&
            previous <= gate.generation && gate.signOuts == 0) gate.generation else null
    }

    /** Block new writes and invalidate every previously issued editor lease. */
    fun beginSignOut(accountId: String) = synchronized(lock) {
        synchronized(gateLock) { accountGate(accountId).apply { generation++; signOuts++ } }
        Unit
    }

    /** Release the gate even on failure; erase only after confirmed sign-out. */
    fun finishSignOut(accountId: String, signedOut: Boolean): Boolean = synchronized(lock) {
        synchronized(gateLock) {
            val gate = accountGate(accountId)
            check(gate.signOuts > 0)
            if (signedOut) gate.lastSuccessfulGeneration = gate.generation
        }
        try {
            if (!signedOut) true else {
                val dir = accountDir(accountId)
                val removed = !dir.exists() || removeAccountDirectory(dir)
                if (removed) writeStamps.keys.retainAll { !it.startsWith(dir.absolutePath + File.separator) }
                removed
            }
        } finally {
            synchronized(gateLock) { accountGate(accountId).signOuts-- }
        }
    }

    private fun accountGate(accountId: String): AccountGate =
        accountGates.getOrPut(accountDir(accountId).absolutePath) { AccountGate() }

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

    /** An interrupted first write is not a verified draft and must not be overwritten. */
    private fun guardOrphanAtomicWrite(file: File) {
        if (!file.isFile && File(file.path + ".new").exists()) {
            throw java.io.IOException("Unfinished draft write requires recovery")
        }
    }

    /** Restore a legacy AtomicFile backup before inspecting the base file. */
    private fun recoverAtomicBackup(file: File) {
        val backup = File(file.path + ".bak")
        if (!backup.exists()) return
        if (!backup.isFile) throw java.io.IOException("Draft backup is not a file")
        AtomicFile(file).openRead().use { }
        // AtomicFile can log a failed rename without propagating it. Never
        // treat an unrecovered backup as absence or overwrite it silently.
        if (backup.exists()) throw java.io.IOException("Draft backup could not be restored")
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
        data class AccountGate(
            var generation: Long = 0,
            var signOuts: Int = 0,
            var lastSuccessfulGeneration: Long = 0,
        )
        val lock = Any()
        // Lease acquisition must never wait for filesystem IO on the UI thread.
        // When both locks are needed, acquire lock before gateLock.
        val gateLock = Any()
        // When both locks are needed, acquire lock before stampLock.
        val stampLock = Any()
        val accountGates = mutableMapOf<String, AccountGate>()
        val writeStamps = mutableMapOf<String, Long>()
        var lastIssuedStamp = Long.MIN_VALUE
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
