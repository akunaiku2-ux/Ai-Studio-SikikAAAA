package app.aistudio.mobile.ui

import android.Manifest
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.LiveEvent
import org.junit.Assert.*
import org.junit.Test

class LiveTranscriptTest {
    @Test fun onlyCameraModeRequestsCameraPermission() {
        assertEquals(listOf(Manifest.permission.RECORD_AUDIO), livePermissions(false))
        assertEquals(listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA), livePermissions(true))
    }

    @Test fun keepsTranscriptAndIndicatesInterruptionAndFailure() {
        val line = LiveEvent.Transcript("Halo", fromUser = true)
        val error = CoreError.Network("offline")
        val timeline = LiveTranscript().apply(line).apply(LiveEvent.Interrupted).apply(LiveEvent.Failed(error))
        assertEquals(listOf(line), timeline.lines)
        assertTrue(timeline.interrupted)
        assertSame(error, timeline.failure)
        assertFalse(timeline.apply(LiveEvent.Transcript("Lanjut", false)).interrupted)
    }
}
