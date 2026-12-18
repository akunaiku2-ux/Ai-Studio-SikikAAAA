package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.MediaEvent
import app.aistudio.mobile.contract.MediaRepository
import app.aistudio.mobile.contract.MediaRequest
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GenerateMediaBusyTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun generationDisablesSelectionAndStopEnablesItAgain() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val deps = object : UiDependencies by base {
            override val media = object : MediaRepository by base.media {
                override fun generate(req: MediaRequest) = flow<MediaEvent> {
                    emit(MediaEvent.Progress(null))
                    awaitCancellation()
                }
            }
        }
        compose.setContent { GenerateMediaScreen(deps, onBack = {}) }
        compose.onNodeWithText("Gambar Demo").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.composer_hint)).performScrollTo().performTextInput("Contoh")
        compose.onNode(hasText(text(R.string.media_generate)) and hasClickAction()).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.media_video)).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Gambar Demo").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("4:3").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.stop_chat)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.media_video)).performScrollTo().assertIsEnabled()
    }
}
