package app.aistudio.mobile.ui

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardCopyTest {
    @Test fun reportsSuccessUnavailableServiceAndFailuresWithoutLeakingDetails() {
        assertTrue(tryClipboardCopy { true })
        assertFalse(tryClipboardCopy { false })
        assertFalse(tryClipboardCopy { throw SecurityException("sensitive clipboard detail") })
        assertFalse(tryClipboardCopy { throw IllegalStateException("service unavailable") })
    }

    @Test fun doesNotSwallowCancellation() {
        assertThrows(CancellationException::class.java) {
            tryClipboardCopy { throw CancellationException("cancel") }
        }
    }
}
