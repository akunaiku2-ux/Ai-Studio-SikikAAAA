package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ChatMessage
import app.aistudio.mobile.contract.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObservedThinkingTest {
    private fun message(parts: List<Part>, streaming: Boolean, id: String = "m") =
        ChatMessage(id, "s", "model", parts, null, emptyList(), 0, isStreaming = streaming)
    private val thought = Part.Text("thinking", isThought = true)
    private val answer = Part.Text("answer")

    @Test fun measuresFromFirstObservedThoughtUntilFirstAnswer() {
        var state = observeThinking(emptyMap(), message(listOf(thought), true), 1_000)
        assertEquals(500, state.getValue("m").elapsed(1_500))
        state = observeThinking(state, message(listOf(thought, answer), true), 2_500)
        assertEquals(1_500, state.getValue("m").elapsed(5_000))
        assertEquals(state, observeThinking(state, message(listOf(thought, answer), false), 9_000))
    }

    @Test fun finishedOrHistoricalThoughtsDoNotInventAStart() {
        assertTrue(observeThinking(emptyMap(), message(listOf(thought), false), 2_000).isEmpty())
        assertTrue(observeThinking(emptyMap(), message(listOf(answer), true), 2_000).isEmpty())
        assertFalse(observeThinking(emptyMap(), message(listOf(thought), true), 2_000).isEmpty())
    }

    @Test fun finalWithoutAnswerStopsAndElapsedNeverNegative() {
        var state = observeThinking(emptyMap(), message(listOf(thought), true), 2_000)
        assertEquals(0, state.getValue("m").elapsed(1_000))
        state = observeThinking(state, message(listOf(thought), false), 3_000)
        assertEquals(1_000, state.getValue("m").elapsed(8_000))
    }
}
