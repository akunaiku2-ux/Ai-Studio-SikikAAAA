package app.aistudio.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class AttachmentPickerResultTest {
    @Test fun onlyAnExpectedResultForAnAvailableComposerIsAccepted() {
        for (enabled in listOf(false, true)) for (result in listOf(false, true)) {
            assertEquals(enabled && result, acceptAttachmentPickerResult(enabled, result))
        }
    }
}
