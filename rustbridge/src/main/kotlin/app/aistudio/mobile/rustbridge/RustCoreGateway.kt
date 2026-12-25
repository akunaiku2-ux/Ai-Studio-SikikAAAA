package app.aistudio.mobile.rustbridge

import app.aistudio.mobile.contract.AuthContext
import app.aistudio.mobile.contract.CoreGateway
import app.aistudio.mobile.contract.DriveFileMeta
import app.aistudio.mobile.contract.GenerateRequest
import app.aistudio.mobile.contract.GenerateResult
import app.aistudio.mobile.contract.LiveChannel
import app.aistudio.mobile.contract.LiveConfig
import app.aistudio.mobile.contract.LiveEvent
import app.aistudio.mobile.contract.MarkdownStream
import app.aistudio.mobile.contract.MdBlock
import app.aistudio.mobile.contract.MediaEvent
import app.aistudio.mobile.contract.MediaRequest
import app.aistudio.mobile.contract.ModelInfo
import app.aistudio.mobile.contract.StreamEvent
import app.aistudio.mobile.contract.StudioPrompt
import app.aistudio.mobile.contract.TokenCount
import app.aistudio.mobile.contract.UploadEvent
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.withContext

internal class RustCoreGateway(private val bridge: NativeBridge) : CoreGateway {

    /**
     * Streams generation events over a Kotlin [Flow].
     *
     * Collector-initiated cancellation cancels the native Rust task via [awaitClose] and propagates
     * [kotlinx.coroutines.CancellationException] per Kotlin structured concurrency (so operators
     * such as `take(n)` behave correctly; callers retain their own `partialText` buffer). Server-
     * or native-side cancellation before the channel closes terminates the flow with
     * [app.aistudio.mobile.contract.CoreError.Cancelled] carrying `partialText` (see ADR-032).
     */
    override fun streamGenerate(auth: AuthContext, req: GenerateRequest): Flow<StreamEvent> =
        callbackFlow {
            val handle = try {
                mapErrors {
                    bridge.startStreamGenerate(
                        auth = auth.toFfi(),
                        req = req.toFfi(),
                        onEvent = { ev -> trySend(ev.toContract()) },
                        onError = { err -> close(err.toContract()) },
                        onComplete = { close() },
                    )
                }
            } catch (t: Throwable) {
                close(t)
                return@callbackFlow
            }
            awaitClose { handle.cancel() }
        }.buffer(Channel.UNLIMITED)

    override suspend fun generate(auth: AuthContext, req: GenerateRequest): GenerateResult =
        mapErrors { bridge.generate(auth.toFfi(), req.toFfi()).toContract() }

    override suspend fun countTokens(auth: AuthContext, req: GenerateRequest): TokenCount =
        mapErrors { bridge.countTokens(auth.toFfi(), req.toFfi()).toContract() }

    override fun estimateTokensLocal(text: String): Int =
        mapErrors { bridge.estimateTokensLocal(text) }

    override suspend fun listModels(auth: AuthContext): List<ModelInfo> =
        mapErrors { bridge.listModels(auth.toFfi()).map { it.toContract() } }

    override fun uploadFile(
        auth: AuthContext,
        localPath: String,
        mimeType: String,
        displayName: String,
    ): Flow<UploadEvent> = callbackFlow {
        val handle = try {
            mapErrors {
                bridge.startUploadFile(
                    auth = auth.toFfi(),
                    localPath = localPath,
                    mimeType = mimeType,
                    displayName = displayName,
                    onEvent = { ev -> trySend(ev.toContract()) },
                    onError = { err -> close(err.toContract()) },
                    onComplete = { close() },
                )
            }
        } catch (t: Throwable) {
            close(t)
            return@callbackFlow
        }
        awaitClose { handle.cancel() }
    }.buffer(Channel.UNLIMITED)

    override suspend fun liveConnect(auth: AuthContext, config: LiveConfig): LiveChannel {
        val lock = Any()
        val pending = ArrayDeque<LiveEvent>()
        var subscribed = false
        var closed = false
        val shared = MutableSharedFlow<LiveEvent?>(
            replay = 0,
            extraBufferCapacity = LIVE_EVENT_BUFFER,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
        fun markClosed() {
            synchronized(lock) {
                if (!closed) {
                    closed = true
                    if (subscribed) {
                        shared.tryEmit(null)
                    }
                }
            }
        }
        val native = mapErrors {
            bridge.liveConnect(
                auth = auth.toFfi(),
                config = config.toFfi(),
                onEvent = { ev ->
                    val mapped = ev.toContract()
                    synchronized(lock) {
                        if (!closed) {
                            if (subscribed) {
                                shared.tryEmit(mapped)
                            } else {
                                if (pending.size >= LIVE_EVENT_BUFFER) {
                                    pending.removeFirst()
                                }
                                pending.addLast(mapped)
                            }
                        }
                    }
                },
                onClosed = { markClosed() },
            )
        }
        return object : LiveChannel {
            override val events: Flow<LiveEvent> = shared
                .onSubscription {
                    val (drained, alreadyClosed) = synchronized(lock) {
                        subscribed = true
                        val items = if (pending.isEmpty()) {
                            emptyList()
                        } else {
                            pending.toList().also { pending.clear() }
                        }
                        items to closed
                    }
                    for (event in drained) {
                        emit(event)
                    }
                    if (alreadyClosed) {
                        emit(null)
                    }
                }
                .transformWhile { event ->
                    if (event == null) {
                        false
                    } else {
                        emit(event)
                        true
                    }
                }

            override suspend fun sendAudio(pcm16k: ByteArray) =
                mapErrors { native.sendAudio(pcm16k) }

            override suspend fun sendVideoFrame(jpeg: ByteArray) =
                mapErrors { native.sendVideoFrame(jpeg) }

            override suspend fun sendText(text: String) =
                mapErrors { native.sendText(text) }

            override val supportsManualActivity: Boolean
                get() = native.supportsManualActivity

            override suspend fun beginActivity() =
                mapErrors { native.beginActivity() }

            override suspend fun endActivity() =
                mapErrors { native.endActivity() }

            override suspend fun close() = withContext(NonCancellable) {
                try {
                    mapErrors { native.close() }
                } finally {
                    markClosed()
                }
            }
        }
    }

    override fun generateMedia(auth: AuthContext, req: MediaRequest): Flow<MediaEvent> =
        callbackFlow {
            val handle = try {
                mapErrors {
                    bridge.startGenerateMedia(
                        auth = auth.toFfi(),
                        req = req.toFfi(),
                        onEvent = { ev -> trySend(ev.toContract()) },
                        onError = { err -> close(err.toContract()) },
                        onComplete = { close() },
                    )
                }
            } catch (t: Throwable) {
                close(t)
                return@callbackFlow
            }
            awaitClose { handle.cancel() }
        }.buffer(Channel.UNLIMITED)

    override suspend fun driveFindStudioFolder(auth: AuthContext): String? =
        mapErrors { bridge.driveFindStudioFolder(auth.toFfi()) }

    override suspend fun driveList(
        auth: AuthContext,
        folderId: String,
        pageToken: String?,
    ): Pair<List<DriveFileMeta>, String?> = mapErrors {
        val page = bridge.driveList(auth.toFfi(), folderId, pageToken)
        page.files.map { it.toContract() } to page.nextPageToken
    }

    override suspend fun driveReadPrompt(auth: AuthContext, fileId: String): StudioPrompt =
        mapErrors { bridge.driveReadPrompt(auth.toFfi(), fileId).toContract() }

    override suspend fun driveWritePrompt(
        auth: AuthContext,
        fileId: String?,
        folderId: String,
        name: String,
        prompt: StudioPrompt,
    ): DriveFileMeta = mapErrors {
        bridge.driveWritePrompt(auth.toFfi(), fileId, folderId, name, prompt.toFfi()).toContract()
    }

    override suspend fun driveRename(auth: AuthContext, fileId: String, newName: String) =
        mapErrors { bridge.driveRename(auth.toFfi(), fileId, newName) }

    override suspend fun driveDelete(auth: AuthContext, fileId: String) =
        mapErrors { bridge.driveDelete(auth.toFfi(), fileId) }

    override fun parsePromptJson(json: String): StudioPrompt =
        mapErrors { bridge.parsePromptJson(json).toContract() }

    override fun serializePromptJson(prompt: StudioPrompt): String =
        mapErrors { bridge.serializePromptJson(prompt.toFfi()) }

    override fun newMarkdownStream(): MarkdownStream = mapErrors {
        val native = bridge.newMarkdownStream()
        object : MarkdownStream {
            override fun append(chunk: String): List<MdBlock> =
                mapErrors { native.append(chunk).map { it.toContract() } }

            override fun finish(): List<MdBlock> =
                mapErrors { native.finish().map { it.toContract() } }
        }
    }

    override fun encrypt(masterKey: ByteArray, plain: ByteArray): ByteArray =
        mapErrors { bridge.encrypt(masterKey, plain) }

    override fun decrypt(masterKey: ByteArray, sealed: ByteArray): ByteArray =
        mapErrors { bridge.decrypt(masterKey, sealed) }

    override fun sha256Hex(data: ByteArray): String =
        mapErrors { bridge.sha256Hex(data) }

    private companion object {
        private const val LIVE_EVENT_BUFFER = 256
    }
}
