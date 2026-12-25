package app.aistudio.mobile.rustbridge

import java.util.concurrent.atomic.AtomicBoolean
import uniffi.aistudio_core.CoreException
import uniffi.aistudio_core.FfiAuthContext
import uniffi.aistudio_core.FfiCoreBridge
import uniffi.aistudio_core.FfiDriveFileMeta
import uniffi.aistudio_core.FfiDriveListPage
import uniffi.aistudio_core.FfiGenerateRequest
import uniffi.aistudio_core.FfiGenerateResult
import uniffi.aistudio_core.FfiLiveChannel
import uniffi.aistudio_core.FfiLiveConfig
import uniffi.aistudio_core.FfiLiveEvent
import uniffi.aistudio_core.FfiLiveListener
import uniffi.aistudio_core.FfiMarkdownStream
import uniffi.aistudio_core.FfiMdBlock
import uniffi.aistudio_core.FfiMediaEvent
import uniffi.aistudio_core.FfiMediaListener
import uniffi.aistudio_core.FfiMediaRequest
import uniffi.aistudio_core.FfiModelInfo
import uniffi.aistudio_core.FfiStreamEvent
import uniffi.aistudio_core.FfiStreamListener
import uniffi.aistudio_core.FfiStudioPrompt
import uniffi.aistudio_core.FfiTaskHandle
import uniffi.aistudio_core.FfiTokenCount
import uniffi.aistudio_core.FfiUploadEvent
import uniffi.aistudio_core.FfiUploadListener

internal interface TaskCanceller {
    fun cancel()
}

internal interface NativeMarkdownStream {
    fun append(chunk: String): List<FfiMdBlock>
    fun finish(): List<FfiMdBlock>
}

internal interface NativeLiveChannel {
    suspend fun sendAudio(pcm16k: ByteArray)
    suspend fun sendVideoFrame(jpeg: ByteArray)
    suspend fun sendText(text: String)
    suspend fun close()
    val supportsManualActivity: Boolean get() = false
    suspend fun beginActivity() {
        throw CoreException.BadRequest(
            "Manual activity signaling requires LiveConfig.manualActivityDetection = true.",
        )
    }
    suspend fun endActivity() {
        throw CoreException.BadRequest(
            "Manual activity signaling requires LiveConfig.manualActivityDetection = true.",
        )
    }
}

internal interface NativeBridge {
    fun startStreamGenerate(
        auth: FfiAuthContext,
        req: FfiGenerateRequest,
        onEvent: (FfiStreamEvent) -> Unit,
        onError: (CoreException) -> Unit,
        onComplete: () -> Unit,
    ): TaskCanceller

    suspend fun generate(auth: FfiAuthContext, req: FfiGenerateRequest): FfiGenerateResult
    suspend fun countTokens(auth: FfiAuthContext, req: FfiGenerateRequest): FfiTokenCount
    fun estimateTokensLocal(text: String): Int
    suspend fun listModels(auth: FfiAuthContext): List<FfiModelInfo>

    fun startUploadFile(
        auth: FfiAuthContext,
        localPath: String,
        mimeType: String,
        displayName: String,
        onEvent: (FfiUploadEvent) -> Unit,
        onError: (CoreException) -> Unit,
        onComplete: () -> Unit,
    ): TaskCanceller

    suspend fun liveConnect(
        auth: FfiAuthContext,
        config: FfiLiveConfig,
        onEvent: (FfiLiveEvent) -> Unit,
        onClosed: () -> Unit,
    ): NativeLiveChannel

    fun startGenerateMedia(
        auth: FfiAuthContext,
        req: FfiMediaRequest,
        onEvent: (FfiMediaEvent) -> Unit,
        onError: (CoreException) -> Unit,
        onComplete: () -> Unit,
    ): TaskCanceller

    suspend fun driveFindStudioFolder(auth: FfiAuthContext): String?
    suspend fun driveList(auth: FfiAuthContext, folderId: String, pageToken: String?): FfiDriveListPage
    suspend fun driveReadPrompt(auth: FfiAuthContext, fileId: String): FfiStudioPrompt
    suspend fun driveWritePrompt(
        auth: FfiAuthContext,
        fileId: String?,
        folderId: String,
        name: String,
        prompt: FfiStudioPrompt,
    ): FfiDriveFileMeta
    suspend fun driveRename(auth: FfiAuthContext, fileId: String, newName: String)
    suspend fun driveDelete(auth: FfiAuthContext, fileId: String)

    fun parsePromptJson(json: String): FfiStudioPrompt
    fun serializePromptJson(prompt: FfiStudioPrompt): String
    fun newMarkdownStream(): NativeMarkdownStream
    fun encrypt(masterKey: ByteArray, plain: ByteArray): ByteArray
    fun decrypt(masterKey: ByteArray, sealed: ByteArray): ByteArray
    fun sha256Hex(data: ByteArray): String
}

internal class UniffiNativeBridge(private val inner: FfiCoreBridge) : NativeBridge {
    private fun FfiTaskHandle.asCanceller(): TaskCanceller = object : TaskCanceller {
        private val closed = AtomicBoolean(false)

        override fun cancel() {
            if (closed.compareAndSet(false, true)) {
                try {
                    this@asCanceller.cancel()
                } finally {
                    this@asCanceller.close()
                }
            }
        }
    }

    override fun startStreamGenerate(
        auth: FfiAuthContext,
        req: FfiGenerateRequest,
        onEvent: (FfiStreamEvent) -> Unit,
        onError: (CoreException) -> Unit,
        onComplete: () -> Unit,
    ): TaskCanceller = inner.startStreamGenerate(
        auth,
        req,
        object : FfiStreamListener {
            override fun onEvent(event: FfiStreamEvent) = onEvent(event)
            override fun onError(error: CoreException) = onError(error)
            override fun onComplete() = onComplete()
        },
    ).asCanceller()

    override suspend fun generate(auth: FfiAuthContext, req: FfiGenerateRequest): FfiGenerateResult =
        inner.generate(auth, req)

    override suspend fun countTokens(auth: FfiAuthContext, req: FfiGenerateRequest): FfiTokenCount =
        inner.countTokens(auth, req)

    override fun estimateTokensLocal(text: String): Int = inner.estimateTokensLocal(text)

    override suspend fun listModels(auth: FfiAuthContext): List<FfiModelInfo> =
        inner.listModels(auth)

    override fun startUploadFile(
        auth: FfiAuthContext,
        localPath: String,
        mimeType: String,
        displayName: String,
        onEvent: (FfiUploadEvent) -> Unit,
        onError: (CoreException) -> Unit,
        onComplete: () -> Unit,
    ): TaskCanceller = inner.startUploadFile(
        auth,
        localPath,
        mimeType,
        displayName,
        object : FfiUploadListener {
            override fun onEvent(event: FfiUploadEvent) = onEvent(event)
            override fun onError(error: CoreException) = onError(error)
            override fun onComplete() = onComplete()
        },
    ).asCanceller()

    override suspend fun liveConnect(
        auth: FfiAuthContext,
        config: FfiLiveConfig,
        onEvent: (FfiLiveEvent) -> Unit,
        onClosed: () -> Unit,
    ): NativeLiveChannel {
        val ch: FfiLiveChannel = inner.liveConnect(
            auth,
            config,
            object : FfiLiveListener {
                override fun onEvent(event: FfiLiveEvent) = onEvent(event)
                override fun onClosed() = onClosed()
            },
        )
        val manualActivity = ch.supportsManualActivity()
        return object : NativeLiveChannel {
            private val closed = AtomicBoolean(false)

            override val supportsManualActivity: Boolean = manualActivity

            override suspend fun sendAudio(pcm16k: ByteArray) =
                guardLiveSend(closed) { ch.sendAudio(pcm16k) }

            override suspend fun sendVideoFrame(jpeg: ByteArray) =
                guardLiveSend(closed) { ch.sendVideoFrame(jpeg) }

            override suspend fun sendText(text: String) =
                guardLiveSend(closed) { ch.sendText(text) }

            override suspend fun beginActivity() =
                guardLiveSend(closed) { ch.beginActivity() }

            override suspend fun endActivity() =
                guardLiveSend(closed) { ch.endActivity() }

            override suspend fun close() {
                if (closed.compareAndSet(false, true)) {
                    try {
                        ch.closeSession()
                    } finally {
                        ch.close()
                    }
                }
            }
        }
    }

    override fun startGenerateMedia(
        auth: FfiAuthContext,
        req: FfiMediaRequest,
        onEvent: (FfiMediaEvent) -> Unit,
        onError: (CoreException) -> Unit,
        onComplete: () -> Unit,
    ): TaskCanceller = inner.startGenerateMedia(
        auth,
        req,
        object : FfiMediaListener {
            override fun onEvent(event: FfiMediaEvent) = onEvent(event)
            override fun onError(error: CoreException) = onError(error)
            override fun onComplete() = onComplete()
        },
    ).asCanceller()

    override suspend fun driveFindStudioFolder(auth: FfiAuthContext): String? =
        inner.driveFindStudioFolder(auth)

    override suspend fun driveList(
        auth: FfiAuthContext,
        folderId: String,
        pageToken: String?,
    ): FfiDriveListPage = inner.driveList(auth, folderId, pageToken)

    override suspend fun driveReadPrompt(auth: FfiAuthContext, fileId: String): FfiStudioPrompt =
        inner.driveReadPrompt(auth, fileId)

    override suspend fun driveWritePrompt(
        auth: FfiAuthContext,
        fileId: String?,
        folderId: String,
        name: String,
        prompt: FfiStudioPrompt,
    ): FfiDriveFileMeta = inner.driveWritePrompt(auth, fileId, folderId, name, prompt)

    override suspend fun driveRename(auth: FfiAuthContext, fileId: String, newName: String) =
        inner.driveRename(auth, fileId, newName)

    override suspend fun driveDelete(auth: FfiAuthContext, fileId: String) =
        inner.driveDelete(auth, fileId)

    override fun parsePromptJson(json: String): FfiStudioPrompt = inner.parsePromptJson(json)

    override fun serializePromptJson(prompt: FfiStudioPrompt): String =
        inner.serializePromptJson(prompt)

    override fun newMarkdownStream(): NativeMarkdownStream {
        val stream: FfiMarkdownStream = inner.newMarkdownStream()
        return object : NativeMarkdownStream {
            override fun append(chunk: String): List<FfiMdBlock> = stream.append(chunk)
            override fun finish(): List<FfiMdBlock> = stream.finish()
        }
    }

    override fun encrypt(masterKey: ByteArray, plain: ByteArray): ByteArray =
        inner.encrypt(masterKey, plain)

    override fun decrypt(masterKey: ByteArray, sealed: ByteArray): ByteArray =
        inner.decrypt(masterKey, sealed)

    override fun sha256Hex(data: ByteArray): String = inner.sha256Hex(data)
}

internal inline fun guardLiveSend(closed: AtomicBoolean, block: () -> Unit) {
    if (closed.get()) throw CoreException.Network("live session is closed")
    try {
        block()
    } catch (e: IllegalStateException) {
        if (closed.get()) throw CoreException.Network("live session is closed")
        throw e
    }
}
