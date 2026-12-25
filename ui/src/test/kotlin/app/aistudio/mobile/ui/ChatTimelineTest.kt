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

    private fun msg(id: String, text: String, streaming: Boolean = true) = ChatMessage(
        id = id, sessionId = "session", role = "model", parts = listOf(Part.Text(text)),
        usage = null, citations = emptyList(), createdAtMillis = 1, isStreaming = streaming,
    )

    @Test fun visibleKeepsHistoryOrderWithPendingReplacementInPlace() {
        val a = msg("a", "A"); val b = msg("b", "B"); val c = msg("c", "C")
        val bNewer = msg("b", "B-maple")
        val state = ChatTimeline(history = listOf(a, b))
            .apply(ChatUiEvent.Message(c))
            .apply(ChatUiEvent.Message(bNewer))
        // Kunci duplikat mempertahankan posisi aslinya: b tetap di tengah,
        // tetapi dengan isi pending yang lebih baru; c menyusul di akhir.
        assertEquals(listOf(a, bNewer, c), state.visible)
        assertEquals(listOf(c, bNewer), state.pending)
    }

    @Test fun finishEndsStreamingForEveryPendingMessage() {
        val state = ChatTimeline(history = listOf(msg("a", "A", streaming = false)))
            .apply(ChatUiEvent.Message(msg("b", "B")))
            .apply(ChatUiEvent.Message(msg("c", "C")))
            .finish()
        assertTrue(state.visible.all { !it.isStreaming })
        assertEquals(listOf("A", "B", "C"), state.visible.map { (it.parts.single() as Part.Text).text })
    }

    @Test fun failureWithAlreadyCommittedPartialPrunesOverlayButKeepsError() {
        val final = msg("m", "Complete", streaming = false)
        val partial = msg("m", "Complete", streaming = true)
        val error = CoreError.Network("offline")
        val state = ChatTimeline(history = listOf(final))
            .apply(ChatUiEvent.Failure(error, partial))
        assertTrue(state.pending.isEmpty())
        assertEquals(listOf(final), state.visible)
        assertSame(error, state.error)
    }

    @Test fun streamingErrorSurvivesLaterMessageUntilTimelineReplaced() {
        val error = CoreError.Timeout()
        val failed = ChatTimeline().apply(ChatUiEvent.Failure(error, null))
        val after = failed.apply(ChatUiEvent.Message(msg("m", "baru")))
        assertSame(error, after.error)
        assertEquals(listOf("baru"), after.visible.map { (it.parts.single() as Part.Text).text })
    }

}
