package app.aistudio.mobile.contract

import kotlinx.coroutines.flow.Flow

/* ---------- Auth & konteks ---------- */
data class AuthContext(val apiKey: String? = null, val driveAccessToken: String? = null)

/* ---------- Konten ---------- */
sealed interface Part {
    data class Text(val text: String, val isThought: Boolean = false, val thoughtSignature: String? = null) : Part
    data class InlineData(val mimeType: String, val base64: String) : Part
    data class FileData(val mimeType: String, val fileUri: String) : Part
    data class FunctionCall(val name: String, val argsJson: String) : Part
    data class FunctionResponse(val name: String, val responseJson: String) : Part
}
data class Content(val role: String, val parts: List<Part>)           // role: "user" | "model"

enum class ThinkingLevel { MINIMAL, LOW, MEDIUM, HIGH }
data class ThinkingConfig(val level: ThinkingLevel? = null, val budgetTokens: Int? = null, val includeThoughts: Boolean = true)
enum class MediaResolution { UNSPECIFIED, LOW, MEDIUM, HIGH, ULTRA_HIGH }
data class SafetySetting(val category: String, val threshold: String)

data class RunSettings(
    val temperature: Double? = null, val topP: Double? = null, val topK: Int? = null,
    val maxOutputTokens: Int? = null, val stopSequences: List<String> = emptyList(),
    val thinking: ThinkingConfig? = null, val mediaResolution: MediaResolution = MediaResolution.UNSPECIFIED,
    val responseMimeType: String? = null, val responseSchemaJson: String? = null,
    val safety: List<SafetySetting> = emptyList(),
)
data class ToolsConfig(
    val googleSearch: Boolean = false, val googleMaps: Boolean = false,
    val urlContext: Boolean = false, val codeExecution: Boolean = false,
    val functionDeclarationsJson: String? = null,
)
data class GenerateRequest(
    val model: String, val systemInstruction: String? = null, val contents: List<Content>,
    val settings: RunSettings = RunSettings(), val tools: ToolsConfig = ToolsConfig(),
    val useInteractionsApi: Boolean = false, val previousInteractionId: String? = null,
)

/* ---------- Hasil & stream ---------- */
data class Citation(val title: String?, val uri: String, val kind: String /* "search" | "maps" | "url" */)
data class UsageInfo(val promptTokens: Int, val outputTokens: Int, val thoughtTokens: Int, val totalTokens: Int)
sealed interface StreamEvent {
    data class TextDelta(val text: String) : StreamEvent
    data class ThoughtDelta(val text: String) : StreamEvent
    data class Grounding(val citations: List<Citation>) : StreamEvent
    data class Call(val name: String, val argsJson: String) : StreamEvent
    data class Usage(val usage: UsageInfo) : StreamEvent
    data class InteractionId(val id: String) : StreamEvent
    data class Finished(val reason: String) : StreamEvent
}
data class GenerateResult(val contents: List<Content>, val usage: UsageInfo?, val citations: List<Citation>, val interactionId: String?)
data class TokenCount(val totalTokens: Int)
data class ModelInfo(
    val id: String, val displayName: String, val description: String?, val inputTokenLimit: Int?, val outputTokenLimit: Int?,
    val supportsThinking: Boolean, val supportsMultimodal: Boolean, val isMedia: Boolean, val isFast: Boolean,
    // Kapabilitas presisi (amandemen aditif 0001, Issue #32): false = belum terkonfirmasi.
    val supportsThinkingLevels: Boolean = false,
    val supportsThinkingBudget: Boolean = false,
    val supportsTools: Boolean = false,
    val supportsMediaResolution: Boolean = false,
    val supportsSafetySettings: Boolean = false,
    // Dukungan Live API BidiGenerateContent (amandemen aditif 0002, Issue #17): false = belum terkonfirmasi.
    val supportsLive: Boolean = false,
)

/* ---------- Error (dipetakan ke pesan Indonesia di UI) ---------- */
sealed class CoreError(message: String) : Exception(message) {
    class BadRequest(val detail: String) : CoreError(detail)                 // 400
    class Unauthorized(val detail: String) : CoreError(detail)               // 401 (Drive: auto-refresh di platform)
    class Forbidden(val detail: String) : CoreError(detail)                  // 403
    class RateLimited(val retryAfterSeconds: Int?) : CoreError("429")        // 429 kuota
    class Network(val detail: String) : CoreError(detail)
    class Timeout : CoreError("timeout")
    class Cancelled(val partialText: String) : CoreError("cancelled")        // teks parsial tetap aman
    class Parse(val detail: String) : CoreError(detail)
    class Internal(val detail: String) : CoreError(detail)
}

/* ---------- Files API ---------- */
sealed interface UploadEvent {
    data class Progress(val sentBytes: Long, val totalBytes: Long) : UploadEvent
    data class Done(val fileUri: String, val mimeType: String, val name: String) : UploadEvent
}

/* ---------- Live API ---------- */
data class LiveConfig(
    val model: String, val voiceName: String = "Puck", val responseAudio: Boolean = true,
    val systemInstruction: String? = null, val affectiveDialog: Boolean = false, val proactiveAudio: Boolean = false,
    val withVideo: Boolean = false,
    val manualActivityDetection: Boolean = false,
)
sealed interface LiveEvent {
    data class AudioChunk(val pcm24k: ByteArray) : LiveEvent
    data class Transcript(val text: String, val fromUser: Boolean) : LiveEvent
    data object Interrupted : LiveEvent
    data object TurnComplete : LiveEvent
    data class Failed(val error: CoreError) : LiveEvent
}
interface LiveChannel {
    val events: Flow<LiveEvent>
    suspend fun sendAudio(pcm16k: ByteArray)
    suspend fun sendVideoFrame(jpeg: ByteArray)
    suspend fun sendText(text: String)
    suspend fun close()
    val supportsManualActivity: Boolean get() = false
    suspend fun beginActivity() {
        throw CoreError.BadRequest(
            "Manual activity signaling requires LiveConfig.manualActivityDetection = true.",
        )
    }
    suspend fun endActivity() {
        throw CoreError.BadRequest(
            "Manual activity signaling requires LiveConfig.manualActivityDetection = true.",
        )
    }
}

/* ---------- Media ---------- */
sealed interface MediaRequest {
    data class Image(val model: String, val prompt: String, val aspectRatio: String = "1:1", val count: Int = 1) : MediaRequest
    data class Video(val model: String, val prompt: String, val aspectRatio: String = "16:9", val imageBase64: String? = null) : MediaRequest
    data class Speech(val model: String, val text: String, val voices: List<Pair<String, String>>) : MediaRequest  // (speaker, voice)
    data class Music(val model: String, val prompt: String) : MediaRequest
}
sealed interface MediaEvent {
    data class Progress(val fraction: Float?) : MediaEvent
    data class Result(val mimeType: String, val bytes: ByteArray) : MediaEvent
}

/* ---------- Drive: skema JSON AI Studio (defensif) ---------- */
data class DriveFileMeta(val id: String, val name: String, val modifiedTimeIso: String, val mimeType: String)
data class StudioChunk(val role: String, val text: String?, val isThought: Boolean, val parts: List<Part>)
data class StudioPrompt(
    val title: String, val systemInstruction: String?, val settings: RunSettings, val model: String?,
    val chunks: List<StudioChunk>, val extraJson: String,   // field tak dikenal, WAJIB dikembalikan utuh saat tulis balik
)

/* ---------- Markdown AST (dari Rust) ---------- */
sealed interface MdInline {
    data class Text(val text: String) : MdInline
    data class Bold(val children: List<MdInline>) : MdInline
    data class Italic(val children: List<MdInline>) : MdInline
    data class Code(val text: String) : MdInline
    data class Link(val url: String, val children: List<MdInline>) : MdInline
}
sealed interface MdBlock {
    data class Heading(val level: Int, val inlines: List<MdInline>) : MdBlock
    data class Paragraph(val inlines: List<MdInline>) : MdBlock
    data class CodeBlock(val language: String?, val code: String, val closed: Boolean) : MdBlock
    data class Quote(val children: List<MdBlock>) : MdBlock
    data class ListBlock(val ordered: Boolean, val items: List<List<MdBlock>>) : MdBlock
    data class Table(val header: List<List<MdInline>>, val rows: List<List<List<MdInline>>>) : MdBlock
    data class MathBlock(val latex: String) : MdBlock
    data object Rule : MdBlock
}
interface MarkdownStream {                    // inkremental: kirim potongan, dapat snapshot blok terkini
    fun append(chunk: String): List<MdBlock>
    fun finish(): List<MdBlock>
}

/* ---------- Gateway ke inti Rust (diimplementasikan RUST di :rustbridge) ---------- */
interface CoreGateway {
    fun streamGenerate(auth: AuthContext, req: GenerateRequest): Flow<StreamEvent>   // gagal = throw CoreError
    suspend fun generate(auth: AuthContext, req: GenerateRequest): GenerateResult
    suspend fun countTokens(auth: AuthContext, req: GenerateRequest): TokenCount
    fun estimateTokensLocal(text: String): Int
    suspend fun listModels(auth: AuthContext): List<ModelInfo>
    fun uploadFile(auth: AuthContext, localPath: String, mimeType: String, displayName: String): Flow<UploadEvent>
    suspend fun liveConnect(auth: AuthContext, config: LiveConfig): LiveChannel
    fun generateMedia(auth: AuthContext, req: MediaRequest): Flow<MediaEvent>
    suspend fun driveFindStudioFolder(auth: AuthContext): String?
    suspend fun driveList(auth: AuthContext, folderId: String, pageToken: String?): Pair<List<DriveFileMeta>, String?>
    suspend fun driveReadPrompt(auth: AuthContext, fileId: String): StudioPrompt
    suspend fun driveWritePrompt(auth: AuthContext, fileId: String?, folderId: String, name: String, prompt: StudioPrompt): DriveFileMeta
    suspend fun driveRename(auth: AuthContext, fileId: String, newName: String)
    suspend fun driveDelete(auth: AuthContext, fileId: String)
    fun parsePromptJson(json: String): StudioPrompt                     // import manual
    fun serializePromptJson(prompt: StudioPrompt): String               // export manual
    fun newMarkdownStream(): MarkdownStream
    fun encrypt(masterKey: ByteArray, plain: ByteArray): ByteArray
    fun decrypt(masterKey: ByteArray, sealed: ByteArray): ByteArray
    fun sha256Hex(data: ByteArray): String
}

/* ---------- Repository (diimplementasikan PLATFORM, dikonsumsi UI) ---------- */
data class Account(val id: String, val displayName: String, val email: String, val avatarUrl: String?, val hasApiKey: Boolean, val driveLinked: Boolean, val isActive: Boolean)
enum class DriveScopeMode { FULL_DRIVE, DRIVE_FILE_ONLY }
interface AccountRepository {
    val accounts: Flow<List<Account>>
    val active: Flow<Account?>
    suspend fun signIn(hostActivity: android.app.Activity): Result<Account>     // Credential Manager (One-Tap)
    suspend fun switchTo(accountId: String)
    suspend fun signOut(accountId: String)
    suspend fun setApiKey(accountId: String, apiKey: String): Result<Unit>      // validasi lewat listModels
    suspend fun linkDrive(hostActivity: android.app.Activity, mode: DriveScopeMode): Result<Unit>
}
enum class ThemeMode { LIGHT, DARK, DUSK, PURE_OLED, SYSTEM }
data class UiPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM, val dynamicColor: Boolean = true,
    val accentId: String = "default", val reduceAnimations: Boolean = false, val wrapCode: Boolean = false,
)
interface PreferencesRepository { val ui: Flow<UiPreferences>; suspend fun update(transform: (UiPreferences) -> UiPreferences) }

data class ChatMessage(
    val id: String, val sessionId: String, val role: String, val parts: List<Part>,
    val usage: UsageInfo?, val citations: List<Citation>, val createdAtMillis: Long, val isStreaming: Boolean = false,
    /** Token submisi klien (amandemen 0006, Issue #283): diisi hanya pada pesan pengguna hasil kirim bertoken; null untuk pesan model/legacy/impor. */
    val clientSubmissionId: String? = null,
)
data class ChatSession(
    val id: String, val title: String, val model: String, val systemInstruction: String?,
    val settings: RunSettings, val tools: ToolsConfig, val updatedAtMillis: Long, val driveFileId: String?,
    /** Mode Interactions API (amandemen aditif 0001, Issue #32): true = sesi stateful di server. */
    val useInteractionsApi: Boolean = false,
)
sealed interface ChatUiEvent {                               // untuk streaming ke UI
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
    /**
     * Kirim dengan token submisi klien (amandemen 0006, Issue #283).
     * Token unik per percobaan submisi dalam satu sesi; implementasi
     * produksi WAJIB meng-override untuk mempersist token pada pesan
     * pengguna (ter-echo di riwayat/event), mengolah pengiriman ulang
     * bertoken sama secara idempoten (tanpa pesan pengguna duplikat),
     * dan mempertahankannya saat generasi dibatalkan. Badan default
     * mendelegasikan ke [send] 3-argumen demi kompatibilitas
     * implementer lama (token diabaikan).
     */
    fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String): Flow<ChatUiEvent> =
        send(sessionId, text, attachments)
    fun regenerate(sessionId: String, messageId: String): Flow<ChatUiEvent>
    suspend fun editAndRerun(sessionId: String, messageId: String, newText: String): Flow<ChatUiEvent>
    suspend fun stop(sessionId: String)
    suspend fun countTokens(sessionId: String, draft: String): TokenCount
    suspend fun saveDraft(sessionId: String, draft: String)
    suspend fun loadDraft(sessionId: String): String
    fun upload(localPath: String, mimeType: String, name: String): Flow<UploadEvent>
}
interface ModelRepository { val models: Flow<List<ModelInfo>>; suspend fun refresh() }
interface LibraryRepository {                                 // sinkron Drive "Google AI Studio"
    val syncState: Flow<String>                                // "idle" | "syncing" | "error:<pesan>"
    suspend fun sync()
    suspend fun importJson(json: String): ChatSession
    suspend fun exportJson(sessionId: String): String
}
data class PromptTemplate(
    val id: String, val title: String, val category: String, val systemInstruction: String?,
    val userPrompt: String, val settings: RunSettings,
    /** Token revisi optimistik (amandemen 0004): 0 = belum tersimpan / bawaan tanpa override; implementasi produksi menaikkannya monoton per mutasi. */
    val revision: Long = 0,
)

/** Hasil simpan kondisional atomik (amandemen 0004, Issue #245). */
sealed interface TemplateSaveResult {
    data class Saved(val template: PromptTemplate) : TemplateSaveResult
    data object Conflict : TemplateSaveResult
}

/** Hasil hapus kondisional atomik (amandemen 0004, Issue #245). */
sealed interface TemplateDeleteResult {
    data object Deleted : TemplateDeleteResult
    data object Conflict : TemplateDeleteResult
}

interface TemplateRepository {
    val templates: Flow<List<PromptTemplate>>
    suspend fun save(t: PromptTemplate)
    suspend fun delete(id: String)
    /**
     * Simpan hanya bila revisi efektif di penyimpanan masih sama dengan
     * [PromptTemplate.revision] pada [expected] (compare-and-swap atomik).
     * Badan default non-atomik demi kompatibilitas implementer lama;
     * implementasi produksi WAJIB meng-override secara atomik. Tanpa akun
     * aktif, implementasi produksi melempar IllegalStateException seperti [save].
     */
    suspend fun saveIfUnchanged(expected: PromptTemplate): TemplateSaveResult {
        save(expected)
        return TemplateSaveResult.Saved(expected)
    }
    /** Hapus hanya bila revisi efektif masih sama dengan [expected]. Lihat [saveIfUnchanged]. */
    suspend fun deleteIfUnchanged(expected: PromptTemplate): TemplateDeleteResult {
        delete(expected.id)
        return TemplateDeleteResult.Deleted
    }
}
interface LiveRepository { suspend fun start(config: LiveConfig): LiveChannel; fun micLevel(): Flow<Float>; fun bindCameraPreview(lifecycleOwner: androidx.lifecycle.LifecycleOwner, surfaceProvider: androidx.camera.core.Preview.SurfaceProvider) }
interface MediaRepository { fun generate(req: MediaRequest): Flow<MediaEvent>; suspend fun saveToGallery(mimeType: String, bytes: ByteArray, name: String): String }
data class ArtifactFile(val path: String, val language: String?, val content: String)
interface ArtifactRepository { fun artifactsOf(sessionId: String): Flow<List<ArtifactFile>>; suspend fun export(sessionId: String): String /* uri zip */; fun openInExternalBrowser(html: String) }
interface DiagnosticsRepository { suspend fun runDiagnostics(): List<Pair<String, String>> /* (pemeriksaan, hasil) */ }
interface MarkdownService { fun newStream(): MarkdownStream }

/* ---------- Paket dependensi UI ---------- */
interface UiDependencies {
    val accounts: AccountRepository; val preferences: PreferencesRepository; val chats: ChatRepository
    val models: ModelRepository; val library: LibraryRepository; val templates: TemplateRepository
    val live: LiveRepository; val media: MediaRepository; val artifacts: ArtifactRepository
    val diagnostics: DiagnosticsRepository; val markdown: MarkdownService
}
