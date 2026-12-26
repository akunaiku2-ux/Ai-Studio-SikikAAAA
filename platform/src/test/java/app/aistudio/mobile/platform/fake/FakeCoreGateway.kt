package app.aistudio.mobile.platform.fake

import app.aistudio.mobile.contract.AuthContext
import app.aistudio.mobile.contract.Citation
import app.aistudio.mobile.contract.Content
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.CoreGateway
import app.aistudio.mobile.contract.DriveFileMeta
import app.aistudio.mobile.contract.GenerateRequest
import app.aistudio.mobile.contract.GenerateResult
import app.aistudio.mobile.contract.LiveChannel
import app.aistudio.mobile.contract.LiveConfig
import app.aistudio.mobile.contract.LiveEvent
import app.aistudio.mobile.contract.MarkdownStream
import app.aistudio.mobile.contract.MdBlock
import app.aistudio.mobile.contract.MdInline
import app.aistudio.mobile.contract.MediaEvent
import app.aistudio.mobile.contract.MediaRequest
import app.aistudio.mobile.contract.ModelInfo
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.StreamEvent
import app.aistudio.mobile.contract.StudioChunk
import app.aistudio.mobile.contract.StudioPrompt
import app.aistudio.mobile.contract.TokenCount
import app.aistudio.mobile.contract.UploadEvent
import app.aistudio.mobile.contract.UsageInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Gateway deterministik untuk pengujian platform tanpa inti Rust dan tanpa API key
 * (C.7). Perilaku khusus yang dapat dipicu lewat nama model:
 * - "fake-error-network": stream langsung gagal Network.
 * - "fake-error-429": satu delta lalu RateLimited(30).
 * - "fake-cancel": satu delta lalu Cancelled("teks parsial").
 * - apiKey "invalid-key"/kosong pada listModels: Unauthorized.
 * - apiKey "no-models" pada listModels: daftar kosong.
 */
class FakeCoreGateway : CoreGateway {

    var streamDelayMillis: Long = 0L
    var cancelledTextDelta: String = "teks parsial"
    var cancelledPartialText: String = "teks parsial"

    /** Semua GenerateRequest yang masuk streamGenerate (untuk asersi tes). */
    val generateRequests = mutableListOf<GenerateRequest>()

    /** Simulasi .so hilang: estimateTokensLocal melempar UnsatisfiedLinkError. */
    var simulateMissingNativeLib: Boolean = false

    var lastLiveChannel: FakeLiveChannel? = null

    /** Bila true, aliran events kanal Live selesai segera (server mengakhiri sesi). */
    var liveEventsCompleteImmediately: Boolean = false

    /** Kait tes (#107): jeda di liveConnect setelah kanal dibuat, sebelum diserahkan. */
    var liveConnectDelayMs: Long = 0

    val models: List<ModelInfo> = listOf(
        ModelInfo(
            id = "fake-fast", displayName = "Fake Fast", description = "Model cepat palsu",
            inputTokenLimit = 128_000, outputTokenLimit = 8_192,
            supportsThinking = false, supportsMultimodal = true, isMedia = false, isFast = true,
        ),
        ModelInfo(
            id = "fake-smart", displayName = "Fake Smart", description = "Model berpikir palsu",
            inputTokenLimit = 256_000, outputTokenLimit = 16_384,
            supportsThinking = true, supportsMultimodal = true, isMedia = false, isFast = false,
            supportsThinkingLevels = true, supportsThinkingBudget = true,
            supportsTools = true, supportsSafetySettings = true,
        ),
        ModelInfo(
            id = "fake-media", displayName = "Fake Media", description = "Model media palsu",
            inputTokenLimit = 32_000, outputTokenLimit = 4_096,
            supportsThinking = false, supportsMultimodal = false, isMedia = true, isFast = false,
            supportsMediaResolution = true,
        ),
        ModelInfo(
            id = "fake-live", displayName = "Fake Live", description = "Model Live palsu",
            inputTokenLimit = 32_000, outputTokenLimit = 8_192,
            supportsThinking = false, supportsMultimodal = true, isMedia = true, isFast = false,
            supportsLive = true,
        ),
    )

    // ---------- Drive palsu di memori ----------
    private data class FakeDriveEntry(var meta: DriveFileMeta, var prompt: StudioPrompt)

    private val driveEntries = linkedMapOf<String, FakeDriveEntry>()
    private var driveCounter = 0
    private var writeCounter = 0

    var driveFolderId: String? = "fake-folder-id"

    /** Hitungan panggilan Drive (asersi tes mode drive.file tidak memanggil remote). */
    var driveFindFolderCalls = 0
    var driveListCalls = 0
    var driveListOverride: ((String?) -> Pair<List<DriveFileMeta>, String?>)? = null
    var requireDriveToken: Boolean = true

    fun driveFiles(): List<DriveFileMeta> = driveEntries.values.map { it.meta }

    fun seedDriveFile(name: String, prompt: StudioPrompt, modifiedIso: String): DriveFileMeta {
        driveCounter++
        val id = "fake-file-$driveCounter"
        val meta = DriveFileMeta(id = id, name = name, modifiedTimeIso = modifiedIso, mimeType = "application/json")
        driveEntries[id] = FakeDriveEntry(meta, prompt)
        return meta
    }

    // ---------- Generate ----------

    override fun streamGenerate(auth: AuthContext, req: GenerateRequest): Flow<StreamEvent> = flow {
        generateRequests.add(req)
        if (auth.apiKey == INVALID_KEY) throw CoreError.Unauthorized("kunci fake ditolak")
        if (req.model == "fake-error-network") throw CoreError.Network("jaringan fake")
        if (req.model == "fake-error-429") {
            emit(StreamEvent.TextDelta("sebagian "))
            throw CoreError.RateLimited(retryAfterSeconds = 30)
        }
        if (req.model == "fake-cancel") {
            emit(StreamEvent.TextDelta(cancelledTextDelta))
            throw CoreError.Cancelled(cancelledPartialText)
        }
        if (req.model == "fake-slow") {
            emit(StreamEvent.TextDelta("stream lambat"))
            delay(Long.MAX_VALUE) // stream tanpa akhir; tes membatalkannya (stop/ganti akun)
        }
        if (req.settings.thinking?.includeThoughts == true) {
            emit(StreamEvent.ThoughtDelta("memikirkan "))
        }
        val lastUserText = req.contents.lastOrNull { it.role == "user" }
            ?.parts?.filterIsInstance<Part.Text>()
            ?.joinToString("") { it.text }
            .orEmpty()
        val reply = "Balasan fake untuk: $lastUserText"
        for (word in reply.split(" ")) {
            if (streamDelayMillis > 0) delay(streamDelayMillis)
            emit(StreamEvent.TextDelta(word + " "))
        }
        if (req.tools.googleSearch) {
            emit(StreamEvent.Grounding(listOf(Citation("Contoh", "https://example.com", "search"))))
        }
        val promptChars = req.contents.sumOf { c -> c.parts.filterIsInstance<Part.Text>().sumOf { it.text.length } }
        val usage = UsageInfo(
            promptTokens = estimateTokensLocal("x".repeat(promptChars)),
            outputTokens = estimateTokensLocal(reply),
            thoughtTokens = 0,
            totalTokens = estimateTokensLocal("x".repeat(promptChars)) + estimateTokensLocal(reply),
        )
        emit(StreamEvent.Usage(usage))
        if (req.useInteractionsApi) emit(StreamEvent.InteractionId("fake-interaction-1"))
        emit(StreamEvent.Finished("STOP"))
    }

    override suspend fun generate(auth: AuthContext, req: GenerateRequest): GenerateResult {
        val text = StringBuilder()
        var usage: UsageInfo? = null
        val citations = mutableListOf<Citation>()
        var interactionId: String? = null
        streamGenerate(auth, req).collect { event ->
            when (event) {
                is StreamEvent.TextDelta -> text.append(event.text)
                is StreamEvent.Grounding -> citations.addAll(event.citations)
                is StreamEvent.Usage -> usage = event.usage
                is StreamEvent.InteractionId -> interactionId = event.id
                else -> Unit
            }
        }
        return GenerateResult(
            contents = listOf(Content("model", listOf(Part.Text(text.toString())))),
            usage = usage,
            citations = citations,
            interactionId = interactionId,
        )
    }

    override suspend fun countTokens(auth: AuthContext, req: GenerateRequest): TokenCount {
        val chars = req.contents.sumOf { c -> c.parts.filterIsInstance<Part.Text>().sumOf { it.text.length } }
        return TokenCount(estimateTokensLocal("x".repeat(chars)))
    }

    override fun estimateTokensLocal(text: String): Int {
        if (simulateMissingNativeLib) throw UnsatisfiedLinkError("fake: libaistudio_core.so tidak termuat")
        return (text.length + 3) / 4
    }

    override suspend fun listModels(auth: AuthContext): List<ModelInfo> {
        if (auth.apiKey.isNullOrBlank() || auth.apiKey == INVALID_KEY) {
            throw CoreError.Unauthorized("kunci fake ditolak")
        }
        if (auth.apiKey == "no-models") return emptyList()
        return models
    }

    override fun uploadFile(
        auth: AuthContext,
        localPath: String,
        mimeType: String,
        displayName: String,
    ): Flow<UploadEvent> = flow {
        if (localPath.contains("missing")) throw CoreError.Network("berkas fake hilang")
        val total = File(localPath).takeIf { it.exists() }?.length() ?: 0L
        emit(UploadEvent.Progress(0L, total))
        emit(UploadEvent.Progress(total, total))
        emit(UploadEvent.Done("fake://files/$displayName", mimeType, displayName))
    }

    override suspend fun liveConnect(auth: AuthContext, config: LiveConfig): LiveChannel {
        if (auth.apiKey == INVALID_KEY) throw CoreError.Unauthorized("kunci fake ditolak")
        val channel = FakeLiveChannel(
            completeEventsImmediately = liveEventsCompleteImmediately,
            manualActivityDetection = config.manualActivityDetection,
        ).also { lastLiveChannel = it }
        // Kait tes startup (#107): jeda sebelum kanal diserahkan ke pemanggil;
        // pembatalan selama jeda menutup kanal yang sudah dibuat (inti yang
        // berperilaku baik tidak meninggalkan kanal yatim).
        val connectDelay = liveConnectDelayMs
        if (connectDelay > 0) {
            try {
                delay(connectDelay)
            } catch (e: CancellationException) {
                channel.close()
                throw e
            }
        }
        return channel
    }

    override fun generateMedia(auth: AuthContext, req: MediaRequest): Flow<MediaEvent> = flow {
        if (auth.apiKey == INVALID_KEY) throw CoreError.Unauthorized("kunci fake ditolak")
        val (mime, label) = when (req) {
            is MediaRequest.Image -> "image/png" to "image:${req.model}:${req.prompt}"
            is MediaRequest.Video -> "video/mp4" to "video:${req.model}:${req.prompt}"
            is MediaRequest.Speech -> "audio/wav" to "speech:${req.model}:${req.text}"
            is MediaRequest.Music -> "audio/mpeg" to "music:${req.model}:${req.prompt}"
        }
        emit(MediaEvent.Progress(0.5f))
        emit(MediaEvent.Result(mime, label.toByteArray(Charsets.UTF_8)))
    }

    // ---------- Drive ----------

    private fun requireDriveToken(auth: AuthContext) {
        if (requireDriveToken && auth.driveAccessToken.isNullOrBlank()) {
            throw CoreError.Unauthorized("token drive fake kosong")
        }
    }

    override suspend fun driveFindStudioFolder(auth: AuthContext): String? {
        driveFindFolderCalls++
        requireDriveToken(auth)
        return driveFolderId
    }

    override suspend fun driveList(
        auth: AuthContext,
        folderId: String,
        pageToken: String?,
    ): Pair<List<DriveFileMeta>, String?> {
        driveListCalls++
        requireDriveToken(auth)
        driveListOverride?.let { return it(pageToken) }
        val all = driveEntries.values.map { it.meta }.sortedBy { it.name }
        val start = pageToken?.toIntOrNull() ?: 0
        val pageSize = 2
        val page = all.drop(start).take(pageSize)
        val nextStart = start + page.size
        val next = if (nextStart < all.size) nextStart.toString() else null
        return page to next
    }

    override suspend fun driveReadPrompt(auth: AuthContext, fileId: String): StudioPrompt {
        requireDriveToken(auth)
        return driveEntries[fileId]?.prompt
            ?: throw CoreError.Internal("file fake tidak ditemukan: $fileId")
    }

    override suspend fun driveWritePrompt(
        auth: AuthContext,
        fileId: String?,
        folderId: String,
        name: String,
        prompt: StudioPrompt,
    ): DriveFileMeta {
        requireDriveToken(auth)
        writeCounter++
        val id = fileId ?: "fake-file-${++driveCounter}"
        val modified = Instant.ofEpochSecond(1_767_225_600L + writeCounter).toString()
        val meta = DriveFileMeta(id = id, name = name, modifiedTimeIso = modified, mimeType = "application/json")
        driveEntries[id] = FakeDriveEntry(meta, prompt)
        return meta
    }

    override suspend fun driveRename(auth: AuthContext, fileId: String, newName: String) {
        requireDriveToken(auth)
        val entry = driveEntries[fileId] ?: throw CoreError.Internal("file fake tidak ditemukan: $fileId")
        entry.meta = entry.meta.copy(name = newName)
    }

    override suspend fun driveDelete(auth: AuthContext, fileId: String) {
        requireDriveToken(auth)
        driveEntries.remove(fileId)
    }

    override fun parsePromptJson(json: String): StudioPrompt {
        fun extract(key: String): String? =
            Regex("\"" + Regex.escape(key) + "\"\\s*:\\s*\"([^\"]*)\"").find(json)?.groupValues?.get(1)
        val title = extract("title") ?: "Impor"
        val model = extract("model")
        val text = extract("text") ?: ""
        return StudioPrompt(
            title = title,
            systemInstruction = extract("systemInstruction"),
            settings = RunSettings(),
            model = model,
            chunks = if (text.isEmpty()) emptyList() else listOf(StudioChunk("user", text, false, listOf(Part.Text(text)))),
            extraJson = json,
        )
    }

    var lastSerializedPrompt: StudioPrompt? = null
        private set

    override fun serializePromptJson(prompt: StudioPrompt): String {
        lastSerializedPrompt = prompt
        fun esc(value: String?): String =
            if (value == null) "null" else "\"" + value
                .replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
        val chunks = prompt.chunks.joinToString(",") { chunk ->
            "{\"role\":${esc(chunk.role)},\"text\":${esc(chunk.text)}}"
        }
        return "{\"title\":${esc(prompt.title)},\"model\":${esc(prompt.model)}," +
            "\"systemInstruction\":${esc(prompt.systemInstruction)},\"chunks\":[$chunks]," +
            "\"extraJson\":${esc(prompt.extraJson)}}"
    }

    override fun newMarkdownStream(): MarkdownStream = FakeMarkdownStream()

    override fun encrypt(masterKey: ByteArray, plain: ByteArray): ByteArray {
        val key = SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(masterKey), "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun decrypt(masterKey: ByteArray, sealed: ByteArray): ByteArray {
        val key = SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(masterKey), "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed.copyOfRange(0, 12)))
        return cipher.doFinal(sealed.copyOfRange(12, sealed.size))
    }

    override fun sha256Hex(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val INVALID_KEY = "invalid-key"
    }
}

class FakeLiveChannel(
    private val completeEventsImmediately: Boolean = false,
    private val manualActivityDetection: Boolean = false,
) : LiveChannel {
    val receivedAudio = mutableListOf<ByteArray>()
    val receivedTexts = mutableListOf<String>()
    var videoFrameCount: Int = 0
        private set
    var closed: Boolean = false
        private set

    /** Gerbang penyelesaian aliran: tes membukanya untuk meniru akhir sesi dari server. */
    val completionLatch = CompletableDeferred<Unit>()

    override val events: Flow<LiveEvent> = flow {
        emit(LiveEvent.Transcript("transkrip fake", fromUser = false))
        emit(LiveEvent.TurnComplete)
        // Aliran nyata inti tetap terbuka selama sesi; mode selesai-segera
        // meniru server mengakhiri sesi (untuk tes penutupan lokal). Gerbang
        // latch membuat momen selesai deterministik bagi tes (langganan UI
        // sudah terpasang sebelum aliran berakhir).
        if (completeEventsImmediately) {
            completionLatch.await()
            return@flow
        }
        awaitCancellation()
    }

    override suspend fun sendAudio(pcm16k: ByteArray) {
        checkOpen()
        receivedAudio.add(pcm16k.copyOf())
    }

    override suspend fun sendVideoFrame(jpeg: ByteArray) {
        checkOpen()
        videoFrameCount++
    }

    override suspend fun sendText(text: String) {
        checkOpen()
        receivedTexts.add(text)
    }

    // Aktivitas manual treaty 0003 (#176): fake mewakili inti yang mendukung
    // sinyal; tanpa opt-in config, panggilan ditolak BadRequest sama seperti
    // default kontrak/intI sungguhan.
    override var supportsManualActivity: Boolean = true

    var beginActivityCount: Int = 0
        private set

    var endActivityCount: Int = 0
        private set

    override suspend fun beginActivity() {
        checkOpen()
        if (!manualActivityDetection) {
            throw CoreError.BadRequest(
                "Manual activity signaling requires LiveConfig.manualActivityDetection = true.",
            )
        }
        beginActivityCount++
    }

    override suspend fun endActivity() {
        checkOpen()
        if (!manualActivityDetection) {
            throw CoreError.BadRequest(
                "Manual activity signaling requires LiveConfig.manualActivityDetection = true.",
            )
        }
        endActivityCount++
    }

    /** Kait tes (#107): jeda kooperatif di awal close() sebelum `closed`. */
    var closeDelayMs: Long = 0

    /** Kait tes (#107): blokir thread di close() (transport non-kooperatif). */
    var closeBlockMs: Long = 0

    override suspend fun close() {
        if (closeDelayMs > 0) delay(closeDelayMs)
        if (closeBlockMs > 0) Thread.sleep(closeBlockMs)
        closed = true
    }

    private fun checkOpen() {
        if (closed) throw CoreError.Internal("channel fake sudah ditutup")
    }
}

/** Parser Markdown palsu yang cukup untuk tes platform: heading, fence, daftar, paragraf. */
class FakeMarkdownStream : MarkdownStream {
    private val buffer = StringBuilder()

    override fun append(chunk: String): List<MdBlock> {
        buffer.append(chunk)
        return parse(buffer.toString())
    }

    override fun finish(): List<MdBlock> = parse(buffer.toString())

    private fun parse(text: String): List<MdBlock> {
        val blocks = mutableListOf<MdBlock>()
        val lines = text.split("\n")
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val heading = Regex("^(#{1,6})\\s+(.*)$").matchEntire(line)
            when {
                heading != null -> {
                    blocks.add(MdBlock.Heading(heading.groupValues[1].length, listOf(MdInline.Text(heading.groupValues[2]))))
                    i++
                }
                line.startsWith("```") -> {
                    val language = line.removePrefix("```").trim().ifEmpty { null }
                    val code = mutableListOf<String>()
                    i++
                    var closed = false
                    while (i < lines.size) {
                        if (lines[i].startsWith("```")) {
                            closed = true
                            i++
                            break
                        }
                        code.add(lines[i])
                        i++
                    }
                    blocks.add(MdBlock.CodeBlock(language, code.joinToString("\n"), closed))
                }
                line.startsWith("- ") -> {
                    val items = mutableListOf<List<MdBlock>>()
                    while (i < lines.size && lines[i].startsWith("- ")) {
                        items.add(listOf(MdBlock.Paragraph(listOf(MdInline.Text(lines[i].removePrefix("- "))))))
                        i++
                    }
                    blocks.add(MdBlock.ListBlock(ordered = false, items = items))
                }
                line.isBlank() -> i++
                else -> {
                    blocks.add(MdBlock.Paragraph(listOf(MdInline.Text(line))))
                    i++
                }
            }
        }
        return blocks
    }

}
