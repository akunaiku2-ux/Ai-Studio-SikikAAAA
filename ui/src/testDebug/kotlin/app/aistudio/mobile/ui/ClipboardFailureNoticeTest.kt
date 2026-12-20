package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipboardFailureNoticeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun failureIsPoliteAndDoesNotIncludeProviderDetails() {
        compose.setContent { ClipboardFailureNotice() }
        val text = RuntimeEnvironment.getApplication().getString(R.string.copy_failure)
        val notice = compose.onNodeWithText(text).assertIsDisplayed().fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, notice.config[SemanticsProperties.LiveRegion])
    }
}
