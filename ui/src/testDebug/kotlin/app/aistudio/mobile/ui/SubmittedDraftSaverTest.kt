package app.aistudio.mobile.ui

import android.os.Bundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubmittedDraftSaverTest {
    private val version = "a672ea8d-8aa4-4c54-9fa3-2c68702f3391"
    private fun state() = Bundle().apply {
        putString("session", "session")
        putString("token", "token")
        putString("version", version)
    }

    @Test fun restoredMetadataDoesNotContainDraftOrFiles() {
        val restored = SubmittedDraftSaver.restore(state())
        assertEquals(SubmittedDraft(null, emptyList(), "session", "token", version), restored)
    }

    @Test fun missingMalformedOrOversizedMetadataFailsClosed() {
        assertNull(SubmittedDraftSaver.restore(Bundle()))
        assertNull(SubmittedDraftSaver.restore(state().apply { remove("version") }))
        assertNull(SubmittedDraftSaver.restore(state().apply { putLong("version", 0) }))
        assertNull(SubmittedDraftSaver.restore(state().apply { putString("version", "invalid") }))
        assertNull(SubmittedDraftSaver.restore(state().apply { putString("token", "") }))
        assertNull(SubmittedDraftSaver.restore(state().apply { putString("session", "s".repeat(257)) }))
    }
}
