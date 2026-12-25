package app.aistudio.mobile.ui

import android.os.Bundle
import androidx.compose.runtime.saveable.SaverScope
import app.aistudio.mobile.contract.Part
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

    private fun save(draft: SubmittedDraft?): Bundle {
        val scope = object : SaverScope {
            override fun canBeSaved(value: Any): Boolean = true
        }
        return SubmittedDraftSaver.run { scope.save(draft) }!!
    }

    @Test fun saveWritesOnlyBoundedMetadata() {
        val draft = SubmittedDraft(
            "secret text",
            listOf(PendingAttachment("1", "f", Part.FileData("image/png", "u"))),
            "session", "token", version,
        )
        val bundle = save(draft)
        assertEquals("session", bundle.getString("session"))
        assertEquals("token", bundle.getString("token"))
        assertEquals(version, bundle.getString("version"))
        // Teks draf dan file tidak pernah masuk saved state.
        assertEquals(3, bundle.size())
        assertEquals(draft.copy(text = null, files = emptyList()), SubmittedDraftSaver.restore(bundle))
    }

    @Test fun saveFailsClosedForOutOfBoundsMetadataAndNull() {
        assertEquals(0, save(null).size())
        assertNull(SubmittedDraftSaver.restore(save(null)))
        assertEquals(0, save(SubmittedDraft(null, emptyList(), "s".repeat(257), "token", version)).size())
        assertEquals(0, save(SubmittedDraft(null, emptyList(), "session", "", version)).size())
        assertEquals(0, save(SubmittedDraft(null, emptyList(), "session", "token", "invalid")).size())
    }

    @Test fun oversizedBlankAndNonCanonicalVersionsFailClosedOnRestore() {
        assertNull(SubmittedDraftSaver.restore(state().apply { putString("token", "t".repeat(257)) }))
        assertNull(SubmittedDraftSaver.restore(state().apply { putString("session", "  ") }))
        assertNull(SubmittedDraftSaver.restore(state().apply { putString("version", version.uppercase()) }))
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
