package app.aistudio.mobile.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/** Non-sensitive, process-local indication only; this is not a durable cleanup queue. */
internal object DraftCleanupNotice {
    private val sequence = AtomicLong()
    private val pending = MutableStateFlow(0L)
    val current = pending.asStateFlow()

    fun report() {
        // Serialize publication with acknowledgement so an older dismissal cannot
        // hide a newly reported failure. No account identifiers or draft text.
        synchronized(this) { pending.value = sequence.incrementAndGet() }
    }

    fun dismiss(observed: Long) {
        synchronized(this) { if (observed != 0L && pending.value == observed) pending.value = 0L }
    }
}
