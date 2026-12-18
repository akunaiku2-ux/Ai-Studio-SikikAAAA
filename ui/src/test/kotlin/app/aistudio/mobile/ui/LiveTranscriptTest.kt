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

    @Test fun liveErrorsOfferActionableMessagesWithoutExposingDetails() {
        assertEquals(R.string.chat_auth_error, liveErrorMessage(CoreError.Unauthorized("secret")))
        assertEquals(R.string.chat_auth_error, liveErrorMessage(CoreError.Forbidden("secret")))
        assertEquals(R.string.chat_network_error, liveErrorMessage(CoreError.Network("secret")))
        assertEquals(R.string.chat_network_error, liveErrorMessage(CoreError.Timeout()))
        assertEquals(R.string.chat_quota_error, liveErrorMessage(CoreError.RateLimited(30)))
        assertEquals(R.string.live_connection_error, liveErrorMessage(CoreError.BadRequest("secret")))
        assertEquals(R.string.live_connection_error, liveErrorMessage(IllegalStateException("secret")))
    }

}
