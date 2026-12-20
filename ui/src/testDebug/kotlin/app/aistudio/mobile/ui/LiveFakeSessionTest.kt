package app.aistudio.mobile.ui

import android.Manifest
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.LiveConfig
import app.aistudio.mobile.contract.LiveEvent
import app.aistudio.mobile.contract.ModelInfo
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Assert.fail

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

    @Test fun latePermissionRequiresTheSameAvailableLiveConfiguration() {
        val model = ModelInfo("live", "Live", null, null, null, false, false, false, false, supportsLive = true)
        val requested = LiveConfig("live", withVideo = true, voiceName = "Kore")
        assertTrue(liveRequestStillValid(requested, requested, listOf(model)))
        assertFalse(liveRequestStillValid(requested, null, listOf(model)))
        assertFalse(liveRequestStillValid(requested, requested.copy(withVideo = false), listOf(model)))
        assertFalse(liveRequestStillValid(requested, requested.copy(voiceName = "Puck"), listOf(model)))
        assertFalse(liveRequestStillValid(requested, requested.copy(manualActivityDetection = true), listOf(model)))
        assertFalse(liveRequestStillValid(requested, requested, emptyList()))
        assertFalse(liveRequestStillValid(requested, requested, listOf(model.copy(supportsLive = false))))
    }

    @Test fun permissionLauncherFailureIsRecoverable() {
        assertTrue(launchLivePermissions { })
        assertFalse(launchLivePermissions { throw SecurityException("blocked") })
        assertFalse(launchLivePermissions { throw android.content.ActivityNotFoundException("missing") })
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
    @Test fun fakeAudioReturnsSyntheticPcmOnlyWhenResponseAudioIsEnabled() = runBlocking {
        val live = FakeUiDependencies(CatalogScenario.NORMAL).live
        val audio = live.start(LiveConfig(model = "demo-live", responseAudio = true))
        audio.sendAudio(byteArrayOf(0, 0, 1, 0))
        val event = audio.events.first() as LiveEvent.AudioChunk
        assertEquals(960, event.pcm24k.size)
        assertTrue(event.pcm24k.any { it != 0.toByte() })
        audio.close()

        val silent = live.start(LiveConfig(model = "demo-live", responseAudio = false))
        silent.sendAudio(byteArrayOf(0, 0))
        silent.sendText("Test")
        assertEquals(LiveEvent.Transcript("Test", fromUser = true), silent.events.first())
        silent.close()
    }

    @Test fun fakeBinaryInputsValidateAndNeverCreateFakeTranscripts() = runBlocking {
        val live = FakeUiDependencies(CatalogScenario.NORMAL).live
        val channel = live.start(LiveConfig(model = "demo-live", withVideo = true, responseAudio = false))
        for (bad in listOf(byteArrayOf(), byteArrayOf(1))) {
            try { channel.sendAudio(bad); fail("expected invalid PCM") } catch (_: CoreError.BadRequest) { }
        }
        try { channel.sendVideoFrame(byteArrayOf()); fail("expected empty frame rejection") } catch (_: CoreError.BadRequest) { }
        channel.sendVideoFrame(byteArrayOf(1, 2, 3))
        channel.sendText("After frame")
        assertEquals(LiveEvent.Transcript("After frame", fromUser = true), channel.events.first())
        channel.close()
        val noCamera = live.start(LiveConfig(model = "demo-live", withVideo = false))
        try { noCamera.sendVideoFrame(byteArrayOf(1)); fail("video was not enabled") } catch (_: CoreError.BadRequest) { }
        noCamera.close()
        try { noCamera.sendAudio(byteArrayOf(0, 0)); fail("closed channel accepted audio") } catch (_: CoreError.BadRequest) { }
        try { channel.sendVideoFrame(byteArrayOf(1)); fail("closed channel accepted video") } catch (_: CoreError.BadRequest) { }
    }

    @Test fun fakeBinaryFailuresReportNetworkErrorAndClose() = runBlocking {
        for (video in listOf(false, true)) {
            val live = FakeUiDependencies(CatalogScenario.FAILURE).live
            val channel = live.start(LiveConfig(model = "demo-live", withVideo = video))
            if (video) channel.sendVideoFrame(byteArrayOf(1)) else channel.sendAudio(byteArrayOf(0, 0))
            val events = channel.events.toList()
            assertEquals(1, events.size)
            assertTrue((events.single() as LiveEvent.Failed).error is CoreError.Network)
            channel.close()
        }
    }

    @Test fun manualFakeRequiresPairedActivityForAudioAndRejectsClosedChannel() = runBlocking {
        val live = FakeUiDependencies(CatalogScenario.NORMAL).live
        val channel = live.start(LiveConfig(model = "demo-live", manualActivityDetection = true))
        assertTrue(channel.supportsManualActivity)
        try { channel.sendAudio(byteArrayOf(0, 0)); fail("Expected manual activity requirement") } catch (_: CoreError.BadRequest) { }
        channel.beginActivity()
        channel.beginActivity()
        channel.sendAudio(byteArrayOf(0, 0))
        assertTrue(channel.events.first() is LiveEvent.AudioChunk)
        channel.endActivity()
        channel.endActivity()
        try { channel.sendAudio(byteArrayOf(0, 0)); fail("Expected closed turn rejection") } catch (_: CoreError.BadRequest) { }
        channel.close()
        try { channel.beginActivity(); fail("Expected closed channel rejection") } catch (_: CoreError.Network) { }
        val automatic = live.start(LiveConfig(model = "demo-live"))
        assertFalse(automatic.supportsManualActivity)
        try { automatic.beginActivity(); fail("Expected unsupported rejection") } catch (_: CoreError.BadRequest) { }
        automatic.close()
    }

}
