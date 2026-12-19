package app.aistudio.mobile.platform.live

import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.LiveChannel
import app.aistudio.mobile.contract.LiveEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ManualActivityGateTest {
    private class Channel : LiveChannel {
        override val events: Flow<LiveEvent> = emptyFlow()
        override val supportsManualActivity = true
        val calls = mutableListOf<String>()
        var beginBarrier: CompletableDeferred<Unit>? = null
        var failBegin = false
        override suspend fun beginActivity() {
            calls.add("begin")
            beginBarrier?.await()
            if (failBegin) throw CoreError.Network("failed")
        }
        override suspend fun endActivity() { calls.add("end") }
        override suspend fun sendAudio(pcm16k: ByteArray) { calls.add("audio:${pcm16k[0]}") }
        override suspend fun sendText(text: String) = Unit
        override suspend fun sendVideoFrame(jpeg: ByteArray) = Unit
        override suspend fun close() = Unit
    }

    @Test fun manualAudioIsBracketedAndOldReadsAreDropped() = runBlocking {
        val channel = Channel()
        var flushes = 0
        val gate = ManualActivityGate(channel, true, { false }, { flushes++ }, {})
        val idleRead = gate.recordingEpoch()
        assertNull(idleRead)
        gate.begin()
        val firstTurn = gate.recordingEpoch()
        gate.sendCaptured(byteArrayOf(1), idleRead)
        gate.sendCaptured(byteArrayOf(2), firstTurn)
        gate.end()
        gate.begin()
        gate.sendCaptured(byteArrayOf(3), firstTurn)
        gate.sendCaptured(byteArrayOf(4), gate.recordingEpoch())
        gate.end()
        assertEquals(listOf("begin", "audio:2", "end", "begin", "audio:4", "end"), channel.calls)
        assertEquals(2, flushes)
    }

    @Test fun commandsSerializeAgainstMicrophoneAndCancellation() = runBlocking {
        val channel = Channel()
        val barrier = CompletableDeferred<Unit>()
        channel.beginBarrier = barrier
        val gate = ManualActivityGate(channel, true, { false }, {}, {})
        val begin = launch(start = CoroutineStart.UNDISPATCHED) { gate.begin() }
        val audio = launch(start = CoroutineStart.UNDISPATCHED) { gate.sendCaptured(byteArrayOf(1), null) }
        val cancelledEnd = launch(start = CoroutineStart.UNDISPATCHED) { gate.end() }
        cancelledEnd.cancelAndJoin()
        barrier.complete(Unit)
        begin.join()
        audio.join()
        gate.sendCaptured(byteArrayOf(2), gate.recordingEpoch())
        gate.end()
        assertEquals(listOf("begin", "audio:2", "end"), channel.calls)
    }

    @Test fun failureClosedAndDefaultMode() = runBlocking {
        val channel = Channel()
        var closed = false
        var undo = 0
        val gate = ManualActivityGate(channel, true, { closed }, {}, { undo++ })
        channel.failBegin = true
        try { gate.begin(); fail("begin must fail") } catch (_: CoreError.Network) { }
        assertEquals(1, undo)
        assertNull(gate.recordingEpoch())
        try { gate.sendAudio(byteArrayOf(1)); fail("idle audio must fail") } catch (_: CoreError.BadRequest) { }
        closed = true
        try { gate.end(); fail("closed session must fail") } catch (_: CoreError.Network) { }
        val auto = ManualActivityGate(channel, false, { false }, {}, {})
        auto.sendCaptured(byteArrayOf(7), auto.recordingEpoch())
        assertEquals(listOf("begin", "audio:7"), channel.calls)
    }

    @Test fun playbackSuppressionEndsAtBoundaryOrActivityEnd() {
        val state = PlaybackInterruptionState()
        state.onActivityBegin()
        assertTrue(state.shouldPlayAudio()) // idle begin must not mute a new response
        state.onActivityBegin()
        assertFalse(state.shouldPlayAudio())
        state.onTurnBoundary()
        assertTrue(state.shouldPlayAudio())
        state.onModelTranscript()
        state.onActivityBegin()
        assertFalse(state.shouldPlayAudio())
        state.onActivityEnd()
        assertTrue(state.shouldPlayAudio())
    }
}
