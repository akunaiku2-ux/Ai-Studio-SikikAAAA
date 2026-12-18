package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.MediaEvent
import app.aistudio.mobile.contract.MediaRepository
import app.aistudio.mobile.contract.MediaRequest
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.flow.flow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaMultipleResultsTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)

    @Test fun multipleResultsHaveDistinctAccessibleLabelsAndSaveTheSelectedResult() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val saved = mutableListOf<Byte>()
        val deps = object : UiDependencies by base {
            override val media = object : MediaRepository by base.media {
                override fun generate(req: MediaRequest) = flow<MediaEvent> {
                    emit(MediaEvent.Result("image/png", byteArrayOf(1)))
                    emit(MediaEvent.Result("image/png", byteArrayOf(2)))
                }
                override suspend fun saveToGallery(mimeType: String, bytes: ByteArray, name: String): String {
                    saved.add(bytes.single())
                    return "content://demo/saved"
                }
            }
        }
        compose.setContent { GenerateMediaScreen(deps, onBack = {}) }
        compose.onNodeWithText("Gambar Demo").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.composer_hint)).performScrollTo().performTextInput("Contoh")
        compose.onNode(hasText(text(R.string.media_generate)) and hasClickAction()).performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.media_save_numbered, 2)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription(text(R.string.media_preview_numbered, 1)).assertExists()
        compose.onNodeWithContentDescription(text(R.string.media_preview_numbered, 2)).assertExists()
        compose.onNodeWithText(text(R.string.media_save_numbered, 2)).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf(2.toByte()), saved)
        compose.onNodeWithText(text(R.string.media_save_numbered, 1)).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf(2.toByte(), 1.toByte()), saved)
    }
    @Test fun repeatedResultInstancesRemainSeparateAndNewGenerationClearsOldLabels() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        var calls = 0
        val repeated = MediaEvent.Result("image/png", byteArrayOf(1))
        val deps = object : UiDependencies by base {
            override val media = object : MediaRepository by base.media {
                override fun generate(req: MediaRequest) = flow<MediaEvent> {
                    calls++
                    emit(repeated)
                    if (calls == 1) emit(repeated)
                }
            }
        }
        compose.setContent { GenerateMediaScreen(deps, onBack = {}) }
        compose.onNodeWithText("Gambar Demo").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.composer_hint)).performScrollTo().performTextInput("Contoh")
        val generate = compose.onNode(hasText(text(R.string.media_generate)) and hasClickAction())
        generate.performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.media_save_numbered, 2)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.media_save_numbered, 1)).assertExists()
        compose.onNodeWithContentDescription(text(R.string.media_preview_numbered, 2)).assertExists()
        generate.performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.media_save)).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText(text(R.string.media_save_numbered, 1)).assertCountEquals(0)
        compose.onAllNodesWithText(text(R.string.media_save_numbered, 2)).assertCountEquals(0)
        compose.onNodeWithContentDescription(text(R.string.media_preview)).assertExists()
        assertEquals(2, calls)
    }

}
