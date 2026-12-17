package app.aistudio.mobile.rustbridge

import android.content.Context
import app.aistudio.mobile.contract.*
import kotlinx.coroutines.flow.Flow

// STUB-OWNER: rust
object RustCoreFactory {
    fun create(context: Context): CoreGateway = UnavailableCore
}

private object UnavailableCore : CoreGateway {
    private fun unavailable(): Nothing = throw CoreError.Internal("stub")
    override fun streamGenerate(auth: AuthContext, req: GenerateRequest): Flow<StreamEvent> = unavailable()
    override suspend fun generate(auth: AuthContext, req: GenerateRequest): GenerateResult = unavailable()
    override suspend fun countTokens(auth: AuthContext, req: GenerateRequest): TokenCount = unavailable()
    override fun estimateTokensLocal(text: String): Int = unavailable()
    override suspend fun listModels(auth: AuthContext): List<ModelInfo> = unavailable()
    override fun uploadFile(auth: AuthContext, localPath: String, mimeType: String, displayName: String): Flow<UploadEvent> = unavailable()
    override suspend fun liveConnect(auth: AuthContext, config: LiveConfig): LiveChannel = unavailable()
    override fun generateMedia(auth: AuthContext, req: MediaRequest): Flow<MediaEvent> = unavailable()
    override suspend fun driveFindStudioFolder(auth: AuthContext): String? = unavailable()
    override suspend fun driveList(auth: AuthContext, folderId: String, pageToken: String?): Pair<List<DriveFileMeta>, String?> = unavailable()
    override suspend fun driveReadPrompt(auth: AuthContext, fileId: String): StudioPrompt = unavailable()
    override suspend fun driveWritePrompt(auth: AuthContext, fileId: String?, folderId: String, name: String, prompt: StudioPrompt): DriveFileMeta = unavailable()
    override suspend fun driveRename(auth: AuthContext, fileId: String, newName: String) = unavailable()
    override suspend fun driveDelete(auth: AuthContext, fileId: String) = unavailable()
    override fun parsePromptJson(json: String): StudioPrompt                   = unavailable()
    override fun serializePromptJson(prompt: StudioPrompt): String             = unavailable()
    override fun newMarkdownStream(): MarkdownStream = unavailable()
    override fun encrypt(masterKey: ByteArray, plain: ByteArray): ByteArray = unavailable()
    override fun decrypt(masterKey: ByteArray, sealed: ByteArray): ByteArray = unavailable()
    override fun sha256Hex(data: ByteArray): String = unavailable()
}
