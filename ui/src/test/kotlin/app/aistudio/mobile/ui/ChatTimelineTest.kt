package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ChatMessage
import app.aistudio.mobile.contract.ChatUiEvent
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.Part
import org.junit.Assert.*
import org.junit.Test

class ChatTimelineTest {
    private fun message(text: String, streaming: Boolean = true) = ChatMessage(
        id = "message", sessionId = "session", role = "model", parts = listOf(Part.Text(text)),
        usage = null, citations = emptyList(), createdAtMillis = 1, isStreaming = streaming,
    )

    @Test fun streamedSnapshotsReplaceByIdWithoutDuplicateRows() {
        val first = message("Hal")
        val next = message("Halo")
        val state = ChatTimeline().apply(ChatUiEvent.Message(first)).apply(ChatUiEvent.Message(next))
        assertEquals(listOf(next), state.reconcile(listOf(first)).visible)
        assertTrue(state.reconcile(listOf(next)).pending.isEmpty())
    }

    @Test fun failureKeepsPartialResponseAndEndsProgress() {
        val partial = message("Jawaban belum lengkap")
        val error = CoreError.Network("offline")
        val state = ChatTimeline().apply(ChatUiEvent.Failure(error, partial))
        assertEquals(listOf(partial.copy(isStreaming = false)), state.visible)
        assertSame(error, state.error)
    }

    @Test fun finishingWithoutFinalEventKeepsLatestText() {
        val partial = message("Respons dihentikan")
        val state = ChatTimeline().apply(ChatUiEvent.Message(partial)).finish()
        assertEquals(listOf(partial.copy(isStreaming = false)), state.visible)
    }

    @Test fun failureWithoutPartialDoesNotDiscardExistingText() {
        val partial = message("Respons")
        val state = ChatTimeline().apply(ChatUiEvent.Message(partial))
            .apply(ChatUiEvent.Failure(CoreError.Timeout(), null))
        assertEquals(listOf(partial.copy(isStreaming = false)), state.visible)
    }
    @Test fun historyAlreadyContainingEventDoesNotLeaveRedundantOverlay() {
        val final = message("Complete", streaming = false)
        val state = ChatTimeline().reconcile(listOf(final)).apply(ChatUiEvent.Message(final))
        assertTrue(state.pending.isEmpty())
        assertEquals(listOf(final), state.visible)
    }

    @Test fun finishingPrunesOverlayAlreadyCommittedAsFinal() {
        val streaming = message("Complete", streaming = true)
        val final = streaming.copy(isStreaming = false)
        val state = ChatTimeline().apply(ChatUiEvent.Message(streaming)).reconcile(listOf(final)).finish()
        assertTrue(state.pending.isEmpty())
        assertEquals(listOf(final), state.visible)
    }

    @Test fun eventNewerThanHistoryKeepsItsOverlay() {
        val old = message("Part")
        val next = message("Partial")
        val state = ChatTimeline().reconcile(listOf(old)).apply(ChatUiEvent.Message(next))
        assertEquals(listOf(next), state.pending)
        assertEquals(listOf(next), state.visible)
    }

}
