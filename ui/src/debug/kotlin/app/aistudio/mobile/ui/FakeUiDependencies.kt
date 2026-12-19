package app.aistudio.mobile.ui

import android.app.Activity
import android.content.Context
import androidx.camera.core.Preview
import androidx.lifecycle.LifecycleOwner
import app.aistudio.mobile.contract.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

internal class FakeUiDependencies(
    scenario: CatalogScenario,
    private val context: Context? = null,
    includeBuiltins: Boolean = true,
) : UiDependencies {
    private val activeId = MutableStateFlow<String?>(if (scenario == CatalogScenario.EMPTY) null else "primary")
    private val accountList = MutableStateFlow(demoAccounts())
    override val accounts = object : AccountRepository {
        override val accounts = combine(accountList, activeId) { list, id -> list.map { it.copy(isActive = it.id == id) } }
        override val active = accounts.map { list -> list.firstOrNull { it.isActive } }
        override suspend fun switchTo(accountId: String) {
            if (accountList.value.none { it.id == accountId }) throw CoreError.BadRequest("Unknown demo account")
            activeId.value = accountId
        }
        override suspend fun signIn(hostActivity: Activity): Result<Account> {
            if (accountList.value.isEmpty()) accountList.value = demoAccounts()
            val first = accountList.value.first()
            switchTo(first.id)
            return Result.success(first.copy(isActive = true))
        }
        override suspend fun signOut(accountId: String) {
            chats.clearAccount(accountId)
            templates.clearAccount(accountId)
            accountList.update { list -> list.filterNot { it.id == accountId } }
            if (activeId.value == accountId) activeId.value = accountList.value.firstOrNull()?.id
        }
        override suspend fun setApiKey(accountId: String, apiKey: String): Result<Unit> {
            if (apiKey.isBlank() || accountList.value.none { it.id == accountId }) {
                return Result.failure(CoreError.BadRequest("Demo key empty or unknown account"))
            }
            accountList.update { list -> list.map { if (it.id == accountId) it.copy(hasApiKey = true) else it } }
            return Result.success(Unit)
        }
        override suspend fun linkDrive(hostActivity: Activity, mode: DriveScopeMode): Result<Unit> {
            val id = activeId.value ?: return Result.failure(CoreError.Unauthorized("No demo account"))
            accountList.update { list -> list.map { if (it.id == id) it.copy(driveLinked = true) else it } }
            return Result.success(Unit)
        }
    }
    override val preferences = object : PreferencesRepository {
        override val ui = MutableStateFlow(UiPreferences(dynamicColor = false))
        override suspend fun update(transform: (UiPreferences) -> UiPreferences) { ui.update(transform) }
    }
    override val chats = FakeChatRepository(activeId, scenario)
    override val models = object : ModelRepository {
        // A signed-out catalog must not keep exposing the previous account's model list.
        // Both demo accounts use the same fixed fixtures; this is not a per-account cache.
        override val models: Flow<List<ModelInfo>> = activeId.map { id ->
            if (id == null) emptyList() else demoModels
        }.distinctUntilChanged()
        override suspend fun refresh() {
            // The fixtures are already available offline; refreshing while signed out is a no-op.
        }
    }
    override val templates = FakeTemplateRepository(activeId, if (includeBuiltins) catalogBuiltinTemplates() else emptyList())
    override val library = object : LibraryRepository {
        override val syncState = MutableStateFlow("idle")
        private val mutex = Mutex()
        override suspend fun sync() = mutex.withLock {
            syncState.value = "syncing"
            try {
                if (activeId.value == null) throw CoreError.Unauthorized("No demo account")
                delay(if (scenario == CatalogScenario.SLOW) 1100 else 250)
                if (scenario == CatalogScenario.FAILURE) throw CoreError.Network("Demo offline")
                syncState.value = "idle"
            } catch (cancelled: CancellationException) {
                syncState.value = "idle"
                throw cancelled
            } catch (error: Exception) {
                syncState.value = "error:demo"
                throw error
            }
        }
        override suspend fun importJson(json: String): ChatSession {
            if (scenario == CatalogScenario.FAILURE) throw CoreError.Network("Demo offline")
            return chats.importDemoPrompt(parseCatalogTextPrompt(json))
        }
        override suspend fun exportJson(sessionId: String): String {
            if (scenario == CatalogScenario.FAILURE) throw CoreError.Network("Demo offline")
            return serializeCatalogTextPrompt(chats.exportDemoPrompt(sessionId))
        }
    }
    private val demoArtifacts = if (scenario == CatalogScenario.EMPTY) emptyList() else listOf(
        ArtifactFile("src/Demo.kt", "kotlin", "fun main() = println(\"Halo dari katalog\")"),
        ArtifactFile("docs/README.md", "markdown", "# Artefak demo\nContoh offline untuk File Explorer."),
    )
    override val artifacts = object : ArtifactRepository {
        override fun artifactsOf(sessionId: String) = chats.sessions().map { sessions ->
            if (sessions.any { it.id == sessionId }) demoArtifacts else emptyList()
        }.distinctUntilChanged()
        override suspend fun export(sessionId: String): String {
            val owner = activeId.value ?: throw CoreError.Unauthorized("No demo account")
            if (scenario == CatalogScenario.FAILURE) throw CoreError.Network("Demo offline")
            if (chats.sessions().first().none { it.id == sessionId }) throw CoreError.BadRequest("Unknown demo session")
            val app = context ?: unsupported()
            if (demoArtifacts.isEmpty()) throw CoreError.BadRequest("Tidak ada artefak demo")
            return exportCatalogArtifacts(app, demoArtifacts) {
                if (activeId.value != owner || chats.sessions().first().none { it.id == sessionId }) {
                    throw CancellationException("Demo account or session changed during export")
                }
            }
        }
        override fun openInExternalBrowser(html: String): Unit = unsupported()
    }
    override val diagnostics = object : DiagnosticsRepository {
        override suspend fun runDiagnostics() = listOf("Katalog" to "Demo lokal; tidak ada akses jaringan")
    }
    override val markdown = object : MarkdownService {
        override fun newStream() = object : MarkdownStream {
            private val text = StringBuilder()
            override fun append(chunk: String): List<MdBlock> { text.append(chunk); return finish() }
            override fun finish() = listOf(MdBlock.Paragraph(listOf(MdInline.Text(text.toString()))))
        }
    }
    override val live = object : LiveRepository {
        override suspend fun start(config: LiveConfig): LiveChannel = object : LiveChannel {
            private val updates = Channel<LiveEvent>(Channel.BUFFERED)
            private val closed = java.util.concurrent.atomic.AtomicBoolean(false)
            private fun ensureOpen() {
                if (closed.get()) throw CoreError.BadRequest("Demo Live channel closed")
            }
            private fun closeUpdates() { closed.set(true); updates.close() }
            override val events = updates.receiveAsFlow()
            private var activityOpen = false
            override val supportsManualActivity = config.manualActivityDetection
            override suspend fun beginActivity() {
                if (closed.get()) throw CoreError.Network("Demo Live channel closed")
                if (!supportsManualActivity) throw CoreError.BadRequest("Manual activity is disabled")
                activityOpen = true
            }
            override suspend fun endActivity() {
                if (closed.get()) throw CoreError.Network("Demo Live channel closed")
                if (!supportsManualActivity) throw CoreError.BadRequest("Manual activity is disabled")
                activityOpen = false
            }
            override suspend fun sendText(text: String) {
                ensureOpen()
                updates.send(LiveEvent.Transcript(text, fromUser = true))
                if (scenario == CatalogScenario.FAILURE) {
                    updates.send(LiveEvent.Failed(CoreError.Network("Demo offline")))
                    closeUpdates()
                } else {
                    updates.send(LiveEvent.Transcript("Demo ${config.voiceName}: $text", fromUser = false))
                    updates.send(LiveEvent.TurnComplete)
                }
            }
            override suspend fun sendAudio(pcm16k: ByteArray) {
                ensureOpen()
                if (pcm16k.isEmpty() || pcm16k.size % 2 != 0) throw CoreError.BadRequest("Invalid demo PCM16")
                if (config.manualActivityDetection && !activityOpen) throw CoreError.BadRequest("Demo manual activity is not open")
                if (scenario == CatalogScenario.FAILURE) {
                    updates.send(LiveEvent.Failed(CoreError.Network("Demo offline")))
                    closeUpdates()
                } else if (config.responseAudio) {
                    // Synthetic PCM16 mono at 24 kHz, not speech or input transcription.
                    updates.send(LiveEvent.AudioChunk(demoLivePcm()))
                }
            }
            override suspend fun sendVideoFrame(jpeg: ByteArray) {
                ensureOpen()
                if (!config.withVideo || jpeg.isEmpty()) throw CoreError.BadRequest("Invalid demo video frame")
                if (scenario == CatalogScenario.FAILURE) {
                    updates.send(LiveEvent.Failed(CoreError.Network("Demo offline")))
                    closeUpdates()
                }
                // Accept and discard bytes; the catalog neither decodes nor opens a camera.
            }
            override suspend fun close() { closeUpdates() }
        }
        override fun micLevel() = flowOf(0f)
        override fun bindCameraPreview(lifecycleOwner: LifecycleOwner, surfaceProvider: Preview.SurfaceProvider) {
            // The catalog never opens a real camera.
        }
    }
    override val media = object : MediaRepository {
        override fun generate(req: MediaRequest): Flow<MediaEvent> = flow {
            if (req is MediaRequest.Image && (req.aspectRatio !in IMAGE_ASPECT_RATIOS || req.count !in 1..4)) {
                throw CoreError.BadRequest("Rasio atau jumlah gambar demo tidak didukung")
            }
            if (req is MediaRequest.Video && req.aspectRatio !in VIDEO_ASPECT_RATIOS) {
                throw CoreError.BadRequest("Rasio video demo tidak didukung")
            }
            emit(MediaEvent.Progress(null))
            delay(if (scenario == CatalogScenario.SLOW) 1100 else 180)
            if (scenario == CatalogScenario.FAILURE) throw CoreError.Network("Demo offline")
            val result = when (req) {
                is MediaRequest.Image -> {
                    val app = context ?: unsupported()
                    val resource = when (req.aspectRatio) {
                        "1:1" -> R.raw.catalog_image_square
                        "3:4" -> R.raw.catalog_image_portrait
                        "4:3" -> R.raw.catalog_image_landscape
                        "9:16" -> R.raw.catalog_image_tall
                        else -> R.raw.catalog_image_wide
                    }
                    val bytes = withContext(Dispatchers.IO) { app.resources.openRawResource(resource).use { it.readBytes() } }
                    MediaEvent.Result("image/png", bytes)
                }
                is MediaRequest.Speech, is MediaRequest.Music -> MediaEvent.Result("audio/wav", demoAudio())
                is MediaRequest.Video -> {
                    val app = context ?: unsupported()
                    val resource = if (req.aspectRatio == "9:16") R.raw.catalog_video_portrait else R.raw.catalog_video_landscape
                    val bytes = withContext(Dispatchers.IO) { app.resources.openRawResource(resource).use { it.readBytes() } }
                    MediaEvent.Result("video/mp4", bytes)
                }
            }
            repeat(if (req is MediaRequest.Image) req.count else 1) {
                emit(MediaEvent.Result(result.mimeType, result.bytes.copyOf()))
            }
        }
        override suspend fun saveToGallery(mimeType: String, bytes: ByteArray, name: String): String = unsupported()
    }

    private fun unsupported(): Nothing = throw CoreError.BadRequest("Operasi tidak tersedia di katalog offline")

    private companion object {
        val demoModel = ModelInfo("demo-chat", "Model Demo", "Respons lokal deterministik", 2048, 1024,
            supportsThinking = true, supportsMultimodal = false, isMedia = false, isFast = true,
            supportsThinkingLevels = true, supportsTools = true, supportsMediaResolution = true, supportsSafetySettings = true)
        val demoModels = listOf(demoModel,
            demoModel.copy(id = "demo-chat-alt", displayName = "Model Alternatif", supportsThinking = true, isFast = false,
                supportsThinkingLevels = false, supportsThinkingBudget = true),
            demoModel.copy(id = "demo-live", displayName = "Live Demo", isMedia = true, supportsLive = true),
            demoModel.copy(id = "demo-image", displayName = "Gambar Demo", isMedia = true),
            demoModel.copy(id = "demo-audio", displayName = "Audio Demo (nada)", isMedia = true),
            demoModel.copy(id = "demo-video", displayName = "Video Demo (pola)", isMedia = true))
        // 20 ms of low-volume synthetic tone, raw PCM16 mono little endian at 24 kHz.
        fun demoLivePcm(): ByteArray {
            val bytes = java.nio.ByteBuffer.allocate(480 * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            repeat(480) { i ->
                bytes.putShort((kotlin.math.sin(2.0 * Math.PI * 440.0 * i / 24_000.0) * 2000).toInt().toShort())
            }
            return bytes.array()
        }
        // Short synthetic tone, never a claim of synthesized speech or music.
        fun demoAudio(): ByteArray {
            val sampleRate = 8_000
            val samples = sampleRate / 4
            val buffer = java.nio.ByteBuffer.allocate(44 + samples * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            fun tag(value: String) { buffer.put(value.toByteArray(Charsets.US_ASCII)) }
            tag("RIFF"); buffer.putInt(36 + samples * 2); tag("WAVE")
            tag("fmt "); buffer.putInt(16); buffer.putShort(1); buffer.putShort(1)
            buffer.putInt(sampleRate); buffer.putInt(sampleRate * 2); buffer.putShort(2); buffer.putShort(16)
            tag("data"); buffer.putInt(samples * 2)
            repeat(samples) { i ->
                val envelope = minOf(1.0, i / 80.0, (samples - 1 - i) / 80.0)
                buffer.putShort((kotlin.math.sin(2.0 * Math.PI * 440.0 * i / sampleRate) * envelope * 4000).toInt().toShort())
            }
            return buffer.array()
        }
        fun demoAccounts() = listOf(
            Account("primary", "Akun Demo", "demo@example.invalid", null, true, false, false),
            Account("secondary", "Akun Kedua", "kedua@example.invalid", null, false, false, false),
        )
    }
}
