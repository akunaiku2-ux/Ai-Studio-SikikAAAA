package app.aistudio.mobile.platform.chat

import androidx.room.withTransaction
import app.aistudio.mobile.contract.ChatMessage
import app.aistudio.mobile.contract.ChatRepository
import app.aistudio.mobile.contract.ChatSession
import app.aistudio.mobile.contract.ChatUiEvent
import app.aistudio.mobile.contract.Citation
import app.aistudio.mobile.contract.Content
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.CoreGateway
import app.aistudio.mobile.contract.GenerateRequest
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.StreamEvent
import app.aistudio.mobile.contract.TokenCount
import app.aistudio.mobile.contract.ToolsConfig
import app.aistudio.mobile.contract.UploadEvent
import app.aistudio.mobile.contract.UsageInfo
import app.aistudio.mobile.platform.artifact.ArtifactExtractor
import app.aistudio.mobile.platform.data.AuthProvider
import app.aistudio.mobile.platform.data.db.ArtifactEntity
import app.aistudio.mobile.platform.data.db.AiStudioDatabase
import app.aistudio.mobile.platform.data.db.ChatMessageEntity
import app.aistudio.mobile.platform.data.db.ChatSessionEntity
import app.aistudio.mobile.platform.data.db.SyncOpEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Orkestrasi ChatRepository (C.5.4): streaming disimpan bertahap ke Room,
 * pembatalan menyimpan teks parsial, thoughtSignature dipertahankan lewat
 * Part.Text tersimpan, draf bertahan di Room (selamat dari process death).
 */
class ChatRepositoryImpl(
    private val db: AiStudioDatabase,
    private val core: CoreGateway,
    private val authProvider: AuthProvider,
) : ChatRepository {

    private val activeJobs = ConcurrentHashMap<String, Job>()

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun sessions(query: String?): Flow<List<ChatSession>> =
        db.accountDao().observeActive().flatMapLatest { account ->
            if (account == null) {
                flowOf(emptyList())
            } else {
                db.sessionDao().observeForAccount(account.id, query)
                    .map { list -> list.map { it.toDomain() } }
            }
        }

    // Isolasi per akun (C.5.3/D39): pesan sesi milik akun lain tidak pernah
    // terekspos ke akun aktif — id sesi basi dari daftar akun lama
    // menghasilkan daftar kosong, sama seperti sesi yang tidak ditemukan.
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun messages(sessionId: String): Flow<List<ChatMessage>> =
        db.accountDao().observeActive().flatMapLatest { account ->
            if (account == null) {
                flowOf(emptyList())
            } else {
                flow {
                    val owned = db.sessionDao().getById(sessionId)?.accountId == account.id
                    if (owned) {
                        emitAll(
                            db.messageDao().observeForSession(sessionId)
                                .map { list -> list.map { it.toDomain() } },
                        )
                    } else {
                        emit(emptyList())
                    }
                }
            }
        }

    override suspend fun createSession(model: String): ChatSession {
        val accountId = authProvider.activeAccountId()
            ?: throw IllegalStateException("Belum ada akun aktif. Masuk dulu sebelum membuat percakapan.")
        val now = System.currentTimeMillis()
        val entity = ChatSessionEntity(
            id = UUID.randomUUID().toString(),
            accountId = accountId,
            title = TITLE_NEW,
            model = model,
            systemInstruction = null,
            settings = RunSettings(),
            tools = ToolsConfig(),
            updatedAtMillis = now,
        )
        // Atomik terhadap pembatalan (Issue #90/D37): baris sesi dan antrean
        // sync dibuat dalam satu transaksi; ensureActive di dalamnya membuat
        // pembatalan yang tiba setelah upsert tetapi sebelum ID kembali
        // menggugurkan seluruh transaksi (rollback) — tidak ada sesi yatim
        // yang ID-nya tak pernah sampai ke UI untuk dibersihkan. Pembatalan
        // setelah ID diterima UI tetap ditangani cleanup UI (PR #88).
        db.withTransaction {
            db.sessionDao().upsert(entity)
            enqueueUpsert(accountId, entity.id)
            currentCoroutineContext().ensureActive()
        }
        return entity.toDomain()
    }

    override suspend fun updateSession(session: ChatSession) {
        val existing = db.sessionDao().getById(session.id) ?: return
        // Isolasi per akun (C.5.3/D39): sesi akun lain tidak disentuh.
        if (existing.accountId != authProvider.activeAccountId()) return
        // interactionId stateful terikat pada (mode Interactions, model) yang menciptakannya:
        // perubahan salah satu berarti request berikutnya harus memulai interaksi baru
        // dengan riwayat lengkap, bukan meneruskan ID basi (Issue #44).
        val interactionReset = existing.useInteractionsApi != session.useInteractionsApi ||
            existing.model != session.model
        val updated = existing.copy(
            title = session.title,
            model = session.model,
            systemInstruction = session.systemInstruction,
            settings = session.settings,
            tools = session.tools,
            useInteractionsApi = session.useInteractionsApi,
            interactionId = if (interactionReset) null else existing.interactionId,
            updatedAtMillis = System.currentTimeMillis(),
            syncPending = if (existing.driveFileId != null) true else existing.syncPending,
        )
        // Atomik (D39): upsert baris sesi + antrean sync dalam satu transaksi
        // (koreksi atas catatan D37 yang menyebut updateSession satu upsert).
        db.withTransaction {
            db.sessionDao().upsert(updated)
            enqueueUpsert(existing.accountId, existing.id)
            currentCoroutineContext().ensureActive()
        }
    }

    override suspend fun deleteSession(sessionId: String) {
        val existing = db.sessionDao().getById(sessionId) ?: return
        // Isolasi per akun (C.5.3): hanya sesi milik akun aktif yang boleh
        // dihapus — id sesi akun lain (mis. dari daftar basi) tidak disentuh.
        if (existing.accountId != authProvider.activeAccountId()) return
        // Atomik (D39): antrean delete + penghapusan pesan/artefak/antrean
        // upsert/baris sesi dalam satu transaksi — batal/gagal di tengah
        // menggugurkan semuanya, tidak ada sesi zombie (pesan hilang, sesi
        // tersisa) maupun op delete yatim yang menghapus berkas remote
        // untuk sesi lokal yang masih ada.
        db.withTransaction {
            if (existing.driveFileId != null) {
                db.syncDao().enqueue(
                    SyncOpEntity(
                        accountId = existing.accountId,
                        kind = "delete",
                        sessionId = existing.id,
                        driveFileId = existing.driveFileId,
                        createdAtMillis = System.currentTimeMillis(),
                    ),
                )
            }
            db.messageDao().deleteForSession(sessionId)
            db.artifactDao().deleteForSession(sessionId)
            db.syncDao().clearUpsertsForSession(existing.accountId, sessionId)
            db.sessionDao().deleteById(sessionId)
            currentCoroutineContext().ensureActive()
        }
    }

    override fun send(sessionId: String, text: String, attachments: List<Part>): Flow<ChatUiEvent> =
        generationFlow(sessionId = sessionId, appendUserMessage = true, userText = text, attachments = attachments)

    // Amandemen 0006/D50: kirim bertoken — token terpersist pada pesan
    // pengguna (idempoten per sesi) dan ter-echo lewat riwayat/event.
    override fun send(
        sessionId: String,
        text: String,
        attachments: List<Part>,
        clientSubmissionId: String,
    ): Flow<ChatUiEvent> =
        generationFlow(
            sessionId = sessionId,
            appendUserMessage = true,
            userText = text,
            attachments = attachments,
            clientSubmissionId = clientSubmissionId,
        )

    override fun regenerate(sessionId: String, messageId: String): Flow<ChatUiEvent> = flow {
        db.messageDao().getById(messageId)
            ?: throw IllegalStateException("Pesan tidak ditemukan.")
        val all = db.messageDao().listForSession(sessionId)
        val index = all.indexOfFirst { it.id == messageId }
        if (index < 0) throw IllegalStateException("Pesan tidak ada di sesi ini.")
        // Isolasi per akun (C.5.3/D39): pemotongan hanya untuk sesi milik
        // akun aktif; sesi akun lain ditolak sebagai tidak ditemukan.
        val session = db.sessionDao().getById(sessionId)
            ?: throw IllegalStateException("Sesi tidak ditemukan.")
        if (session.accountId != authProvider.activeAccountId()) {
            throw IllegalStateException("Sesi tidak ditemukan.")
        }
        val userText = all.subList(0, index)
            .lastOrNull { it.role == ROLE_USER }
            ?.let { ArtifactExtractor.textOf(it.parts) }
            ?: ""
        // Atomik (D39): pemotongan riwayat + artefak + reset interactionId
        // dalam satu transaksi — batal/gagal di tengah menggugurkan
        // semuanya, riwayat sebelum titik cabang tetap utuh.
        db.withTransaction {
            all.drop(index).forEach { db.messageDao().deleteById(it.id) }
            db.artifactDao().deleteForSession(sessionId)
            clearInteractionId(sessionId)
            currentCoroutineContext().ensureActive()
        }
        emitAll(
            generationFlow(
                sessionId = sessionId,
                appendUserMessage = false,
                userText = userText,
                attachments = emptyList(),
            ),
        )
    }

    override suspend fun editAndRerun(sessionId: String, messageId: String, newText: String): Flow<ChatUiEvent> {
        val target = db.messageDao().getById(messageId)
            ?: throw IllegalStateException("Pesan tidak ditemukan.")
        val all = db.messageDao().listForSession(sessionId)
        val index = all.indexOfFirst { it.id == messageId }
        if (index < 0) throw IllegalStateException("Pesan tidak ada di sesi ini.")
        // Isolasi per akun (C.5.3/D39): penyuntingan hanya untuk sesi milik
        // akun aktif; sesi akun lain ditolak sebagai tidak ditemukan.
        val session = db.sessionDao().getById(sessionId)
            ?: throw IllegalStateException("Sesi tidak ditemukan.")
        if (session.accountId != authProvider.activeAccountId()) {
            throw IllegalStateException("Sesi tidak ditemukan.")
        }
        var replaced = false
        val newParts = target.parts.map { part ->
            if (!replaced && part is Part.Text && !part.isThought) {
                replaced = true
                part.copy(text = newText, thoughtSignature = null)
            } else {
                part
            }
        }
        val finalParts = if (replaced) newParts else newParts + Part.Text(newText)
        // Atomik (D39): suntingan pesan + pemotongan riwayat sesudahnya +
        // artefak + reset interactionId dalam satu transaksi.
        db.withTransaction {
            db.messageDao().upsert(target.copy(parts = finalParts))
            all.drop(index + 1).forEach { db.messageDao().deleteById(it.id) }
            db.artifactDao().deleteForSession(sessionId)
            clearInteractionId(sessionId)
            currentCoroutineContext().ensureActive()
        }
        return generationFlow(
            sessionId = sessionId,
            appendUserMessage = false,
            userText = newText,
            attachments = emptyList(),
        )
    }

    /**
     * Cabang ulang (regenerate/editAndRerun) menghapus riwayat setelah titik cabang,
     * sehingga interactionId server lama tidak boleh diteruskan (Issue #16.1).
     * generationFlow membaca sesi dari Room saat koleksi, jadi pembersihan di sini
     * membuat request berikutnya mulai dari interaction baru (previous=null).
     */
    private suspend fun clearInteractionId(sessionId: String) {
        val current = db.sessionDao().getById(sessionId) ?: return
        if (current.interactionId != null) {
            db.sessionDao().upsert(current.copy(interactionId = null))
        }
    }

    override suspend fun stop(sessionId: String) {
        activeJobs.remove(sessionId)?.cancel()
    }

    /**
     * Batalkan semua stream aktif lalu tunggu semuanya selesai (C.5.1,
     * dipanggil perakit saat akun berganti/keluar). Parsial tetap disimpan
     * lewat jalur CancellationException di [generationFlow]; join memastikan
     * tidak ada penulis yang tertinggal saat data akun lama dibersihkan.
     */
    internal suspend fun cancelAllActiveStreams() {
        val jobs = activeJobs.values.toList()
        jobs.forEach { it.cancel() }
        jobs.forEach { it.join() }
    }

    override suspend fun countTokens(sessionId: String, draft: String): TokenCount {
        val session = db.sessionDao().getById(sessionId)
        // Isolasi per akun (C.5.3/D39): riwayat sesi akun lain tidak dibaca;
        // jatuh ke estimasi lokal draf seperti sesi yang tidak ditemukan.
        if (session == null || session.accountId != authProvider.activeAccountId()) {
            return TokenCount(core.estimateTokensLocal(draft))
        }
        val auth = authProvider.authFor(session.accountId)
        val history = db.messageDao().listForSession(sessionId)
            .filter { !it.isStreaming }
            .map { Content(it.role, it.parts) }
        val request = GenerateRequest(
            model = session.model,
            systemInstruction = session.systemInstruction,
            contents = history + Content(ROLE_USER, listOf(Part.Text(draft))),
            settings = session.settings,
            tools = session.tools,
        )
        return try {
            core.countTokens(auth, request)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val allText = history.joinToString("\n") { c ->
                c.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
            } + draft
            TokenCount(core.estimateTokensLocal(allText))
        }
    }

    override suspend fun saveDraft(sessionId: String, draft: String) {
        // Issue #204/D44: UPDATE kolom draft ter-scope akun aktif — tanpa
        // baca snapshot entitas, sehingga perubahan sesi bersamaan (judul,
        // model, interactionId, status sync) tidak tertimpa dan sesi yang
        // sudah terhapus tidak terhidupkan kembali oleh REPLACE upsert.
        val accountId = authProvider.activeAccountId() ?: return
        db.sessionDao().updateDraft(accountId, sessionId, draft)
    }

    override suspend fun loadDraft(sessionId: String): String {
        val session = db.sessionDao().getById(sessionId) ?: return ""
        // Isolasi per akun (C.5.3/D39): draf sesi akun lain tidak terekspos.
        return if (session.accountId == authProvider.activeAccountId()) session.draft else ""
    }

    override fun upload(localPath: String, mimeType: String, name: String): Flow<UploadEvent> = flow {
        val accountId = authProvider.activeAccountId()
            ?: throw IllegalStateException("Belum ada akun aktif.")
        val auth = authProvider.authFor(accountId)
        core.uploadFile(auth, localPath, mimeType, name).collect { event -> emit(event) }
    }

    private fun generationFlow(
        sessionId: String,
        appendUserMessage: Boolean,
        userText: String,
        attachments: List<Part>,
        clientSubmissionId: String? = null,
    ): Flow<ChatUiEvent> = flow {
        val job = currentCoroutineContext()[Job]
        if (job != null) activeJobs[sessionId] = job

        val session = db.sessionDao().getById(sessionId)
            ?: throw IllegalStateException("Sesi tidak ditemukan.")
        // Isolasi per akun (C.5.3/D39): generasi hanya untuk sesi milik akun
        // aktif — id sesi akun lain (mis. daftar basi) ditolak sebagai tidak
        // ditemukan sebelum pesan apa pun ditambahkan atas nama akun lain.
        if (session.accountId != authProvider.activeAccountId()) {
            throw IllegalStateException("Sesi tidak ditemukan.")
        }
        val nowStart = System.currentTimeMillis()
        if (appendUserMessage) {
            val existing = db.messageDao().listForSession(sessionId)
            val lastMillis = existing.lastOrNull()?.createdAtMillis ?: 0L
            // Idempotensi token (amandemen 0006/D50): pengiriman ulang dengan
            // token yang sudah terpersist tidak meng-append pesan pengguna
            // duplikat; generasi berjalan di atas riwayat yang ada.
            val tokenAlreadyPersisted =
                clientSubmissionId != null && existing.any { it.clientSubmissionId == clientSubmissionId }
            if (!tokenAlreadyPersisted) {
                db.messageDao().upsert(
                    ChatMessageEntity(
                        id = UUID.randomUUID().toString(),
                        sessionId = sessionId,
                        accountId = session.accountId,
                        role = ROLE_USER,
                        parts = attachments + Part.Text(userText),
                        usage = null,
                        citations = emptyList(),
                        createdAtMillis = maxOf(nowStart, lastMillis + 1),
                        isStreaming = false,
                        clientSubmissionId = clientSubmissionId,
                    ),
                )
            }
        }

        val history = db.messageDao().listForSession(sessionId).filter { !it.isStreaming }
        val auth = authProvider.authFor(session.accountId)
        val request = GenerateRequest(
            model = session.model,
            systemInstruction = session.systemInstruction,
            contents = history.map { Content(it.role, it.parts) },
            settings = session.settings,
            tools = session.tools,
            useInteractionsApi = session.useInteractionsApi,
            previousInteractionId = if (session.useInteractionsApi) session.interactionId else null,
        )

        val modelId = UUID.randomUUID().toString()
        val modelCreatedAt = maxOf(
            System.currentTimeMillis(),
            (history.lastOrNull()?.createdAtMillis ?: 0L) + 1,
        )
        val partialText = StringBuilder()
        val thoughtText = StringBuilder()
        val functionParts = mutableListOf<Part>()
        val citations = mutableListOf<Citation>()
        var usage: UsageInfo? = null
        var interactionId: String? = session.interactionId

        fun buildParts(): List<Part> = buildList {
            if (thoughtText.isNotEmpty()) add(Part.Text(thoughtText.toString(), isThought = true))
            if (partialText.isNotEmpty()) add(Part.Text(partialText.toString()))
            addAll(functionParts)
            if (isEmpty()) add(Part.Text(""))
        }

        fun buildMessage(streaming: Boolean): ChatMessage = ChatMessage(
            id = modelId,
            sessionId = sessionId,
            role = ROLE_MODEL,
            parts = buildParts(),
            usage = usage,
            citations = citations.toList(),
            createdAtMillis = modelCreatedAt,
            isStreaming = streaming,
        )

        suspend fun persist(streaming: Boolean) {
            db.messageDao().upsert(
                ChatMessageEntity(
                    id = modelId,
                    sessionId = sessionId,
                    accountId = session.accountId,
                    role = ROLE_MODEL,
                    parts = buildParts(),
                    usage = usage,
                    citations = citations.toList(),
                    createdAtMillis = modelCreatedAt,
                    isStreaming = streaming,
                ),
            )
        }

        suspend fun finalizeSession() {
            val latest = db.sessionDao().getById(sessionId) ?: session
            val firstUserText = db.messageDao().listForSession(sessionId)
                .firstOrNull { it.role == ROLE_USER }
                ?.let { ArtifactExtractor.textOf(it.parts) }
                .orEmpty()
            val title = if (latest.title == TITLE_NEW && firstUserText.isNotBlank()) {
                firstUserText.replace('\n', ' ').trim().take(48)
            } else {
                latest.title
            }
            val allMessages = db.messageDao().listForSession(sessionId)
            val artifacts = allMessages.flatMap { msg ->
                ArtifactExtractor.extract(ArtifactExtractor.textOf(msg.parts)).map { file ->
                    ArtifactEntity(
                        id = UUID.randomUUID().toString(),
                        accountId = latest.accountId,
                        sessionId = sessionId,
                        sourceMessageId = msg.id,
                        path = file.path,
                        language = file.language,
                        content = file.content,
                    )
                }
            }.distinctBy { it.path }
            db.withTransaction {
                // D44: hanya kolom hasil generasi yang ditulis — kolom lain
                // yang berubah bersamaan (mis. draf dari saveDraft) tidak
                // tertimpa snapshot `latest` yang dibaca sebelum transaksi.
                db.sessionDao().updateAfterGeneration(
                    sessionId = sessionId,
                    title = title,
                    updatedAtMillis = System.currentTimeMillis(),
                    interactionId = interactionId,
                    syncPending = if (latest.driveFileId != null) true else latest.syncPending,
                )
                db.syncDao().enqueue(
                    SyncOpEntity(
                        accountId = latest.accountId,
                        kind = "upsert",
                        sessionId = sessionId,
                        createdAtMillis = System.currentTimeMillis(),
                    ),
                )
                db.artifactDao().deleteForSession(sessionId)
                if (artifacts.isNotEmpty()) db.artifactDao().insertAll(artifacts)
            }
        }

        persist(streaming = true)
        var lastPersistMillis = 0L
        try {
            core.streamGenerate(auth, request).collect { event ->
                when (event) {
                    is StreamEvent.TextDelta -> partialText.append(event.text)
                    is StreamEvent.ThoughtDelta -> thoughtText.append(event.text)
                    is StreamEvent.Grounding -> citations.addAll(event.citations)
                    is StreamEvent.Call -> functionParts.add(Part.FunctionCall(event.name, event.argsJson))
                    is StreamEvent.Usage -> usage = event.usage
                    is StreamEvent.InteractionId -> interactionId = event.id
                    is StreamEvent.Finished -> Unit
                }
                val now = System.currentTimeMillis()
                if (now - lastPersistMillis >= 150L) {
                    lastPersistMillis = now
                    persist(streaming = true)
                }
            }
            withContext(NonCancellable) {
                persist(streaming = false)
                finalizeSession()
            }
            emit(ChatUiEvent.Message(buildMessage(streaming = false)))
        } catch (e: CoreError.Cancelled) {
            withContext(NonCancellable) {
                // Native cancellation can contain text beyond the deltas consumed by this
                // collector. Append only a confirmed suffix; never overwrite or concatenate
                // unrelated text if a different gateway reports an inconsistent snapshot.
                val consumed = partialText.toString()
                if (e.partialText.startsWith(consumed)) {
                    partialText.append(e.partialText.substring(consumed.length))
                }
                persist(streaming = false)
                finalizeSession()
            }
            emit(ChatUiEvent.Failure(e, buildMessage(streaming = false)))
        } catch (e: CoreError) {
            withContext(NonCancellable) {
                persist(streaming = false)
                finalizeSession()
            }
            emit(ChatUiEvent.Failure(e, buildMessage(streaming = false)))
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                persist(streaming = false)
                finalizeSession()
            }
            throw e
        } finally {
            activeJobs.remove(sessionId)
        }
    }

    private suspend fun enqueueUpsert(accountId: String, sessionId: String) {
        db.syncDao().enqueue(
            SyncOpEntity(
                accountId = accountId,
                kind = "upsert",
                sessionId = sessionId,
                createdAtMillis = System.currentTimeMillis(),
            ),
        )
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

    private fun ChatMessageEntity.toDomain(): ChatMessage = ChatMessage(
        id = id,
        sessionId = sessionId,
        role = role,
        parts = parts,
        usage = usage,
        citations = citations,
        createdAtMillis = createdAtMillis,
        isStreaming = isStreaming,
        clientSubmissionId = clientSubmissionId,
    )

    private companion object {
        const val ROLE_USER = "user"
        const val ROLE_MODEL = "model"
        const val TITLE_NEW = "Percakapan baru"
    }
}
