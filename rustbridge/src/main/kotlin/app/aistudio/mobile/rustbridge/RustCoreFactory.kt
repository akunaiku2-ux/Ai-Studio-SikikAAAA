// STUB-OWNER: rust
package app.aistudio.mobile.rustbridge

import android.content.Context
import app.aistudio.mobile.contract.*
import kotlinx.coroutines.flow.Flow

object RustCoreFactory {
    fun create(context: Context): CoreGateway = StubCoreGateway
}

private object StubCoreGateway : CoreGateway {
    private fun fail(): Nothing = throw CoreError.Internal("stub")
    override fun streamGenerate(auth: AuthContext, req: GenerateRequest): Flow<StreamEvent> = fail()
    override suspend fun generate(auth: AuthContext, req: GenerateRequest): GenerateResult = fail()
    override suspend fun countTokens(auth: AuthContext, req: GenerateRequest): TokenCount = fail()
    override fun estimateTokensLocal(text: String): Int = fail()
    override suspend fun listModels(auth: AuthContext): List<ModelInfo> = fail()
    override fun uploadFile(auth: AuthContext, localPath: String, mimeType: String, displayName: String): Flow<UploadEvent> = fail()
    override suspend fun liveConnect(auth: AuthContext, config: LiveConfig): LiveChannel = fail()
    override fun generateMedia(auth: AuthContext, req: MediaRequest): Flow<MediaEvent> = fail()
    override suspend fun driveFindStudioFolder(auth: AuthContext): String? = fail()
    override suspend fun driveList(auth: AuthContext, folderId: String, pageToken: String?): Pair<List<DriveFileMeta>, String?> = fail()
    override suspend fun driveReadPrompt(auth: AuthContext, fileId: String): StudioPrompt = fail()
    override suspend fun driveWritePrompt(auth: AuthContext, fileId: String?, folderId: String, name: String, prompt: StudioPrompt): DriveFileMeta = fail()
    override suspend fun driveRename(auth: AuthContext, fileId: String, newName: String) = fail()
    override suspend fun driveDelete(auth: AuthContext, fileId: String) = fail()
    override fun parsePromptJson(json: String): StudioPrompt = fail()
    override fun serializePromptJson(prompt: StudioPrompt): String = fail()
    override fun newMarkdownStream(): MarkdownStream = fail()
    override fun encrypt(masterKey: ByteArray, plain: ByteArray): ByteArray = fail()
    override fun decrypt(masterKey: ByteArray, sealed: ByteArray): ByteArray = fail()
    override fun sha256Hex(data: ByteArray): String = fail()
}
