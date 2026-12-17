package app.aistudio.mobile.rustbridge

import app.aistudio.mobile.contract.AuthContext
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.CoreGateway
import app.aistudio.mobile.contract.DriveFileMeta
import app.aistudio.mobile.contract.GenerateRequest
import app.aistudio.mobile.contract.GenerateResult
import app.aistudio.mobile.contract.LiveChannel
import app.aistudio.mobile.contract.LiveConfig
import app.aistudio.mobile.contract.MarkdownStream
import app.aistudio.mobile.contract.MediaEvent
import app.aistudio.mobile.contract.MediaRequest
import app.aistudio.mobile.contract.ModelInfo
import app.aistudio.mobile.contract.StreamEvent
import app.aistudio.mobile.contract.StudioPrompt
import app.aistudio.mobile.contract.TokenCount
import app.aistudio.mobile.contract.UploadEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.security.MessageDigest

// STUB-OWNER: rust
// Implementasi stub B.3a: semua operasi io/core melempar Internal("stub").
// Dua fungsi murni lokal (estimasi token & SHA-256) diimplementasikan sungguhan
// karena tidak membutuhkan .so dan dipakai platform untuk tugas lokal.
class StubCoreGateway : CoreGateway {

    private fun stub(): Nothing =
        throw CoreError.Internal("stub: inti Rust (libaistudio_core.so) belum tersedia — lihat docs/agents/rust")

    override fun streamGenerate(auth: AuthContext, req: GenerateRequest): Flow<StreamEvent> =
        flow { stub() }

    override suspend fun generate(auth: AuthContext, req: GenerateRequest): GenerateResult = stub()

    override suspend fun countTokens(auth: AuthContext, req: GenerateRequest): TokenCount = stub()

    override fun estimateTokensLocal(text: String): Int = (text.length + 3) / 4

    override suspend fun listModels(auth: AuthContext): List<ModelInfo> = stub()

    override fun uploadFile(
        auth: AuthContext,
        localPath: String,
        mimeType: String,
        displayName: String,
    ): Flow<UploadEvent> = flow { stub() }

    override suspend fun liveConnect(auth: AuthContext, config: LiveConfig): LiveChannel = stub()

    override fun generateMedia(auth: AuthContext, req: MediaRequest): Flow<MediaEvent> =
        flow { stub() }

    override suspend fun driveFindStudioFolder(auth: AuthContext): String? = stub()

    override suspend fun driveList(
        auth: AuthContext,
        folderId: String,
        pageToken: String?,
    ): Pair<List<DriveFileMeta>, String?> = stub()

    override suspend fun driveReadPrompt(auth: AuthContext, fileId: String): StudioPrompt = stub()

    override suspend fun driveWritePrompt(
        auth: AuthContext,
        fileId: String?,
        folderId: String,
        name: String,
        prompt: StudioPrompt,
    ): DriveFileMeta = stub()

    override suspend fun driveRename(auth: AuthContext, fileId: String, newName: String) = stub()

    override suspend fun driveDelete(auth: AuthContext, fileId: String) = stub()

    override fun parsePromptJson(json: String): StudioPrompt = stub()

    override fun serializePromptJson(prompt: StudioPrompt): String = stub()

    override fun newMarkdownStream(): MarkdownStream = stub()

    override fun encrypt(masterKey: ByteArray, plain: ByteArray): ByteArray = stub()

    override fun decrypt(masterKey: ByteArray, sealed: ByteArray): ByteArray = stub()

    override fun sha256Hex(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
