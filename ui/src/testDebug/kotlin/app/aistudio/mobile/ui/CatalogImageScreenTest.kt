package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CatalogImageScreenTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun generateImage() {
        compose.onNodeWithText("Gambar Demo").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.composer_hint)).performScrollTo().performTextInput("Demo image")
        compose.onNodeWithText("16:9").performScrollTo().performClick()
        compose.onNode(hasText(text(R.string.media_generate)) and hasClickAction()).performScrollTo().performClick()
    }

    @Test fun imageFixtureReachesPreviewAndUnsupportedSaveShowsError() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL, RuntimeEnvironment.getApplication())
        compose.setContent { GenerateMediaScreen(deps, onBack = {}) }
        generateImage()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.media_save)).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription(text(R.string.media_preview)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.media_save)).performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText(text(R.string.media_save_failure)).performScrollTo().assertIsDisplayed()
    }

    @Test fun offlineFailureShowsErrorWithoutAResult() {
        val deps = FakeUiDependencies(CatalogScenario.FAILURE, RuntimeEnvironment.getApplication())
        compose.setContent { GenerateMediaScreen(deps, onBack = {}) }
        generateImage()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.chat_network_error)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.chat_network_error)).performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText(text(R.string.media_save)).assertCountEquals(0)
    }
}
