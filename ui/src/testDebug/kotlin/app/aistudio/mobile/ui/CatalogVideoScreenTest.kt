package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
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
class CatalogVideoScreenTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun videoFixtureReachesResultAndUnsupportedSaveShowsError() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL, RuntimeEnvironment.getApplication())
        compose.setContent { GenerateMediaScreen(deps, onBack = {}) }
        compose.onNodeWithText(text(R.string.media_video)).performScrollTo().performClick()
        compose.onNodeWithText("Video Demo (pola)").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.composer_hint)).performScrollTo().performTextInput("Demo")
        compose.onNode(hasText(text(R.string.media_generate)) and hasClickAction()).performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.media_save)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.media_save)).performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText(text(R.string.media_save_failure)).performScrollTo().assertIsDisplayed()
    }
}
