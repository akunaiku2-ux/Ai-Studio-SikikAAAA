package app.aistudio.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class AttachmentPickerResultTest {
    @Test fun onlyAnExpectedResultForAnAvailableComposerIsAccepted() {
        for (pending in listOf(null, "camera", "document")) {
            for (kind in listOf("camera", "document")) {
                for (enabled in listOf(false, true)) for (result in listOf(false, true)) {
                    assertEquals(pending == kind && enabled && result,
                        acceptAttachmentPickerResult(pending, kind, enabled, result))
                }
            }
        }
    }
}
