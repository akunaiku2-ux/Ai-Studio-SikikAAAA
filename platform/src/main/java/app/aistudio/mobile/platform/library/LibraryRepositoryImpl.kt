package app.aistudio.mobile.platform.library

import app.aistudio.mobile.contract.ChatSession
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.CoreGateway
import app.aistudio.mobile.contract.DriveScopeMode
import app.aistudio.mobile.contract.LibraryRepository
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.StudioChunk
import app.aistudio.mobile.contract.StudioPrompt
import app.aistudio.mobile.platform.chat.ErrorMapping
import app.aistudio.mobile.platform.data.AuthProvider
import app.aistudio.mobile.platform.data.db.AiStudioDatabase
import app.aistudio.mobile.platform.data.db.ChatMessageEntity
import app.aistudio.mobile.platform.data.db.ChatSessionEntity
import app.aistudio.mobile.platform.data.db.SyncOpEntity
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

/**
 * Sinkronisasi dua arah folder Drive "Google AI Studio" (C.5.6) lewat CoreGateway.
 *
 * Urutan: (1) proses antrean delete, (2) tarik daftar remote dan gabungkan —
 * remote lebih baru menang, tetapi bila lokal juga berubah (syncPending) salinan
 * konflik disimpan sebagai sesi lokal baru sebelum ditimpa, (3) dorong sesi lokal
 * yang berubah/baru. `extraJson` selalu dipertahankan agar field tak dikenal
 * JSON AI Studio tidak hilang saat tulis balik.
 * Alur 401: token disegarkan sekali lewat [driveTokenRefresher] lalu seluruh
 * sinkron diulang satu kali (C.5.4).
 */
class LibraryRepositoryImpl(
    private val db: AiStudioDatabase,
    private val core: CoreGateway,
    private val authProvider: AuthProvider,
    private val driveTokenRefresher: suspend (accountId: String) -> String?,
) : LibraryRepository {

    private val mutex = Mutex()
    private val mutableSyncState = MutableStateFlow("idle")
    override val syncState: Flow<String> = mutableSyncState.asStateFlow()

    override suspend fun sync() {
        mutex.withLock { syncInternal(allowRefreshRetry = true) }
    }

    private suspend fun syncInternal(allowRefreshRetry: Boolean) {
        mutableSyncState.value = "syncing"
        try {
            doSync()
            mutableSyncState.value = "idle"
        } catch (e: CancellationException) {
            mutableSyncState.value = "idle"
            throw e
        } catch (e: CoreError.Unauthorized) {
            val accountId = authProvider.activeAccountId()
            val refreshed = if (allowRefreshRetry && accountId != null) {
                driveTokenRefresher(accountId)
            } else {
                null
            }
            if (!refreshed.isNullOrBlank()) {
                syncInternal(allowRefreshRetry = false)
            } else {
                mutableSyncState.value = "error:" + ErrorMapping.indonesian(e)
            }
        } catch (e: Exception) {
            mutableSyncState.value = "error:" + ErrorMapping.indonesian(e)
        }
    }

    private suspend fun doSync() {
        val accountId = authProvider.activeAccountId()
            ?: throw IllegalStateException("Belum ada akun aktif.")
        // Mode drive.file (C.5.1): scope ini hanya menjangkau berkas yang
        // dibuat aplikasi sendiri — folder "Google AI Studio" milik web
        // tidak terlihat, jadi sinkron folder mustahil. Degradasi yang
        // benar: berhenti tanpa panggilan Drive dengan pesan yang
        // mengarahkan ke impor/ekspor JSON manual; antrean sync
        // dipertahankan apa adanya (diproses bila pengguna menautkan
        // ulang Drive dengan scope penuh).
        val storedScopeMode = db.accountDao().getById(accountId)?.driveScopeMode
        val scopeMode = runCatching {
            DriveScopeMode.valueOf(storedScopeMode ?: DriveScopeMode.FULL_DRIVE.name)
        }.getOrDefault(DriveScopeMode.FULL_DRIVE)
        if (scopeMode == DriveScopeMode.DRIVE_FILE_ONLY) {
            throw IllegalStateException(
                "Mode drive.file aktif: sinkron folder Google AI Studio tidak tersedia untuk scope ini. " +
                    "Gunakan ekspor/impor JSON manual di menu pustaka.",
            )
        }
        val auth = authProvider.authFor(accountId)
        if (auth.driveAccessToken.isNullOrBlank()) {
            throw CoreError.Unauthorized("Token Drive kosong")
        }
        val folderId = core.driveFindStudioFolder(auth)
            ?: throw IllegalStateException(
                "Folder Google AI Studio tidak ditemukan. Buka aistudio.google.com/prompts sekali agar folder dibuat Drive, lalu sinkron lagi.",
            )

        // (1) Antrean delete lebih dulu agar berkas terhapus tidak terimpor ulang.
        val pendingOps = db.syncDao().pendingForAccount(accountId)
        for (op in pendingOps) {
            if (op.kind == "delete") {
                op.driveFileId?.let { core.driveDelete(auth, it) }
                db.syncDao().deleteById(op.opId)
            }
        }

        // (2) Tarik semua halaman remote.
        val remoteFiles = mutableListOf<app.aistudio.mobile.contract.DriveFileMeta>()
        var pageToken: String? = null
        val seenTokens = mutableSetOf<String>()
        var pages = 0
        do {
            val (page, next) = core.driveList(auth, folderId, pageToken)
            remoteFiles.addAll(page)
            pages++
            if (next != null && (!seenTokens.add(next) || pages >= 50)) {
                throw CoreError.Parse("Daftar Drive tidak lengkap: token berulang atau batas 50 halaman tercapai.")
            }
            pageToken = next
        } while (pageToken != null)

        for (file in remoteFiles) {
            val local = db.sessionDao().getByDriveFileId(accountId, file.id)
            if (local == null) {
                val prompt = core.driveReadPrompt(auth, file.id)
                importPromptAsNewSession(
                    accountId, prompt, file.id, file.modifiedTimeIso,
                    fileModifiedMillis(file.modifiedTimeIso), fallbackTitle = file.name,
                )
            } else if (file.modifiedTimeIso != local.driveModifiedTimeIso) {
                if (local.syncPending) {
                    saveConflictCopy(local)
                }
                val prompt = core.driveReadPrompt(auth, file.id)
                overwriteSessionFromPrompt(local, prompt, file.modifiedTimeIso)
            }
            // modifiedTime sama: tidak ada yang berubah di remote.
        }

        // (3) Dorong sesi lokal yang baru atau berubah.
        val locals = db.sessionDao().listForAccount(accountId)
        for (session in locals) {
            if (session.driveFileId == null || session.syncPending) {
                val meta = core.driveWritePrompt(
                    auth,
                    session.driveFileId,
                    folderId,
                    fileNameFor(session.title),
                    promptFromSession(session),
                )
                // Atomik (D39): metadata hasil tulis remote + pembersihan
                // antrean upsert dalam satu transaksi per sesi.
                db.withTransaction {
                    db.sessionDao().upsert(
                        session.copy(
                            driveFileId = meta.id,
                            driveModifiedTimeIso = meta.modifiedTimeIso,
                            syncPending = false,
                        ),
                    )
                    db.syncDao().clearUpsertsForSession(accountId, session.id)
                    currentCoroutineContext().ensureActive()
                }
            }
        }
    }

    override suspend fun importJson(json: String): ChatSession {
        val accountId = authProvider.activeAccountId()
            ?: throw IllegalStateException("Belum ada akun aktif.")
        val prompt = core.parsePromptJson(json)
        val entity = importPromptAsNewSession(
            accountId = accountId,
            prompt = prompt,
            driveFileId = null,
            driveModifiedIso = null,
            updatedMillis = System.currentTimeMillis(),
        )
        return entity.toDomain()
    }

    override suspend fun exportJson(sessionId: String): String {
        // Isolasi akun (Issue #97): ekspor hanya untuk sesi milik akun aktif —
        // pola yang sama dengan importJson dan deleteSession (D27). Pesan
        // untuk sesi akun lain sengaja identik dengan "tidak ditemukan".
        val accountId = authProvider.activeAccountId()
            ?: throw IllegalStateException("Belum ada akun aktif.")
        val session = db.sessionDao().getById(sessionId)
        if (session == null || session.accountId != accountId) {
            throw IllegalStateException("Sesi tidak ditemukan.")
        }
        return core.serializePromptJson(promptFromSession(session))
    }

    private suspend fun importPromptAsNewSession(
        accountId: String,
        prompt: StudioPrompt,
        driveFileId: String?,
        driveModifiedIso: String?,
        updatedMillis: Long,
        fallbackTitle: String? = null,
    ): ChatSessionEntity {
        val entity = ChatSessionEntity(
            id = UUID.randomUUID().toString(),
            accountId = accountId,
            title = prompt.title.ifBlank {
                fallbackTitle?.removeSuffix(".json")?.trim()?.takeIf { it.isNotEmpty() } ?: "Tanpa judul"
            },
            model = prompt.model ?: DEFAULT_MODEL,
            systemInstruction = prompt.systemInstruction,
            settings = prompt.settings,
            tools = app.aistudio.mobile.contract.ToolsConfig(),
            updatedAtMillis = updatedMillis,
            driveFileId = driveFileId,
            driveModifiedTimeIso = driveModifiedIso,
            extraJson = prompt.extraJson,
            syncPending = false,
        )
        // Atomik (D39): baris sesi + seluruh pesannya dalam satu transaksi —
        // batal/gagal di tengah impor/penarikan tidak meninggalkan sesi
        // dengan riwayat terpotong sebagian.
        db.withTransaction {
            db.sessionDao().upsert(entity)
            insertMessagesFromPrompt(entity, prompt)
            currentCoroutineContext().ensureActive()
        }
        return entity
    }

    private suspend fun overwriteSessionFromPrompt(
        local: ChatSessionEntity,
        prompt: StudioPrompt,
        driveModifiedIso: String,
    ) {
        val updated = local.copy(
            title = prompt.title.ifBlank { local.title },
            model = prompt.model ?: local.model,
            systemInstruction = prompt.systemInstruction,
            settings = prompt.settings,
            updatedAtMillis = maxOf(local.updatedAtMillis, parseModifiedMillis(driveModifiedIso)),
            driveModifiedTimeIso = driveModifiedIso,
            extraJson = prompt.extraJson,
            syncPending = false,
        )
        // Atomik (D39): penimpaan sesi + penggantian seluruh pesannya dalam
        // satu transaksi — kegagalan di antara hapus dan sisip pesan tidak
        // lagi dapat meninggalkan sesi kosong.
        db.withTransaction {
            db.sessionDao().upsert(updated)
            db.messageDao().deleteForSession(local.id)
            insertMessagesFromPrompt(updated, prompt)
            currentCoroutineContext().ensureActive()
        }
    }

    private suspend fun saveConflictCopy(local: ChatSessionEntity) {
        val copyId = UUID.randomUUID().toString()
        val copy = local.copy(
            id = copyId,
            title = local.title + " (salinan konflik)",
            driveFileId = null,
            driveModifiedTimeIso = null,
            syncPending = false,
            updatedAtMillis = System.currentTimeMillis(),
        )
        // Atomik (D39): salinan konflik + seluruh pesannya + antrean sync-nya
        // dalam satu transaksi — tidak ada salinan terpotong yang terlihat.
        db.withTransaction {
            db.sessionDao().upsert(copy)
            for (message in db.messageDao().listForSession(local.id)) {
                db.messageDao().upsert(
                    message.copy(id = UUID.randomUUID().toString(), sessionId = copyId),
                )
            }
            // Salinan konflik ikut antrean agar pada sinkron berikutnya ia menjadi berkasnya sendiri.
            db.syncDao().enqueue(
                SyncOpEntity(
                    accountId = local.accountId,
                    kind = "upsert",
                    sessionId = copyId,
                    createdAtMillis = System.currentTimeMillis(),
                ),
            )
            currentCoroutineContext().ensureActive()
        }
    }

    private suspend fun insertMessagesFromPrompt(session: ChatSessionEntity, prompt: StudioPrompt) {
        var millis = session.updatedAtMillis
        prompt.chunks.forEach { chunk ->
            millis += 1
            val parts = chunk.parts.ifEmpty {
                listOfNotNull(chunk.text?.let { Part.Text(it, isThought = chunk.isThought) })
            }
            db.messageDao().upsert(
                ChatMessageEntity(
                    id = UUID.randomUUID().toString(),
                    sessionId = session.id,
                    accountId = session.accountId,
                    role = chunk.role,
                    parts = parts,
                    usage = null,
                    citations = emptyList(),
                    createdAtMillis = millis,
                    isStreaming = false,
                ),
            )
        }
    }

    private suspend fun promptFromSession(session: ChatSessionEntity): StudioPrompt {
        val messages = db.messageDao().listForSession(session.id)
        val chunks = messages.map { message ->
            val textParts = message.parts.filterIsInstance<Part.Text>()
            val text = textParts.filter { !it.isThought }
                .joinToString("") { it.text }
                .takeIf { it.isNotEmpty() }
            // all{} atas daftar kosong bernilai true secara vakum; pesan yang hanya
            // berisi lampiran non-teks bukan pikiran (Issue #16.2).
            val onlyThoughts = textParts.isNotEmpty() && textParts.all { it.isThought }
            StudioChunk(
                role = message.role,
                text = text,
                isThought = onlyThoughts,
                parts = message.parts,
            )
        }
        return StudioPrompt(
            title = session.title,
            systemInstruction = session.systemInstruction,
            settings = session.settings,
            model = session.model,
            chunks = chunks,
            extraJson = session.extraJson,
        )
    }

    private fun fileNameFor(title: String): String {
        val clean = title.replace(Regex("[/\\\\:*?\"<>|\\n\\r]"), " ").trim()
        return (clean.ifBlank { "Tanpa judul" }.take(100)) + ".json"
    }

    private fun fileModifiedMillis(iso: String): Long = parseModifiedMillis(iso)

    private fun parseModifiedMillis(iso: String): Long =
        runCatching { Instant.parse(iso).toEpochMilli() }.getOrElse {
            runCatching { OffsetDateTime.parse(iso).toInstant().toEpochMilli() }.getOrDefault(0L)
        }

    private fun ChatSessionEntity.toDomain(): ChatSession = ChatSession(
        id = id,
        title = title,
        model = model,
        systemInstruction = systemInstruction,
        settings = settings,
        tools = tools,
        updatedAtMillis = updatedAtMillis,
        driveFileId = driveFileId,
        useInteractionsApi = useInteractionsApi,
    )

    private companion object {
        const val DEFAULT_MODEL = "gemini-2.5-flash"
    }
}
