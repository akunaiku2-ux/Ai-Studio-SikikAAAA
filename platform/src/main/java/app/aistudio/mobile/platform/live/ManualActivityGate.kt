package app.aistudio.mobile.platform.live

import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.LiveChannel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Serializes manual turn boundaries with audio sent by the microphone and callers. */
internal class ManualActivityGate(
    private val channel: LiveChannel,
    private val manual: Boolean,
    private val isClosed: () -> Boolean,
    private val onBegin: () -> Unit,
    private val onEnd: () -> Unit,
) {
    private val mutex = Mutex()
    // A read begun outside a turn, or spanning a turn boundary, must be discarded.
    @Volatile private var epoch: Long = 0
    @Volatile private var active = false

    fun recordingEpoch(): Long? = if (!manual) 0 else if (active) epoch else null

    suspend fun begin() = mutex.withLock {
        ensureOpen()
        val starting = manual && !active
        if (starting && channel.supportsManualActivity) onBegin()
        try {
            channel.beginActivity()
        } catch (e: Throwable) {
            if (starting && channel.supportsManualActivity) onEnd()
            throw e
        }
        if (starting) {
            epoch++
            active = true
        }
        Unit
    }

    suspend fun end() = mutex.withLock {
        ensureOpen()
        // Delegate even when locally idle: the transport owns idempotence and
        // must still report unsupported configurations instead of hiding them.
        channel.endActivity()
        if (manual) {
            active = false
            epoch++
            onEnd()
        }
        Unit
    }

    suspend fun sendCaptured(pcm: ByteArray, capturedEpoch: Long?) = mutex.withLock {
        if (isClosed()) return@withLock
        if (!manual || (capturedEpoch != null && active && capturedEpoch == epoch)) {
            channel.sendAudio(pcm)
        }
        Unit
    }

    suspend fun sendAudio(pcm: ByteArray) = mutex.withLock {
        ensureOpen()
        if (manual && !active) throw CoreError.BadRequest("Audio manual memerlukan aktivitas yang terbuka.")
        channel.sendAudio(pcm)
    }

    private fun ensureOpen() {
        if (isClosed()) throw CoreError.Network("Sesi Live sudah ditutup.")
    }
}
