package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.aistudio.mobile.designsystem.AiStudioTheme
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

}
