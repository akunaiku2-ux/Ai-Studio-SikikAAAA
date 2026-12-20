package app.aistudio.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class AttachmentPickerResultTest {
    @Test fun onlyAnExpectedResultForAnAvailableComposerIsAccepted() {
        for (pending in listOf(false, true)) for (enabled in listOf(false, true)) for (result in listOf(false, true)) {
            assertEquals(pending && enabled && result, acceptAttachmentPickerResult(pending, enabled, result))
        }
    }
}
