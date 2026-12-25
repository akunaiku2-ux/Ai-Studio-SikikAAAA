package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*

internal enum class CatalogScenario { NORMAL, SLOW, FAILURE, EMPTY }

/** In-memory storage keyed by account. A stream captures its owner before its first suspension. */
internal class FakeChatRepository(
    private val accountId: StateFlow<String?>,
    private val scenario: CatalogScenario,
) : ChatRepository {
    private data class AccountChats(
        val sessions: List<ChatSession> = emptyList(),
        val messages: Map<String, List<ChatMessage>> = emptyMap(),
        val drafts: Map<String, String> = emptyMap(),
    )

    private val stores = MutableStateFlow<Map<String, AccountChats>>(emptyMap())
    private val generations = MutableStateFlow<Map<String, Long>>(emptyMap())
    private fun generation(owner: String) = generations.value[owner] ?: 0L
    private fun ensureOwnerGeneration(owner: String, expected: Long) {
        if (generation(owner) != expected) throw CancellationException("Demo account signed out")
    }
    private class DemoStream(var stopped: Boolean = false)
    private val streamLock = Any()
    private val streams = mutableMapOf<Pair<String, String>, MutableSet<DemoStream>>()
    private val sequence = java.util.concurrent.atomic.AtomicLong()
    private fun nextOrdinal(): Long = sequence.incrementAndGet()
    private fun owner() = accountId.value ?: throw CoreError.Unauthorized("No demo account")
    private fun state(owner: String) = stores.value[owner] ?: AccountChats()
    private fun update(owner: String, transform: (AccountChats) -> AccountChats) {
        stores.update { old -> old + (owner to transform(old[owner] ?: AccountChats())) }
    }

    /** Atomic, account-scoped storage for the catalog's deliberately text-only JSON subset. */
    internal fun importDemoPrompt(prompt: CatalogTextPrompt): ChatSession {
        val owner = owner()
        val ordinal = nextOrdinal()
        val id = "demo-$ordinal"
        val session = ChatSession(id, prompt.title.ifBlank { "Tanpa judul" }, prompt.model ?: "demo-chat",
            prompt.systemInstruction, RunSettings(), ToolsConfig(), ordinal, null)
        val messages = prompt.chunks.map { (role, text) -> message(id, role, listOf(Part.Text(text))) }
        update(owner) { store -> store.copy(sessions = listOf(session) + store.sessions,
            messages = store.messages + (id to messages)) }
        return session
    }

    internal fun exportDemoPrompt(sessionId: String): CatalogTextPrompt {
        val owner = owner()
        val store = state(owner)
        val session = store.sessions.firstOrNull { it.id == sessionId }
            ?: throw CoreError.BadRequest("Unknown demo session")
        if (session.settings != RunSettings() || session.tools != ToolsConfig() || session.useInteractionsApi) {
            throw CoreError.BadRequest("Catalog JSON supports default settings only")
        }
        val chunks = store.messages[sessionId].orEmpty().map { message ->
            if (message.role !in setOf("user", "model") || message.usage != null ||
                message.citations.isNotEmpty() || message.isStreaming || message.parts.size != 1 || message.parts.any {
                    it !is Part.Text || it.isThought || it.thoughtSignature != null
                }) throw CoreError.BadRequest("Catalog JSON supports plain text only")
            message.role to message.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        }
        return CatalogTextPrompt(session.title, session.model, session.systemInstruction, chunks)
    }

    /** Forget local demo data on sign-out, not merely when switching the active account. */
    internal fun clearAccount(account: String) {
        generations.update { it + (account to ((it[account] ?: 0L) + 1L)) }
        stores.update { it - account }
    }

    override fun sessions(query: String?) = combine(accountId, stores) { owner, data ->
        owner?.let(data::get)?.sessions.orEmpty().filter { query.isNullOrBlank() || it.title.contains(query, ignoreCase = true) }
    }

    override fun messages(sessionId: String) = combine(accountId, stores) { owner, data ->
        owner?.let(data::get)?.messages?.get(sessionId).orEmpty()
    }

    override suspend fun createSession(model: String): ChatSession {
        val owner = owner()
        val ordinal = nextOrdinal()
        val id = "demo-$ordinal"
        return ChatSession(id, "Percakapan $ordinal", model, null, RunSettings(), ToolsConfig(), ordinal, null)
            .also { session -> update(owner) { it.copy(sessions = listOf(session) + it.sessions) } }
    }

    override suspend fun updateSession(session: ChatSession) = update(owner()) { store ->
        store.copy(sessions = store.sessions.map { if (it.id == session.id) session else it })
    }

    override suspend fun deleteSession(sessionId: String) = update(owner()) {
        it.copy(sessions = it.sessions.filterNot { session -> session.id == sessionId },
            messages = it.messages - sessionId, drafts = it.drafts - sessionId)
    }

    private val submissionLock = Any()

    override fun send(sessionId: String, text: String, attachments: List<Part>) =
        sendDemo(sessionId, text, attachments, null)

    override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String) =
        sendDemo(sessionId, text, attachments, clientSubmissionId)

    private fun sendDemo(sessionId: String, text: String, attachments: List<Part>, token: String?) = flow {
        val owner = owner()
        val generation = generation(owner)
        val user = synchronized(submissionLock) {
            checkedSession(owner, sessionId)
            val previous = token?.let { id -> state(owner).messages[sessionId].orEmpty()
                .firstOrNull { it.role == "user" && it.clientSubmissionId == id } }
            previous ?: message(sessionId, "user", listOf(Part.Text(text)) + attachments)
                .copy(clientSubmissionId = token).also { persist(owner, it) }
        }
        emit(ChatUiEvent.Message(user))
        ensureOwnerGeneration(owner, generation)
        emitAll(response(owner, generation, message(sessionId, "model", emptyList())))
    }

    override fun regenerate(sessionId: String, messageId: String) = flow {
        val owner = owner()
        val generation = generation(owner)
        val history = state(owner).messages[sessionId].orEmpty()
        val index = history.indexOfFirst { it.id == messageId }
        if (index < 0) throw CoreError.BadRequest("Unknown demo message")
        replaceHistory(owner, sessionId, history.take(index))
        emitAll(response(owner, generation, message(sessionId, "model", emptyList())))
    }

    override suspend fun editAndRerun(sessionId: String, messageId: String, newText: String) = flow {
        val owner = owner()
        val generation = generation(owner)
        val history = state(owner).messages[sessionId].orEmpty()
        val index = history.indexOfFirst { it.id == messageId }
        if (index < 0) throw CoreError.BadRequest("Unknown demo message")
        val previous = history[index]
        var replaced = false
        val parts = previous.parts.map { part ->
            if (!replaced && part is Part.Text && !part.isThought) {
                replaced = true
                part.copy(text = newText, thoughtSignature = null)
            } else part
        }
        val edited = previous.copy(parts = if (replaced) parts else parts + Part.Text(newText))
        replaceHistory(owner, sessionId, history.take(index) + edited)
        emit(ChatUiEvent.Message(edited))
        ensureOwnerGeneration(owner, generation)
        emitAll(response(owner, generation, message(sessionId, "model", emptyList())))
    }

    private fun replaceHistory(owner: String, session: String, messages: List<ChatMessage>) = update(owner) {
        it.copy(messages = it.messages + (session to messages))
    }

    private fun checkedSession(owner: String, id: String) {
        if (state(owner).sessions.none { it.id == id }) throw CoreError.BadRequest("Unknown demo session")
    }

    private fun message(session: String, role: String, parts: List<Part>): ChatMessage {
        val ordinal = nextOrdinal()
        return ChatMessage("demo-$ordinal", session, role, parts, null, emptyList(), ordinal)
    }

    private fun persist(owner: String, message: ChatMessage) = update(owner) { store ->
        val old = store.messages[message.sessionId].orEmpty()
        val next = (old + message).associateBy { it.id }.values.toList()
        store.copy(messages = store.messages + (message.sessionId to next))
    }

    private fun response(owner: String, generation: Long, initial: ChatMessage) = flow {
        ensureOwnerGeneration(owner, generation)
        val key = owner to initial.sessionId
        val stream = DemoStream()
        synchronized(streamLock) { streams.getOrPut(key) { mutableSetOf() }.add(stream) }
        var latest = initial.copy(parts = emptyList(), isStreaming = true)
        try {
            for (chunk in listOf("Ini respons demo.", " Tidak ada permintaan jaringan.", " Silakan coba lagi.")) {
                delay(if (scenario == CatalogScenario.SLOW) 1100 else 180)
                ensureOwnerGeneration(owner, generation)
                if (synchronized(streamLock) { stream.stopped }) break
                val text = latest.parts.filterIsInstance<Part.Text>().joinToString("") { it.text } + chunk
                latest = latest.copy(parts = listOf(Part.Text(text)))
                emit(ChatUiEvent.Message(latest))
                if (scenario == CatalogScenario.FAILURE) {
                    emit(ChatUiEvent.Failure(CoreError.Network("Demo offline"), latest.copy(isStreaming = false)))
                    return@flow
                }
            }
            ensureOwnerGeneration(owner, generation)
            emit(ChatUiEvent.Message(latest.copy(isStreaming = false)))
        } finally {
            if (generation(owner) == generation && latest.parts.isNotEmpty() && state(owner).sessions.any { it.id == initial.sessionId }) {
                persist(owner, latest.copy(isStreaming = false))
            }
            synchronized(streamLock) {
                streams[key]?.let { running ->
                    running.remove(stream)
                    if (running.isEmpty()) streams.remove(key)
                }
            }
        }
    }

    override suspend fun stop(sessionId: String) {
        val key = owner() to sessionId
        synchronized(streamLock) { streams[key]?.forEach { it.stopped = true } }
    }
    override suspend fun countTokens(sessionId: String, draft: String): TokenCount =
        TokenCount(draft.splitToSequence(Regex("\\s+")).count { it.isNotBlank() })
    override suspend fun saveDraft(sessionId: String, draft: String) {
        val owner = accountId.value ?: return
        update(owner) { store ->
            if (store.sessions.none { it.id == sessionId }) store
            else store.copy(drafts = store.drafts + (sessionId to draft))
        }
    }
    override suspend fun loadDraft(sessionId: String): String {
        val owner = accountId.value ?: return ""
        val store = state(owner)
        return if (store.sessions.any { it.id == sessionId }) store.drafts[sessionId].orEmpty() else ""
    }
    override fun upload(localPath: String, mimeType: String, name: String) = flow {
        emit(UploadEvent.Progress(0, 100))
        delay(160)
        emit(UploadEvent.Progress(100, 100))
        emit(UploadEvent.Done("demo://attachment", mimeType, name))
    }
}
