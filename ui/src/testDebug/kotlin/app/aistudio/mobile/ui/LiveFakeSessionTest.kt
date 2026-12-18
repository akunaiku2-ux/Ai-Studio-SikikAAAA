package app.aistudio.mobile.ui

import android.Manifest
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.LiveConfig
import app.aistudio.mobile.contract.LiveEvent
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveFakeSessionTest {
    @Test fun transcriptRetainsLatest200LinesAndClearsInterruptionOnNextLine() {
        var state = LiveTranscript().apply(LiveEvent.Interrupted)
        assertTrue(state.interrupted)
        repeat(205) { state = state.apply(LiveEvent.Transcript("line $it", fromUser = it % 2 == 0)) }
        assertFalse(state.interrupted)
        assertEquals(200, state.lines.size)
        assertEquals("line 5", state.lines.first().text)
        assertEquals("line 204", state.lines.last().text)
        assertTrue(state.lines.last().fromUser)
    }

    @Test fun failurePreservesPartialTranscriptAndTurnCompleteDoesNotEraseIt() {
        val error = CoreError.Network("offline")
        val partial = LiveEvent.Transcript("partial response", fromUser = false)
        val result = LiveTranscript().apply(partial).apply(LiveEvent.Failed(error)).apply(LiveEvent.TurnComplete)
        assertEquals(listOf(partial), result.lines)
        assertSame(error, result.failure)
    }

    @Test fun permissionsOnlyIncludeCameraWhenVideoIsEnabled() {
        assertEquals(listOf(Manifest.permission.RECORD_AUDIO), livePermissions(false))
        assertEquals(listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA), livePermissions(true))
    }

    @Test fun fakeLiveProducesOrderedTwoWayTranscriptAndTurnCompletion() = runBlocking {
        val channel = FakeUiDependencies(CatalogScenario.NORMAL).live.start(LiveConfig(model = "demo-chat", voiceName = "Kore"))
        try {
            channel.sendText("Halo")
            assertEquals(listOf(
                LiveEvent.Transcript("Halo", fromUser = true),
                LiveEvent.Transcript("Demo Kore: Halo", fromUser = false),
                LiveEvent.TurnComplete,
            ), channel.events.take(3).toList())
        } finally {
            channel.close()
        }
    }

    @Test fun fakeLiveFailureKeepsUserLineBeforeErrorAndCompletes() = runBlocking {
        val channel = FakeUiDependencies(CatalogScenario.FAILURE).live.start(LiveConfig(model = "demo-chat"))
        try {
            channel.sendText("Halo")
            val events = channel.events.toList()
            assertEquals(2, events.size)
            assertEquals(LiveEvent.Transcript("Halo", fromUser = true), events[0])
            assertTrue((events[1] as LiveEvent.Failed).error is CoreError.Network)
        } finally {
            channel.close()
        }
    }
}
