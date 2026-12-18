package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.MediaEvent
import app.aistudio.mobile.contract.MediaRepository
import app.aistudio.mobile.contract.MediaRequest
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaNavigationStateTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)
    private fun openMedia() {
        compose.onNodeWithContentDescription(text(R.string.history)).performClick()
        compose.onNodeWithTag("drawer_list").performScrollToNode(hasText(text(R.string.media_title)))
        compose.onNodeWithText(text(R.string.media_title)).performClick()
    }
    private fun promptValue() = compose.onNodeWithText(text(R.string.composer_hint))
        .fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    @Test fun formSurvivesNavigationButResultsAreExplicitlyTemporary() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val deps = object : UiDependencies by base {
            override val media = object : MediaRepository by base.media {
                override fun generate(req: MediaRequest) = flowOf(MediaEvent.Result("image/png", byteArrayOf(1)))
            }
        }
        compose.setContent { AiStudioAppRoot(deps) }
        openMedia()
        compose.onNodeWithText("Gambar Demo").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.composer_hint)).performScrollTo().performTextInput("Prompt sementara")
        compose.onNode(hasText(text(R.string.media_generate)) and hasClickAction()).performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.media_save)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.media_results_temporary)).assertExists()
        compose.onNodeWithText(text(R.string.back_to_chat)).performScrollTo().performClick()
        openMedia()
        assertEquals("Prompt sementara", promptValue())
        compose.onNodeWithText("Gambar Demo").performScrollTo().assertIsSelected()
        compose.onAllNodesWithText(text(R.string.media_save)).assertCountEquals(0)
        compose.onAllNodesWithText(text(R.string.media_results_temporary)).assertCountEquals(0)
    }

    @Test fun accountChangeDiscardsFormInsteadOfSharingIt() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        compose.setContent { AiStudioAppRoot(deps) }
        openMedia()
        compose.onNodeWithText(text(R.string.composer_hint)).performScrollTo().performTextInput("Rahasia akun pertama")
        compose.onNodeWithText(text(R.string.back_to_chat)).performScrollTo().performClick()
        compose.runOnIdle { runBlocking { deps.accounts.switchTo("secondary") } }
        compose.waitForIdle()
        openMedia()
        assertEquals("", promptValue())
        compose.runOnIdle { runBlocking { deps.accounts.switchTo("primary") } }
        compose.waitForIdle()
        openMedia()
        assertEquals("", promptValue())
    }

    @Test fun standaloneMediaFormSupportsSavedStateRestorationWithoutSavingResultBytes() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val deps = object : UiDependencies by base {
            override val media = object : MediaRepository by base.media {
                override fun generate(req: MediaRequest) = flowOf(MediaEvent.Result("image/png", byteArrayOf(1)))
            }
        }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { GenerateMediaScreen(deps, onBack = {}) }
        compose.onNodeWithText("Gambar Demo").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.composer_hint)).performScrollTo().performTextInput("Pulihkan draf")
        compose.onNodeWithText(text(R.string.media_video)).performScrollTo().performClick()
        compose.onNodeWithText("9:16").performScrollTo().performClick()
        compose.onNode(hasText(text(R.string.media_generate)) and hasClickAction()).performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.media_save)).fetchSemanticsNodes().isNotEmpty() }
        restoration.emulateSavedInstanceStateRestore()
        compose.onAllNodesWithText(text(R.string.media_save)).assertCountEquals(0)
        assertEquals("Pulihkan draf", promptValue())
        compose.onNodeWithText(text(R.string.media_video)).performScrollTo().assertIsSelected()
        compose.onNodeWithText("9:16").performScrollTo().assertIsSelected()
        compose.onNodeWithText("Gambar Demo").performScrollTo().assertIsSelected()
    }
}
