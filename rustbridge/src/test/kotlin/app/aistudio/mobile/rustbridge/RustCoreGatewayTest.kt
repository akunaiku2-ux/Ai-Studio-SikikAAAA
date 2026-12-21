package app.aistudio.mobile.rustbridge

import app.aistudio.mobile.contract.AuthContext
import app.aistudio.mobile.contract.Content
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.GenerateRequest
import app.aistudio.mobile.contract.LiveConfig
import app.aistudio.mobile.contract.LiveEvent
import app.aistudio.mobile.contract.MdBlock
import app.aistudio.mobile.contract.MdInline
import app.aistudio.mobile.contract.MediaEvent
import app.aistudio.mobile.contract.MediaRequest
import app.aistudio.mobile.contract.MediaResolution
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.SafetySetting
import app.aistudio.mobile.contract.StreamEvent
import app.aistudio.mobile.contract.StudioChunk
import app.aistudio.mobile.contract.StudioPrompt
import app.aistudio.mobile.contract.ThinkingConfig
import app.aistudio.mobile.contract.ThinkingLevel
import app.aistudio.mobile.contract.ToolsConfig
import app.aistudio.mobile.contract.UploadEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import uniffi.aistudio_core.CoreException
import uniffi.aistudio_core.FfiAuthContext
import uniffi.aistudio_core.FfiCitation
import uniffi.aistudio_core.FfiContent
import uniffi.aistudio_core.FfiDriveFileMeta
import uniffi.aistudio_core.FfiDriveListPage
import uniffi.aistudio_core.FfiGenerateRequest
import uniffi.aistudio_core.FfiGenerateResult
import uniffi.aistudio_core.FfiLiveConfig
import uniffi.aistudio_core.FfiLiveEvent
import uniffi.aistudio_core.FfiMdBlock
import uniffi.aistudio_core.FfiMdBlockList
import uniffi.aistudio_core.FfiMdInline
import uniffi.aistudio_core.FfiMdInlineList
import uniffi.aistudio_core.FfiMdTableRow
import uniffi.aistudio_core.FfiMediaEvent
import uniffi.aistudio_core.FfiMediaRequest
import uniffi.aistudio_core.FfiModelInfo
import uniffi.aistudio_core.FfiPart
import uniffi.aistudio_core.FfiStreamEvent
import uniffi.aistudio_core.FfiStudioPrompt
import uniffi.aistudio_core.FfiTokenCount
import uniffi.aistudio_core.FfiUploadEvent
import uniffi.aistudio_core.FfiUsageInfo
import java.util.concurrent.atomic.AtomicBoolean

class RustCoreGatewayTest {

    @Test
    fun mapsAllCoreExceptionVariants() {
        assertEquals("bad", (CoreException.BadRequest("bad").toContract() as CoreError.BadRequest).detail)
        assertEquals("unauth", (CoreException.Unauthorized("unauth").toContract() as CoreError.Unauthorized).detail)
        assertEquals("forb", (CoreException.Forbidden("forb").toContract() as CoreError.Forbidden).detail)
        assertEquals(30, (CoreException.RateLimited(30).toContract() as CoreError.RateLimited).retryAfterSeconds)
        assertNull((CoreException.RateLimited(null).toContract() as CoreError.RateLimited).retryAfterSeconds)
        assertEquals("net", (CoreException.Network("net").toContract() as CoreError.Network).detail)
        assertTrue(CoreException.Timeout().toContract() is CoreError.Timeout)
        assertEquals("part", (CoreException.Cancelled("part").toContract() as CoreError.Cancelled).partialText)
        assertEquals("parse", (CoreException.Parse("parse").toContract() as CoreError.Parse).detail)
        assertEquals("int", (CoreException.Internal("int").toContract() as CoreError.Internal).detail)
    }

    @Test
    fun streamGenerateMapsEventsAndCancelsNativeTaskOnFlowCancel() = runTest {
        val cancelled = AtomicBoolean(false)
        val fake = FakeNativeBridge(
            onStream = { _, _, onEvent, _, _ ->
                onEvent(FfiStreamEvent.InteractionId("int-1"))
                onEvent(FfiStreamEvent.ThoughtDelta("hmm"))
                onEvent(FfiStreamEvent.TextDelta("hello"))
                onEvent(FfiStreamEvent.Grounding(listOf(FfiCitation("T", "https://e", "search"))))
                onEvent(FfiStreamEvent.Call("fn", "{}"))
                onEvent(FfiStreamEvent.Usage(FfiUsageInfo(1, 2, 3, 6)))
                onEvent(FfiStreamEvent.Finished("STOP"))
                object : TaskCanceller {
                    override fun cancel() {
                        cancelled.set(true)
                    }
                }
            },
        )
        val gw = RustCoreGateway(fake)
        val events = gw.streamGenerate(AuthContext(apiKey = "k"), GenerateRequest("m", contents = emptyList()))
            .take(3)
            .toList()
        assertEquals(3, events.size)
        assertTrue(events[0] is StreamEvent.InteractionId)
        assertTrue(events[1] is StreamEvent.ThoughtDelta)
        assertEquals("hello", (events[2] as StreamEvent.TextDelta).text)
        assertTrue(cancelled.get())
    }

    @Test
    fun collectorCancellationKeepsConsumedTextAndCancelsNativeTask() = runTest {
        var onEvent: ((FfiStreamEvent) -> Unit)? = null
        var cancelCalls = 0
        val fake = FakeNativeBridge(
            onStream = { _, _, emit, onError, _ ->
                onEvent = emit
                object : TaskCanceller {
                    override fun cancel() {
                        cancelCalls++
                        // Native cancellation can arrive after the collector has gone away.
                        onError(CoreException.Cancelled("hello late"))
                    }
                }
            },
        )
        val gw = RustCoreGateway(fake)
        val text = StringBuilder()
        var cancellation: CancellationException? = null
        val job = launch {
            try {
                gw.streamGenerate(AuthContext(apiKey = "k"), GenerateRequest("m", contents = emptyList()))
                    .collect { event ->
                        if (event is StreamEvent.TextDelta) text.append(event.text)
                    }
            } catch (err: CancellationException) {
                cancellation = err
                throw err
            }
        }
        testScheduler.runCurrent()
        onEvent?.invoke(FfiStreamEvent.TextDelta("hello"))
        testScheduler.runCurrent()
        assertEquals("hello", text.toString())
        job.cancelAndJoin()
        onEvent?.invoke(FfiStreamEvent.TextDelta(" late"))
        testScheduler.runCurrent()
        assertTrue(job.isCancelled)
        assertTrue(cancellation is CancellationException)
        assertEquals(1, cancelCalls)
        assertEquals("hello", text.toString())
    }

    @Test
    fun streamGeneratePropagatesCancelledPartialText() = runTest {
        val fake = FakeNativeBridge(
            onStream = { _, _, onEvent, onError, _ ->
                onEvent(FfiStreamEvent.TextDelta("partial"))
                onError(CoreException.Cancelled("partial"))
                object : TaskCanceller {
                    override fun cancel() {}
                }
            },
        )
        val gw = RustCoreGateway(fake)
        try {
            gw.streamGenerate(AuthContext(apiKey = "k"), GenerateRequest("m", contents = emptyList())).toList()
            fail("expected CoreError.Cancelled")
        } catch (err: CoreError.Cancelled) {
            assertEquals("partial", err.partialText)
        }
    }

    @Test
    fun mapsGenerateCountModelsDrivePromptCryptoAndMarkdown() = runTest {
        val fake = FakeNativeBridge()
        val gw = RustCoreGateway(fake)
        val auth = AuthContext(apiKey = "k", driveAccessToken = "d")

        val req = GenerateRequest(
            model = "gemini-3.8-flash",
            systemInstruction = "sys",
            contents = listOf(
                Content(
                    "user",
                    listOf(
                        Part.Text("hi", isThought = false, thoughtSignature = "sig"),
                        Part.InlineData("image/png", "AA=="),
                        Part.FileData("video/mp4", "https://f"),
                        Part.FunctionCall("foo", "{}"),
                        Part.FunctionResponse("foo", "{\"ok\":true}"),
                    ),
                ),
            ),
            settings = RunSettings(
                temperature = 0.5,
                topP = 0.9,
                topK = 40,
                maxOutputTokens = 1024,
                stopSequences = listOf("END"),
                thinking = ThinkingConfig(ThinkingLevel.HIGH, 2048, includeThoughts = true),
                mediaResolution = MediaResolution.ULTRA_HIGH,
                responseMimeType = "application/json",
                responseSchemaJson = "{}",
                safety = listOf(SafetySetting("CAT", "THR")),
            ),
            tools = ToolsConfig(
                googleSearch = true,
                googleMaps = true,
                urlContext = true,
                codeExecution = true,
                functionDeclarationsJson = "[]",
            ),
            useInteractionsApi = true,
            previousInteractionId = "prev",
        )

        val res = gw.generate(auth, req)
        assertEquals("id-1", res.interactionId)
        assertEquals(5, res.contents.first().parts.size)
        assertEquals(99, gw.countTokens(auth, req).totalTokens)
        assertEquals(7, gw.estimateTokensLocal("hello"))
        assertEquals("gemini-4-argon", gw.listModels(auth).single().id)

        val uploadEvents = gw.uploadFile(auth, "/tmp/a", "text/plain", "a").toList()
        assertTrue(uploadEvents[0] is UploadEvent.Progress)
        assertTrue(uploadEvents[1] is UploadEvent.Done)

        val mediaEvents = gw.generateMedia(
            auth,
            MediaRequest.Speech("gemini-3.8-flash-tts", "hi", listOf("A" to "Puck")),
        ).toList()
        assertTrue(mediaEvents[0] is MediaEvent.Progress)
        assertEquals("audio/wav", (mediaEvents[1] as MediaEvent.Result).mimeType)

        assertEquals("folder-1", gw.driveFindStudioFolder(auth))
        val (files, next) = gw.driveList(auth, "folder-1", null)
        assertEquals(1, files.size)
        assertEquals("tok-2", next)
        val prompt = StudioPrompt(
            title = "T",
            systemInstruction = "S",
            settings = req.settings,
            model = "gemini-3.8-flash",
            chunks = listOf(StudioChunk("user", "x", false, emptyList())),
            extraJson = "{\"k\":1}",
        )
        assertEquals(prompt, gw.parsePromptJson("{}"))
        assertEquals("{\"k\":1}", gw.serializePromptJson(prompt))
        assertEquals("f1", gw.driveWritePrompt(auth, null, "folder-1", "n", prompt).id)
        assertEquals("T", gw.driveReadPrompt(auth, "f1").title)
        gw.driveRename(auth, "f1", "n2")
        gw.driveDelete(auth, "f1")

        val md = gw.newMarkdownStream()
        val blocks = md.append("# hi")
        assertTrue(blocks[0] is MdBlock.Heading)
        assertTrue(blocks[1] is MdBlock.Table)
        assertTrue(blocks[2] is MdBlock.ListBlock)
        assertTrue(blocks[3] is MdBlock.MathBlock)
        assertTrue(blocks[4] is MdBlock.Rule)
        assertEquals(blocks, md.finish())

        val sealed = gw.encrypt(ByteArray(32), byteArrayOf(1, 2, 3))
        assertArrayEquals(byteArrayOf(1, 2, 3), gw.decrypt(ByteArray(32), sealed))
        assertEquals("deadbeef", gw.sha256Hex(byteArrayOf(1)))
    }

    @Test
    fun liveChannelForwardsEventsAndCommands() = runTest {
        var sentText: String? = null
        var closed = false
        var emitter: ((FfiLiveEvent) -> Unit)? = null
        val fake = FakeNativeBridge(
            onLiveConnect = { _, _, onEvent, _ ->
                emitter = onEvent
                object : NativeLiveChannel {
                    override suspend fun sendAudio(pcm16k: ByteArray) {}
                    override suspend fun sendVideoFrame(jpeg: ByteArray) {}
                    override suspend fun sendText(text: String) {
                        sentText = text
                    }
                    override suspend fun close() {
                        closed = true
                    }
                }
            },
        )
        val gw = RustCoreGateway(fake)
        val ch = gw.liveConnect(AuthContext(apiKey = "k"), LiveConfig("gemini-3.8-live"))
        val firstEvent = async { ch.events.first() }
        testScheduler.runCurrent()
        emitter?.invoke(FfiLiveEvent.Transcript("halo", fromUser = false))
        assertEquals(LiveEvent.Transcript("halo", fromUser = false), firstEvent.await())

        ch.sendText("hi")
        ch.close()
        assertEquals("hi", sentText)
        assertTrue(closed)
    }

    @Test
    fun liveChannelBuffersEarlyEventsAndClosesWhenCancelled() = runTest {
        var closed = false
        var emitter: ((FfiLiveEvent) -> Unit)? = null
        val fake = FakeNativeBridge(
            onLiveConnect = { _, _, onEvent, _ ->
                emitter = onEvent
                object : NativeLiveChannel {
                    override suspend fun sendAudio(pcm16k: ByteArray) {}
                    override suspend fun sendVideoFrame(jpeg: ByteArray) {}
                    override suspend fun sendText(text: String) {}
                    override suspend fun close() {
                        yield()
                        closed = true
                    }
                }
            },
        )
        val gw = RustCoreGateway(fake)
        val ch = gw.liveConnect(AuthContext(apiKey = "k"), LiveConfig("gemini-3.8-live"))
        emitter?.invoke(FfiLiveEvent.Failed(CoreException.Network("ws close 1008: policy")))
        val received = ch.events.first()
        assertTrue(received is LiveEvent.Failed)

        val job = launch {
            coroutineContext[Job]?.cancel()
            ch.close()
        }
        job.join()
        assertTrue(closed)
    }

    @Test
    fun mapErrorsRethrowsCancellationAndWrapsUnexpectedFailures() {
        val ce = CancellationException("stop")
        try {
            mapErrors { throw ce }
            fail("expected CancellationException")
        } catch (caught: CancellationException) {
            assertEquals("stop", caught.message)
        }

        try {
            mapErrors { throw IllegalStateException("https://example.invalid/upload?token=secret-value") }
            fail("expected CoreError.Internal")
        } catch (caught: CoreError.Internal) {
            assertEquals("Unexpected native bridge error", caught.detail)
            assertFalse(caught.toString().contains("secret-value"))
            assertNull(caught.cause)
        }
    }

    @Test
    fun streamStartupUnexpectedFailureDoesNotExposeExceptionMessage() = runTest {
        val fake = FakeNativeBridge(
            onStream = { _, _, _, _, _ ->
                throw IllegalStateException("private prompt and token=secret-value")
            },
        )
        try {
            RustCoreGateway(fake)
                .streamGenerate(AuthContext(apiKey = "dummy"), GenerateRequest("m", contents = emptyList()))
                .toList()
            fail("expected CoreError.Internal")
        } catch (caught: CoreError.Internal) {
            assertEquals("Unexpected native bridge error", caught.detail)
            assertFalse(caught.toString().contains("secret-value"))
            assertNull(caught.cause)
        }
    }

    @Test
    fun uploadAndMediaCancelNativeTaskAndPropagateErrors() = runTest {
        val uploadCancelled = AtomicBoolean(false)
        val mediaCancelled = AtomicBoolean(false)
        val capturedMedia = mutableListOf<FfiMediaRequest>()
        val fake = FakeNativeBridge(
            onUpload = { _, _, _, _, onEvent, _, _ ->
                onEvent(FfiUploadEvent.Progress(1, 10))
                object : TaskCanceller {
                    override fun cancel() {
                        uploadCancelled.set(true)
                    }
                }
            },
            onMedia = { _, req, onEvent, onError, _ ->
                capturedMedia.add(req)
                if (req is FfiMediaRequest.Music) {
                    onError(CoreException.BadRequest("deprecated"))
                } else {
                    onEvent(FfiMediaEvent.Progress(null))
                }
                object : TaskCanceller {
                    override fun cancel() {
                        mediaCancelled.set(true)
                    }
                }
            },
            onStream = { _, _, _, _, _ -> throw CoreException.Unauthorized("missing key") },
        )
        val gw = RustCoreGateway(fake)
        val auth = AuthContext(apiKey = "k")

        gw.uploadFile(auth, "/tmp/x", "text/plain", "x").take(1).toList()
        assertTrue(uploadCancelled.get())

        gw.generateMedia(auth, MediaRequest.Image("imagen-4", "p", "1:1", 2)).take(1).toList()
        gw.generateMedia(auth, MediaRequest.Video("veo-3", "p", "16:9", "AA==")).take(1).toList()
        gw.generateMedia(auth, MediaRequest.Speech("tts", "hi", listOf("A" to "Puck"))).take(1).toList()
        assertTrue(mediaCancelled.get())
        assertTrue(capturedMedia[0] is FfiMediaRequest.Image)
        assertTrue(capturedMedia[1] is FfiMediaRequest.Video)
        assertTrue(capturedMedia[2] is FfiMediaRequest.Speech)

        try {
            gw.generateMedia(auth, MediaRequest.Music("lyria-realtime-exp", "x")).toList()
            fail("expected CoreError.BadRequest")
        } catch (err: CoreError.BadRequest) {
            assertEquals("deprecated", err.detail)
        }

        try {
            gw.streamGenerate(auth, GenerateRequest("m", contents = emptyList())).toList()
            fail("expected CoreError.Unauthorized")
        } catch (err: CoreError.Unauthorized) {
            assertEquals("missing key", err.detail)
        }
    }

    @Test
    fun liveChannelDropsOldestWhenEarlyBufferOverflowsAndMapsAudioVideo() = runTest {
        var audioBytes: ByteArray? = null
        var videoBytes: ByteArray? = null
        var emitter: ((FfiLiveEvent) -> Unit)? = null
        val fake = FakeNativeBridge(
            onLiveConnect = { _, _, onEvent, _ ->
                emitter = onEvent
                object : NativeLiveChannel {
                    override suspend fun sendAudio(pcm16k: ByteArray) {
                        audioBytes = pcm16k
                    }
                    override suspend fun sendVideoFrame(jpeg: ByteArray) {
                        videoBytes = jpeg
                    }
                    override suspend fun sendText(text: String) {}
                    override suspend fun close() {}
                }
            },
        )
        val gw = RustCoreGateway(fake)
        val ch = gw.liveConnect(AuthContext(apiKey = "k"), LiveConfig("gemini-3.8-live", withVideo = true))
        for (i in 0 until 260) {
            emitter?.invoke(FfiLiveEvent.Transcript("msg-$i", fromUser = false))
        }
        val first = ch.events.first() as LiveEvent.Transcript
        assertEquals("msg-4", first.text)

        ch.sendAudio(byteArrayOf(9, 8))
        ch.sendVideoFrame(byteArrayOf(7, 6))
        assertArrayEquals(byteArrayOf(9, 8), audioBytes)
        assertArrayEquals(byteArrayOf(7, 6), videoBytes)
    }

    @Test
    fun liveChannelCompletesEventsFlowOnCloseAndDrainsWhenClosedEarly() = runTest {
        var emit1: ((FfiLiveEvent) -> Unit)? = null
        var close1: (() -> Unit)? = null
        val fake1 = FakeNativeBridge(
            onLiveConnect = { _, _, onEvent, onClosed ->
                emit1 = onEvent
                close1 = onClosed
                object : NativeLiveChannel {
                    override suspend fun sendAudio(pcm16k: ByteArray) {}
                    override suspend fun sendVideoFrame(jpeg: ByteArray) {}
                    override suspend fun sendText(text: String) {}
                    override suspend fun close() {}
                }
            },
        )
        val ch1 = RustCoreGateway(fake1).liveConnect(AuthContext(apiKey = "k"), LiveConfig("gemini-3.8-live"))
        val collected = async { ch1.events.toList() }
        testScheduler.runCurrent()
        emit1?.invoke(FfiLiveEvent.Transcript("hi", fromUser = false))
        close1?.invoke()
        emit1?.invoke(FfiLiveEvent.Transcript("ignored-after-close", fromUser = false))
        assertEquals(listOf(LiveEvent.Transcript("hi", fromUser = false)), collected.await())
        // Subsequent collectors observe an already-closed flow immediately.
        assertEquals(emptyList<LiveEvent>(), ch1.events.toList())

        var emit2: ((FfiLiveEvent) -> Unit)? = null
        var close2: (() -> Unit)? = null
        val fake2 = FakeNativeBridge(
            onLiveConnect = { _, _, onEvent, onClosed ->
                emit2 = onEvent
                close2 = onClosed
                object : NativeLiveChannel {
                    override suspend fun sendAudio(pcm16k: ByteArray) {}
                    override suspend fun sendVideoFrame(jpeg: ByteArray) {}
                    override suspend fun sendText(text: String) {}
                    override suspend fun close() {}
                }
            },
        )
        val ch2 = RustCoreGateway(fake2).liveConnect(AuthContext(apiKey = "k"), LiveConfig("gemini-3.8-live"))
        emit2?.invoke(FfiLiveEvent.TurnComplete)
        close2?.invoke()
        assertEquals(listOf(LiveEvent.TurnComplete), ch2.events.toList())
        ch2.close()

        val fake3 = FakeNativeBridge(
            onLiveConnect = { _, _, _, _ ->
                object : NativeLiveChannel {
                    override suspend fun sendAudio(pcm16k: ByteArray) {}
                    override suspend fun sendVideoFrame(jpeg: ByteArray) {}
                    override suspend fun sendText(text: String) {}
                    override suspend fun close() {}
                }
            },
        )
        val ch3 = RustCoreGateway(fake3).liveConnect(AuthContext(apiKey = "k"), LiveConfig("gemini-3.8-live"))
        val collected3 = async { ch3.events.toList() }
        testScheduler.runCurrent()
        ch3.close()
        assertEquals(emptyList<LiveEvent>(), collected3.await())
    }

    @Test
    fun forwardsManualActivityDetectionAndSignals() = runTest {
        var seenManual = false
        val calls = mutableListOf<String>()
        var failClosed = false
        val fake = FakeNativeBridge(
            onLiveConnect = { _, cfg, _, _ ->
                seenManual = cfg.manualActivityDetection
                object : NativeLiveChannel {
                    override val supportsManualActivity: Boolean = cfg.manualActivityDetection
                    override suspend fun sendAudio(pcm16k: ByteArray) {}
                    override suspend fun sendVideoFrame(jpeg: ByteArray) {}
                    override suspend fun sendText(text: String) {}
                    override suspend fun beginActivity() {
                        if (failClosed) throw CoreException.Network("live session is closed")
                        if (!cfg.manualActivityDetection) {
                            throw CoreException.BadRequest("manual disabled")
                        }
                        calls += "begin"
                    }
                    override suspend fun endActivity() {
                        if (failClosed) throw CoreException.Network("live session is closed")
                        if (!cfg.manualActivityDetection) {
                            throw CoreException.BadRequest("manual disabled")
                        }
                        calls += "end"
                    }
                    override suspend fun close() {
                        failClosed = true
                    }
                }
            },
        )
        val gw = RustCoreGateway(fake)
        val autoCh = gw.liveConnect(AuthContext(apiKey = "k"), LiveConfig("gemini-4-live"))
        assertFalse(seenManual)
        assertFalse(autoCh.supportsManualActivity)
        try {
            autoCh.beginActivity()
            fail("expected BadRequest")
        } catch (_: CoreError.BadRequest) {
        }

        val manualCh = gw.liveConnect(
            AuthContext(apiKey = "k"),
            LiveConfig("gemini-4-live", manualActivityDetection = true),
        )
        assertTrue(seenManual)
        assertTrue(manualCh.supportsManualActivity)
        manualCh.beginActivity()
        manualCh.endActivity()
        assertEquals(listOf("begin", "end"), calls)

        manualCh.close()
        try {
            manualCh.beginActivity()
            fail("expected Network after close")
        } catch (_: CoreError.Network) {
        }
    }

    @Test
    fun mapsAllEnumVariantsAndMarkdownNodes() {
        for (lvl in ThinkingLevel.entries) {
            assertEquals(lvl, lvl.toFfi().toContract())
        }
        for (res in MediaResolution.entries) {
            assertEquals(res, res.toFfi().toContract())
        }
        assertTrue(FfiLiveEvent.AudioChunk(byteArrayOf(1)).toContract() is LiveEvent.AudioChunk)
        assertEquals(LiveEvent.Interrupted, FfiLiveEvent.Interrupted.toContract())
        assertEquals(LiveEvent.TurnComplete, FfiLiveEvent.TurnComplete.toContract())

        val link = FfiMdInline.Link("https://e", listOf(FfiMdInline.Italic(listOf(FfiMdInline.Text("t"))))).toContract()
        assertTrue(link is MdInline.Link && link.children.single() is MdInline.Italic)
        val para = FfiMdBlock.Paragraph(listOf(FfiMdInline.Text("p"))).toContract()
        assertTrue(para is MdBlock.Paragraph)
        val code = FfiMdBlock.CodeBlock("kt", "val x = 1", true).toContract()
        assertTrue(code is MdBlock.CodeBlock && code.closed)
        val quote = FfiMdBlock.Quote(listOf(FfiMdBlock.Rule)).toContract()
        assertTrue(quote is MdBlock.Quote)
    }

    @Test
    fun mapsModelInfoCapabilities() {
        val a = FfiModelInfo(
            id = "m-a",
            displayName = "A",
            description = null,
            inputTokenLimit = null,
            outputTokenLimit = null,
            supportsThinking = true,
            supportsMultimodal = true,
            isMedia = false,
            isFast = true,
            supportsThinkingLevels = true,
            supportsThinkingBudget = false,
            supportsTools = true,
            supportsMediaResolution = false,
            supportsSafetySettings = true,
            supportsLive = true,
        ).toContract()
        assertTrue(a.supportsThinkingLevels)
        assertFalse(a.supportsThinkingBudget)
        assertTrue(a.supportsTools)
        assertFalse(a.supportsMediaResolution)
        assertTrue(a.supportsSafetySettings)
        assertTrue(a.supportsLive)

        val b = FfiModelInfo(
            id = "m-b",
            displayName = "B",
            description = "desc",
            inputTokenLimit = 10,
            outputTokenLimit = 5,
            supportsThinking = true,
            supportsMultimodal = false,
            isMedia = false,
            isFast = false,
            supportsThinkingLevels = false,
            supportsThinkingBudget = true,
            supportsTools = false,
            supportsMediaResolution = true,
            supportsSafetySettings = false,
            supportsLive = false,
        ).toContract()
        assertFalse(b.supportsThinkingLevels)
        assertTrue(b.supportsThinkingBudget)
        assertFalse(b.supportsTools)
        assertTrue(b.supportsMediaResolution)
        assertFalse(b.supportsSafetySettings)
        assertFalse(b.supportsLive)
    }

    @Test
    fun guardLiveSendMapsClosedAndDestroyedHandleToNetwork() {
        val open = AtomicBoolean(false)
        var ran = false
        guardLiveSend(open) { ran = true }
        assertTrue(ran)

        try {
            guardLiveSend(AtomicBoolean(true)) { fail("must not run when closed") }
            fail("expected CoreException.Network")
        } catch (e: CoreException.Network) {
            assertTrue(e.detail.contains("closed"))
        }

        val racing = AtomicBoolean(false)
        try {
            guardLiveSend(racing) {
                racing.set(true)
                throw IllegalStateException("Handle has already been destroyed")
            }
            fail("expected CoreException.Network on concurrent destroy")
        } catch (e: CoreException.Network) {
            assertTrue(e.detail.contains("closed"))
        }

        try {
            guardLiveSend(AtomicBoolean(false)) { throw IllegalStateException("unrelated") }
            fail("expected IllegalStateException to propagate when open")
        } catch (e: IllegalStateException) {
            assertEquals("unrelated", e.message)
        }
    }

    private class FakeNativeBridge(
        private val onStream: (
            (FfiAuthContext, FfiGenerateRequest, (FfiStreamEvent) -> Unit, (CoreException) -> Unit, () -> Unit) -> TaskCanceller
        )? = null,
        private val onUpload: (
            (FfiAuthContext, String, String, String, (FfiUploadEvent) -> Unit, (CoreException) -> Unit, () -> Unit) -> TaskCanceller
        )? = null,
        private val onMedia: (
            (FfiAuthContext, FfiMediaRequest, (FfiMediaEvent) -> Unit, (CoreException) -> Unit, () -> Unit) -> TaskCanceller
        )? = null,
        private val onLiveConnect: (
            (FfiAuthContext, FfiLiveConfig, (FfiLiveEvent) -> Unit, () -> Unit) -> NativeLiveChannel
        )? = null,
    ) : NativeBridge {
        private var lastPrompt: FfiStudioPrompt? = null

        override fun startStreamGenerate(
            auth: FfiAuthContext,
            req: FfiGenerateRequest,
            onEvent: (FfiStreamEvent) -> Unit,
            onError: (CoreException) -> Unit,
            onComplete: () -> Unit,
        ): TaskCanceller = onStream?.invoke(auth, req, onEvent, onError, onComplete)
            ?: object : TaskCanceller {
                override fun cancel() {}
            }.also { onComplete() }

        override suspend fun generate(auth: FfiAuthContext, req: FfiGenerateRequest): FfiGenerateResult {
            lastPrompt = FfiStudioPrompt(
                title = "T",
                systemInstruction = "S",
                settings = req.settings,
                model = "gemini-3.8-flash",
                chunks = listOf(uniffi.aistudio_core.FfiStudioChunk("user", "x", false, emptyList())),
                extraJson = "{\"k\":1}",
            )
            return FfiGenerateResult(
                contents = listOf(FfiContent("model", req.contents.first().parts)),
                usage = FfiUsageInfo(1, 2, 0, 3),
                citations = emptyList(),
                interactionId = "id-1",
            )
        }

        override suspend fun countTokens(auth: FfiAuthContext, req: FfiGenerateRequest) = FfiTokenCount(99)
        override fun estimateTokensLocal(text: String) = 7
        override suspend fun listModels(auth: FfiAuthContext) = listOf(
            FfiModelInfo(
                id = "gemini-4-argon",
                displayName = "Argon",
                description = null,
                inputTokenLimit = 1000,
                outputTokenLimit = 500,
                supportsThinking = true,
                supportsMultimodal = true,
                isMedia = false,
                isFast = true,
                supportsThinkingLevels = true,
                supportsThinkingBudget = false,
                supportsTools = true,
                supportsMediaResolution = true,
                supportsSafetySettings = true,
                supportsLive = false,
            ),
        )

        override fun startUploadFile(
            auth: FfiAuthContext,
            localPath: String,
            mimeType: String,
            displayName: String,
            onEvent: (FfiUploadEvent) -> Unit,
            onError: (CoreException) -> Unit,
            onComplete: () -> Unit,
        ): TaskCanceller = onUpload?.invoke(auth, localPath, mimeType, displayName, onEvent, onError, onComplete)
            ?: object : TaskCanceller {
                override fun cancel() {}
            }.also {
                onEvent(FfiUploadEvent.Progress(5, 10))
                onEvent(FfiUploadEvent.Done("https://f", mimeType, "files/1"))
                onComplete()
            }

        override suspend fun liveConnect(
            auth: FfiAuthContext,
            config: FfiLiveConfig,
            onEvent: (FfiLiveEvent) -> Unit,
            onClosed: () -> Unit,
        ): NativeLiveChannel = onLiveConnect!!.invoke(auth, config, onEvent, onClosed)

        override fun startGenerateMedia(
            auth: FfiAuthContext,
            req: FfiMediaRequest,
            onEvent: (FfiMediaEvent) -> Unit,
            onError: (CoreException) -> Unit,
            onComplete: () -> Unit,
        ): TaskCanceller = onMedia?.invoke(auth, req, onEvent, onError, onComplete)
            ?: object : TaskCanceller {
                override fun cancel() {}
            }.also {
                onEvent(FfiMediaEvent.Progress(0.5f))
                onEvent(FfiMediaEvent.Result("audio/wav", byteArrayOf(1, 2)))
                onComplete()
            }

        override suspend fun driveFindStudioFolder(auth: FfiAuthContext) = "folder-1"
        override suspend fun driveList(auth: FfiAuthContext, folderId: String, pageToken: String?) =
            FfiDriveListPage(listOf(FfiDriveFileMeta("f1", "n", "2026-12-17T00:00:00Z", "application/json")), "tok-2")
        override suspend fun driveReadPrompt(auth: FfiAuthContext, fileId: String) = lastPrompt!!
        override suspend fun driveWritePrompt(
            auth: FfiAuthContext,
            fileId: String?,
            folderId: String,
            name: String,
            prompt: FfiStudioPrompt,
        ) = FfiDriveFileMeta("f1", name, "2026-12-17T00:00:00Z", "application/json")
        override suspend fun driveRename(auth: FfiAuthContext, fileId: String, newName: String) {}
        override suspend fun driveDelete(auth: FfiAuthContext, fileId: String) {}
        override fun parsePromptJson(json: String) = lastPrompt!!
        override fun serializePromptJson(prompt: FfiStudioPrompt) = prompt.extraJson
        override fun newMarkdownStream(): NativeMarkdownStream {
            val sample = listOf(
                FfiMdBlock.Heading(1, listOf(FfiMdInline.Bold(listOf(FfiMdInline.Text("hi"))))),
                FfiMdBlock.Table(
                    header = listOf(FfiMdInlineList(listOf(FfiMdInline.Text("A")))),
                    rows = listOf(FfiMdTableRow(listOf(FfiMdInlineList(listOf(FfiMdInline.Code("1")))))),
                ),
                FfiMdBlock.ListBlock(false, listOf(FfiMdBlockList(listOf(FfiMdBlock.Rule)))),
                FfiMdBlock.MathBlock("x^2"),
                FfiMdBlock.Rule,
            )
            return object : NativeMarkdownStream {
                override fun append(chunk: String) = sample
                override fun finish() = sample
            }
        }
        override fun encrypt(masterKey: ByteArray, plain: ByteArray) = plain.reversedArray()
        override fun decrypt(masterKey: ByteArray, sealed: ByteArray) = sealed.reversedArray()
        override fun sha256Hex(data: ByteArray) = "deadbeef"
    }
}
