package app.aistudio.mobile.contract

import kotlinx.coroutines.flow.Flow

/* ---------- Repository (diimplementasikan PLATFORM, dikonsumsi UI) ---------- */
data class Account(
    val id: String,
    val displayName: String,
    val email: String,
    val avatarUrl: String?,
    val hasApiKey: Boolean,
    val driveLinked: Boolean,
    val isActive: Boolean,
)
enum class DriveScopeMode { FULL_DRIVE, DRIVE_FILE_ONLY }
interface AccountRepository {
    val accounts: Flow<List<Account>>
    val active: Flow<Account?>
    suspend fun signIn(hostActivity: android.app.Activity): Result<Account> // Credential Manager (One-Tap)
    suspend fun switchTo(accountId: String)
    suspend fun signOut(accountId: String)
    suspend fun setApiKey(accountId: String, apiKey: String): Result<Unit> // validasi lewat listModels
    suspend fun linkDrive(hostActivity: android.app.Activity, mode: DriveScopeMode): Result<Unit>
}
enum class ThemeMode { LIGHT, DARK, DUSK, PURE_OLED, SYSTEM }
data class UiPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val accentId: String = "default",
    val reduceAnimations: Boolean = false,
    val wrapCode: Boolean = false,
)
interface PreferencesRepository {
    val ui: Flow<UiPreferences>
    suspend fun update(transform: (UiPreferences) -> UiPreferences)
}

data class ChatMessage(
    val id: String,
    val sessionId: String,
    val role: String,
    val parts: List<Part>,
    val usage: UsageInfo?,
    val citations: List<Citation>,
    val createdAtMillis: Long,
    val isStreaming: Boolean = false,
)
data class ChatSession(
    val id: String,
    val title: String,
    val model: String,
    val systemInstruction: String?,
    val settings: RunSettings,
    val tools: ToolsConfig,
    val updatedAtMillis: Long,
    val driveFileId: String?,
)
sealed interface ChatUiEvent { // untuk streaming ke UI
    data class Message(val message: ChatMessage) : ChatUiEvent
    data class Failure(val error: CoreError, val partial: ChatMessage?) : ChatUiEvent
}
interface ChatRepository {
    fun sessions(query: String? = null): Flow<List<ChatSession>>
    fun messages(sessionId: String): Flow<List<ChatMessage>>
    suspend fun createSession(model: String): ChatSession
    suspend fun updateSession(session: ChatSession)
    suspend fun deleteSession(sessionId: String)
    fun send(sessionId: String, text: String, attachments: List<Part>): Flow<ChatUiEvent>
    fun regenerate(sessionId: String, messageId: String): Flow<ChatUiEvent>
    suspend fun editAndRerun(sessionId: String, messageId: String, newText: String): Flow<ChatUiEvent>
    suspend fun stop(sessionId: String)
    suspend fun countTokens(sessionId: String, draft: String): TokenCount
    suspend fun saveDraft(sessionId: String, draft: String)
    suspend fun loadDraft(sessionId: String): String
    fun upload(localPath: String, mimeType: String, name: String): Flow<UploadEvent>
}
interface ModelRepository {
    val models: Flow<List<ModelInfo>>
    suspend fun refresh()
}
interface LibraryRepository { // sinkron Drive "Google AI Studio"
    val syncState: Flow<String> // "idle" | "syncing" | "error:<pesan>"
    suspend fun sync()
    suspend fun importJson(json: String): ChatSession
    suspend fun exportJson(sessionId: String): String
}
data class PromptTemplate(
    val id: String,
    val title: String,
    val category: String,
    val systemInstruction: String?,
    val userPrompt: String,
    val settings: RunSettings,
)
interface TemplateRepository {
    val templates: Flow<List<PromptTemplate>>
    suspend fun save(t: PromptTemplate)
    suspend fun delete(id: String)
}
interface LiveRepository {
    suspend fun start(config: LiveConfig): LiveChannel
    fun micLevel(): Flow<Float>
    fun bindCameraPreview(
        lifecycleOwner: androidx.lifecycle.LifecycleOwner,
        surfaceProvider: androidx.camera.core.Preview.SurfaceProvider,
    )
}
interface MediaRepository {
    fun generate(req: MediaRequest): Flow<MediaEvent>
    suspend fun saveToGallery(mimeType: String, bytes: ByteArray, name: String): String
}
data class ArtifactFile(val path: String, val language: String?, val content: String)
interface ArtifactRepository {
    fun artifactsOf(sessionId: String): Flow<List<ArtifactFile>>
    suspend fun export(sessionId: String): String /* uri zip */
    fun openInExternalBrowser(html: String)
}
interface DiagnosticsRepository {
    suspend fun runDiagnostics(): List<Pair<String, String>> /* (pemeriksaan, hasil) */
}
interface MarkdownService {
    fun newStream(): MarkdownStream
}

/* ---------- Paket dependensi UI ---------- */
interface UiDependencies {
    val accounts: AccountRepository
    val preferences: PreferencesRepository
    val chats: ChatRepository
    val models: ModelRepository
    val library: LibraryRepository
    val templates: TemplateRepository
    val live: LiveRepository
    val media: MediaRepository
    val artifacts: ArtifactRepository
    val diagnostics: DiagnosticsRepository
    val markdown: MarkdownService
}
