package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aistudio.mobile.designsystem.AiStudioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DriveJsonTransfersTest {
    @get:Rule val compose = createComposeRule()
    private val library = FakeUiDependencies(CatalogScenario.NORMAL).library
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun withoutActiveSessionExportStaysDisabledWithExplanation() {
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                DriveJsonTransfers(library, activeSession = null, openChat = {})
            }
        }
        compose.onNodeWithText(text(R.string.settings_json_title)).assertExists()
        compose.onNodeWithText(text(R.string.settings_json_import)).assertIsEnabled()
        compose.onNodeWithText(text(R.string.settings_json_export)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.settings_json_no_session)).assertExists()
    }

    @Test fun withActiveSessionExportIsEnabledAndExplanationDisappears() {
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                DriveJsonTransfers(library, activeSession = "session-1", openChat = {})
            }
        }
        compose.onNodeWithText(text(R.string.settings_json_export)).assertIsEnabled()
        compose.onNodeWithText(text(R.string.settings_json_no_session)).assertDoesNotExist()
    }

    @Test fun unavailablePickerReportsFailureAsPoliteLiveRegion() {
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                DriveJsonTransfers(library, activeSession = "session-1", openChat = {})
            }
        }
        // Tidak ada activity picker di Robolectric: launch melempar
        // ActivityNotFoundException yang ditangkap launchJsonPicker.
        compose.onNodeWithText(text(R.string.settings_json_import)).performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText(text(R.string.settings_json_failure)).fetchSemanticsNodes().isNotEmpty()
        }
        val failure = compose.onNodeWithText(text(R.string.settings_json_failure))
        failure.assertIsDisplayed()
        assertEquals(
            LiveRegionMode.Polite,
            failure.fetchSemanticsNode().config[SemanticsProperties.LiveRegion],
        )
        compose.onNodeWithText(text(R.string.settings_json_import)).assertIsEnabled()
    }
}
