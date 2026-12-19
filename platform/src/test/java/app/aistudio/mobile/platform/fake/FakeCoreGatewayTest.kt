package app.aistudio.mobile.platform.fake

import app.aistudio.mobile.contract.AuthContext
import app.aistudio.mobile.contract.Content
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.GenerateRequest
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.StreamEvent
import app.aistudio.mobile.contract.StudioChunk
import app.aistudio.mobile.contract.StudioPrompt
import app.aistudio.mobile.contract.ThinkingConfig
import app.aistudio.mobile.contract.ThinkingLevel
import app.aistudio.mobile.contract.ToolsConfig
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FakeCoreGatewayTest {
    private val fake = FakeCoreGateway()
    private val auth = AuthContext(apiKey = "fake-key", driveAccessToken = "fake-token")

    private fun request(model: String = "fake-fast", text: String = "halo dunia") = GenerateRequest(
        model = model,
        contents = listOf(Content("user", listOf(Part.Text(text)))),
        settings = RunSettings(thinking = ThinkingConfig(ThinkingLevel.LOW, includeThoughts = true)),
        tools = ToolsConfig(googleSearch = true),
    )

    @Test
    fun stream_emitsDeltasThoughtGroundingUsage() = runBlocking {
        val events = fake.streamGenerate(auth, request()).toList()
        val text = events.filterIsInstance<StreamEvent.TextDelta>().joinToString("") { it.text }
        assertTrue(text.contains("Balasan fake"))
        assertTrue(events.any { it is StreamEvent.ThoughtDelta })
        assertTrue(events.any { it is StreamEvent.Grounding })
        assertTrue(events.any { it is StreamEvent.Usage })
        assertTrue(events.last() is StreamEvent.Finished)
    }

    @Test
    fun stream_error429_afterPartial() = runBlocking {
        val seen = mutableListOf<StreamEvent>()
        try {
            fake.streamGenerate(auth, request(model = "fake-error-429")).collect { seen.add(it) }
            fail("harusnya RateLimited")
        } catch (e: CoreError.RateLimited) {
            assertEquals(30, e.retryAfterSeconds)
        }
        assertEquals("sebagian ", (seen.single() as StreamEvent.TextDelta).text)
    }

    @Test
    fun listModels_invalidKeyThrowsUnauthorized() = runBlocking {
        try {
            fake.listModels(AuthContext(apiKey = "invalid-key"))
            fail("harusnya Unauthorized")
        } catch (e: CoreError.Unauthorized) {
            assertTrue(e.detail.isNotBlank())
        }
        assertEquals(4, fake.listModels(auth).size)
    }

    @Test
    fun drive_roundtripPreservesExtraJson() = runBlocking {
        val prompt = StudioPrompt(
            title = "Judul", systemInstruction = "sistem", settings = RunSettings(), model = "fake-fast",
            chunks = listOf(StudioChunk("user", "isi", false, listOf(Part.Text("isi")))),
            extraJson = """{"custom":42}""",
        )
        val meta = fake.driveWritePrompt(auth, null, "fake-folder-id", "Judul.json", prompt)
        val read = fake.driveReadPrompt(auth, meta.id)
        assertEquals("""{"custom":42}""", read.extraJson)
        assertEquals("Judul", read.title)
    }

    @Test
    fun encryptDecrypt_roundtripAndTamperFails() {
        val key = "kunci-master-uji".toByteArray()
        val sealed = fake.encrypt(key, "rahasia".toByteArray())
        assertEquals("rahasia", String(fake.decrypt(key, sealed)))
        val tampered = sealed.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex] + 1).toByte()
        var failed = false
        try {
            fake.decrypt(key, tampered)
        } catch (e: Exception) {
            failed = true
        }
        assertTrue(failed)
    }

    @Test
    fun markdownStream_parsesHeadingAndCode() {
        val stream = fake.newMarkdownStream()
        val blocks = stream.append("# Judul\n\n```kotlin\nval x = 1\n```\n\n- satu\n- dua")
        assertEquals(3, blocks.size)
        val finished = stream.finish()
        assertEquals(3, finished.size)
    }

    @Test
    fun liveChannel_recordsInputs() = runBlocking {
        val channel = fake.liveConnect(auth, app.aistudio.mobile.contract.LiveConfig("fake-live"))
        val fakeChannel = channel as FakeLiveChannel
        channel.sendAudio(byteArrayOf(1, 2, 3))
        channel.sendText("halo")
        channel.sendVideoFrame(byteArrayOf(9))
        assertEquals(1, fakeChannel.receivedAudio.size)
        assertEquals(listOf("halo"), fakeChannel.receivedTexts)
        assertEquals(1, fakeChannel.videoFrameCount)
        // Aliran events fake kini terbuka seperti kanal inti sungguhan (D28):
        // ambil dua event awalnya, jangan toList() tanpa batas (menggantung).
        val events = channel.events.take(2).toList()
        assertTrue(events.any { it is app.aistudio.mobile.contract.LiveEvent.Transcript })
    }

    // Treaty 0003 (#176): sinyal aktivitas manual tercatat pada kanal fake
    // bila config mengaktifkan manualActivityDetection.
    @Test
    fun liveChannel_manualActivity_recordsWhenEnabled() = runBlocking {
        val channel = fake.liveConnect(
            auth,
            app.aistudio.mobile.contract.LiveConfig("fake-live", manualActivityDetection = true),
        )
        val fakeChannel = channel as FakeLiveChannel
        assertTrue(channel.supportsManualActivity)

        channel.beginActivity()
        channel.endActivity()

        assertEquals(1, fakeChannel.beginActivityCount)
        assertEquals(1, fakeChannel.endActivityCount)
    }

    // Treaty 0003 (#176): tanpa opt-in config, sinyal ditolak BadRequest
    // (semantik sama dengan default kontrak).
    @Test
    fun liveChannel_manualActivity_throwsBadRequestWhenDisabled() = runBlocking {
        val channel = fake.liveConnect(auth, app.aistudio.mobile.contract.LiveConfig("fake-live"))
        try {
            channel.beginActivity()
            fail("beginActivity tanpa manualActivityDetection harus ditolak")
        } catch (e: CoreError.BadRequest) {
            assertTrue(e.detail.contains("manualActivityDetection"))
        }
    }
}
