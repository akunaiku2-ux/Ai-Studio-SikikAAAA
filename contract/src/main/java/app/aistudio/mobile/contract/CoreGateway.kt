package app.aistudio.mobile.contract

import kotlinx.coroutines.flow.Flow

/* ---------- Gateway ke inti Rust (diimplementasikan RUST di :rustbridge) ---------- */
interface CoreGateway {
    fun streamGenerate(auth: AuthContext, req: GenerateRequest): Flow<StreamEvent> // gagal = throw CoreError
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
    suspend fun driveWritePrompt(
        auth: AuthContext,
        fileId: String?,
        folderId: String,
        name: String,
        prompt: StudioPrompt,
    ): DriveFileMeta
    suspend fun driveRename(auth: AuthContext, fileId: String, newName: String)
    suspend fun driveDelete(auth: AuthContext, fileId: String)
    fun parsePromptJson(json: String): StudioPrompt // import manual
    fun serializePromptJson(prompt: StudioPrompt): String // export manual
    fun newMarkdownStream(): MarkdownStream
    fun encrypt(masterKey: ByteArray, plain: ByteArray): ByteArray
    fun decrypt(masterKey: ByteArray, sealed: ByteArray): ByteArray
    fun sha256Hex(data: ByteArray): String
}
