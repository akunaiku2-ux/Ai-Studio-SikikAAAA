package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ChatMessage
import app.aistudio.mobile.contract.MediaRequest
import app.aistudio.mobile.contract.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

// Pembangunan MediaRequest dari formulir media dan observasi durasi
// thinking di klien: gerbang validasinya sebelumnya tanpa tes langsung.
class MediaRequestAndThinkingTest {

    private fun request(
        mode: MediaMode = MediaMode.IMAGE,
        model: String? = "model-x",
        prompt: String = " kucing oranye ",
        aspectRatio: String = "16:9",
        multiSpeaker: Boolean = false,
        first: Pair<String, String> = "Ana" to "voice-a",
        second: Pair<String, String> = "Bima" to "voice-b",
    ) = buildMediaRequest(mode, model, prompt, aspectRatio, multiSpeaker, first, second)

    @Test fun mediaRequestRejectsBlankModelOrPrompt() {
        assertNull(request(model = null))
        assertNull(request(model = "  "))
        assertNull(request(prompt = "   "))
        assertNull(request(mode = MediaMode.MUSIC, prompt = ""))
        assertNull(request(mode = MediaMode.SPEECH, model = ""))
    }

    @Test fun mediaRequestValidatesAspectRatioPerMode() {
        assertEquals(MediaRequest.Image("model-x", "kucing oranye", "16:9"), request())
        assertEquals(MediaRequest.Image("model-x", "kucing oranye", "1:1"), request(aspectRatio = "1:1"))
        assertNull(request(aspectRatio = "2:1"))
        assertEquals(
            MediaRequest.Video("model-x", "kucing oranye", "9:16"),
            request(mode = MediaMode.VIDEO, aspectRatio = "9:16"),
        )
        assertNull(request(mode = MediaMode.VIDEO, aspectRatio = "1:1"))
        assertEquals(
            MediaRequest.Music("model-x", "kucing oranye"),
            request(mode = MediaMode.MUSIC, aspectRatio = "apa-saja"),
        )
    }

    @Test fun speechRequestRequiresDistinctSpeakersWhenMultiSpeaker() {
        assertEquals(
            MediaRequest.Speech("model-x", "kucing oranye", listOf("" to "voice-a")),
            request(mode = MediaMode.SPEECH),
        )
        assertEquals(
            MediaRequest.Speech("model-x", "kucing oranye", listOf("Ana" to "voice-a", "Bima" to "voice-b")),
            request(mode = MediaMode.SPEECH, multiSpeaker = true, first = " Ana " to "voice-a"),
        )
        assertNull(request(mode = MediaMode.SPEECH, multiSpeaker = true, first = "Ana" to "v", second = "ana" to "w"))
        assertNull(request(mode = MediaMode.SPEECH, multiSpeaker = true, first = " " to "v"))
        assertNull(request(mode = MediaMode.SPEECH, multiSpeaker = true, second = "" to "w"))
    }

    private fun message(role: String = "model", parts: List<Part>, streaming: Boolean, id: String = "m1") =
        ChatMessage(id, "s1", role, parts, null, emptyList(), 0L, streaming)

    private fun thought(text: String = "berpikir") = Part.Text(text, isThought = true)
    private fun answer(text: String = "jawaban") = Part.Text(text, isThought = false)

    @Test fun thinkingObservationStartsOnlyForStreamingThought() {
        val empty = emptyMap<String, ThinkingObservation>()
        assertSame(empty, observeThinking(empty, message(role = "user", parts = listOf(thought()), streaming = true), now = 100))
        assertSame(empty, observeThinking(empty, message(parts = listOf(thought()), streaming = false), now = 100))
        assertSame(empty, observeThinking(empty, message(parts = listOf(thought("")), streaming = true), now = 100))
        assertSame(empty, observeThinking(empty, message(parts = listOf(answer()), streaming = true), now = 100))

        val started = observeThinking(empty, message(parts = listOf(thought()), streaming = true), now = 100)
        assertEquals(ThinkingObservation(startedAt = 100), started.getValue("m1"))
    }

    @Test fun thinkingObservationEndsOnAnswerOrStreamEndExactlyOnce() {
        val started = mapOf("m1" to ThinkingObservation(startedAt = 100))
        val withAnswer = observeThinking(started, message(parts = listOf(thought(), answer()), streaming = true), now = 250)
        assertEquals(ThinkingObservation(startedAt = 100, endedAt = 250), withAnswer.getValue("m1"))

        // Sudah berakhir: tidak pernah ditulis ulang oleh snapshot berikutnya.
        assertSame(
            withAnswer,
            observeThinking(withAnswer, message(parts = listOf(thought(), answer()), streaming = false), now = 900),
        )

        // Stream berakhir tanpa part jawaban non-thought: tetap diakhiri pada now.
        val endedByStreamEnd = observeThinking(started, message(parts = listOf(thought()), streaming = false), now = 500)
        assertEquals(ThinkingObservation(startedAt = 100, endedAt = 500), endedByStreamEnd.getValue("m1"))

        // Masih streaming dan belum ada jawaban: observasi berjalan apa adanya.
        assertSame(started, observeThinking(started, message(parts = listOf(thought()), streaming = true), now = 300))
    }

    @Test fun thinkingElapsedClampsAtZero() {
        assertEquals(150L, ThinkingObservation(startedAt = 100).elapsed(now = 250))
        assertEquals(0L, ThinkingObservation(startedAt = 100).elapsed(now = 50))
        assertEquals(40L, ThinkingObservation(startedAt = 100, endedAt = 140).elapsed(now = 999))
    }
}
