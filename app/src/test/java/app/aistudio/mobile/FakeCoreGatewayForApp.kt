package app.aistudio.mobile

import app.aistudio.mobile.contract.AuthContext
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.CoreGateway
import app.aistudio.mobile.contract.DriveFileMeta
import app.aistudio.mobile.contract.GenerateRequest
import app.aistudio.mobile.contract.GenerateResult
import app.aistudio.mobile.contract.LiveChannel
import app.aistudio.mobile.contract.LiveConfig
import app.aistudio.mobile.contract.MarkdownStream
import app.aistudio.mobile.contract.MdBlock
import app.aistudio.mobile.contract.MediaEvent
import app.aistudio.mobile.contract.MediaRequest
import app.aistudio.mobile.contract.ModelInfo
import app.aistudio.mobile.contract.StreamEvent
import app.aistudio.mobile.contract.StudioPrompt
import app.aistudio.mobile.contract.TokenCount
import app.aistudio.mobile.contract.UploadEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * CoreGateway palsu minimal untuk tes graf Hilt :app (C.7). Disediakan lewat
 * `@BindValue` agar graf nyata (AppModule + PlatformFactory) teruji tanpa
 * Rust sungguhan. Signature sesuai interface CoreGateway di :contract.
 */
class FakeCoreGatewayForApp : CoreGateway {

    var modelsResult: List<ModelInfo> = listOf(
        ModelInfo(
            id = "fake-model",
            displayName = "Model Palsu",
            description = "Model untuk tes graf Hilt",
            inputTokenLimit = 128_000,
            outputTokenLimit = 8_192,
            supportsThinking = false,
            supportsMultimodal = false,
            isMedia = false,
            isFast = true,
        ),
    )

    override fun streamGenerate(auth: AuthContext, req: GenerateRequest): Flow<StreamEvent> =
        emptyFlow()

    override suspend fun generate(auth: AuthContext, req: GenerateRequest): GenerateResult =
        GenerateResult(contents = emptyList(), usage = null, citations = emptyList(), interactionId = null)

    override suspend fun countTokens(auth: AuthContext, req: GenerateRequest): TokenCount =
        TokenCount(totalTokens = 0)

    override fun estimateTokensLocal(text: String): Int = 0

    override suspend fun listModels(auth: AuthContext): List<ModelInfo> = modelsResult

    override fun uploadFile(
        auth: AuthContext,
        localPath: String,
        mimeType: String,
        displayName: String,
    ): Flow<UploadEvent> = emptyFlow()

    override suspend fun liveConnect(auth: AuthContext, config: LiveConfig): LiveChannel =
        throw CoreError.Internal("Live tidak dipakai di tes graf Hilt")

    override fun generateMedia(auth: AuthContext, req: MediaRequest): Flow<MediaEvent> =
        emptyFlow()

    override suspend fun driveFindStudioFolder(auth: AuthContext): String? = "fake-folder"

    override suspend fun driveList(
        auth: AuthContext,
        folderId: String,
        pageToken: String?,
    ): Pair<List<DriveFileMeta>, String?> = emptyList<DriveFileMeta>() to null

    override suspend fun driveReadPrompt(auth: AuthContext, fileId: String): StudioPrompt =
        throw CoreError.Internal("tidak dipakai di tes graf Hilt")

    override suspend fun driveWritePrompt(
        auth: AuthContext,
        fileId: String?,
        folderId: String,
        name: String,
        prompt: StudioPrompt,
    ): DriveFileMeta = DriveFileMeta("fake-file", name, "2026-01-01T00:00:00Z", "application/json")

    override suspend fun driveRename(auth: AuthContext, fileId: String, newName: String) = Unit

    override suspend fun driveDelete(auth: AuthContext, fileId: String) = Unit

    override fun parsePromptJson(json: String): StudioPrompt =
        throw CoreError.Internal("tidak dipakai di tes graf Hilt")

    override fun serializePromptJson(prompt: StudioPrompt): String = "{}"

    override fun newMarkdownStream(): MarkdownStream = object : MarkdownStream {
        override fun append(chunk: String): List<MdBlock> = emptyList()
        override fun finish(): List<MdBlock> = emptyList()
    }

    override fun encrypt(masterKey: ByteArray, plain: ByteArray): ByteArray = plain

    override fun decrypt(masterKey: ByteArray, sealed: ByteArray): ByteArray = sealed

    override fun sha256Hex(data: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(data)
            .joinToString("") { "%02x".format(it) }
}
