package app.aistudio.mobile

import app.aistudio.mobile.contract.AuthContext
import app.aistudio.mobile.contract.Branding
import app.aistudio.mobile.contract.Citation
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.CoreGateway
import app.aistudio.mobile.contract.CostEstimate
import app.aistudio.mobile.contract.DriveFileMeta
import app.aistudio.mobile.contract.GenerateRequest
import app.aistudio.mobile.contract.LiveCallbacks
import app.aistudio.mobile.contract.LiveSessionHandle
import app.aistudio.mobile.contract.MimePart
import app.aistudio.mobile.contract.ModelInfo
import app.aistudio.mobile.contract.StreamEvent
import app.aistudio.mobile.contract.StudioPrompt
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * CoreGateway palsu minimal untuk tes graf Hilt :app (C.7). Disediakan lewat
 * `@BindValue` agar graf nyata (AppModule + PlatformFactory) teruji tanpa
 * Rust sungguhan. Live tidak dipakai tes ini.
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

    override suspend fun listModels(auth: AuthContext): List<ModelInfo> = modelsResult

    override fun streamGenerate(auth: AuthContext, req: GenerateRequest): Flow<StreamEvent> =
        emptyFlow()

    override suspend fun countTokens(auth: AuthContext, model: String, parts: List<MimePart>): Int = 0

    override suspend fun estimateCost(
        auth: AuthContext,
        model: String,
        inputTokenEstimate: Int,
    ): CostEstimate = CostEstimate(0, 0, "USD")

    override suspend fun validateKey(auth: AuthContext): Boolean = true

    override suspend fun generateImage(
        auth: AuthContext,
        model: String,
        prompt: String,
        aspectRatio: String?,
    ): ByteArray = ByteArray(0)

    override suspend fun generateVideo(
        auth: AuthContext,
        model: String,
        prompt: String,
        aspectRatio: String?,
    ): ByteArray = ByteArray(0)

    override suspend fun searchGrounding(
        auth: AuthContext,
        model: String,
        query: String,
        useDynamicRetrieval: Boolean,
    ): Pair<String, List<Citation>> = "" to emptyList()

    override fun openLiveSession(auth: AuthContext, model: String, cb: LiveCallbacks): LiveSessionHandle =
        throw CoreError.Internal("Live tidak dipakai di tes graf Hilt")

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

    override suspend fun driveDelete(auth: AuthContext, fileId: String) = Unit

    override suspend fun driveExport(auth: AuthContext, fileId: String): ByteArray = ByteArray(0)

    override suspend fun branding(auth: AuthContext): Branding =
        Branding(projectId = "tes-hilt", displayName = "Tes Hilt")
}
