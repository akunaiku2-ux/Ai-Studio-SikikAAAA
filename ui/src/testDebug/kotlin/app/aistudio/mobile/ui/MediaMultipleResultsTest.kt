package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flow
import java.util.concurrent.CopyOnWriteArrayList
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
        val saved = CopyOnWriteArrayList<Byte>()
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
        compose.onNodeWithText(text(R.string.media_result_heading, 1)).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNodeWithText(text(R.string.media_result_heading, 2)).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNodeWithContentDescription(text(R.string.media_preview_numbered, 1)).assertExists()
        compose.onNodeWithContentDescription(text(R.string.media_preview_numbered, 2)).assertExists()
        compose.onNodeWithText(text(R.string.media_save_numbered, 2)).performScrollTo().assertIsEnabled().performClick()
        // Issue #236: sinkronkan side-effect coroutine simpan secara eksplisit.
        // Klik meluncurkan coroutine di rememberCoroutineScope (main looper
        // Robolectric paused); waitForIdle memompanya secara deterministik
        // sebelum polling kondisi. Timeout kondisi diperpanjang 10s -> 60s
        // karena run CI penuh yang terbebani membuat waitUntil 10s kedaluwarsa
        // walls-clock (ComposeTimeoutException) walau coroutine akhirnya jalan
        // — kondisi & assertions tidak berubah/dilemahkan.
        compose.waitForIdle()
        compose.waitUntil(60_000) { saved.size == 1 }
        assertEquals(listOf(2.toByte()), saved)
        compose.onNodeWithText(text(R.string.media_save_numbered, 1)).performScrollTo().assertIsEnabled().performClick()
        compose.waitForIdle()
        compose.waitUntil(60_000) { saved.size == 2 }
        assertEquals(listOf(2.toByte(), 1.toByte()), saved)
    }
    @Test fun pendingSaveLocksAllResultsAndPreservesSelectedBytes() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val started = CompletableDeferred<Byte>()
        val release = CompletableDeferred<Unit>()
        val completed = CopyOnWriteArrayList<Byte>()
        val deps = object : UiDependencies by base {
            override val media = object : MediaRepository by base.media {
                override fun generate(req: MediaRequest) = flow<MediaEvent> {
                    emit(MediaEvent.Result("image/png", byteArrayOf(1)))
                    emit(MediaEvent.Result("image/png", byteArrayOf(2)))
                }
                override suspend fun saveToGallery(mimeType: String, bytes: ByteArray, name: String): String {
                    val value = bytes.single()
                    started.complete(value)
                    release.await()
                    completed.add(value)
                    return "content://demo/saved"
                }
            }
        }
        compose.setContent { GenerateMediaScreen(deps, onBack = {}) }
        compose.onNodeWithText("Gambar Demo").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.composer_hint)).performScrollTo().performTextInput("Contoh")
        compose.onNode(hasText(text(R.string.media_generate)) and hasClickAction()).performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.media_save_numbered, 2)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.media_save_numbered, 2)).performScrollTo().assertIsEnabled().performClick()
        // Sinkronisasi yang sama seperti test di atas (Issue #236):
        // pompa main looper dulu, lalu tunggu entry saveToGallery.
        compose.waitForIdle()
        compose.waitUntil(60_000) { started.isCompleted }
        compose.onNodeWithText(text(R.string.media_save_numbered, 1)).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.media_save_numbered, 2)).performScrollTo().assertIsNotEnabled()
        assertEquals(emptyList<Byte>(), completed.toList())
        compose.runOnIdle { release.complete(Unit) }
        compose.waitForIdle()
        compose.waitUntil(60_000) { completed.size == 1 }
        compose.onNodeWithText(text(R.string.media_save_numbered, 2)).performScrollTo().assertIsEnabled()
        assertEquals(listOf(2.toByte()), completed.toList())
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
