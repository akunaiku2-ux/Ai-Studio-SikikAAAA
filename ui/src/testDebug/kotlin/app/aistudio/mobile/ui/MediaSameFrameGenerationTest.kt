package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.MediaEvent
import app.aistudio.mobile.contract.MediaRepository
import app.aistudio.mobile.contract.MediaRequest
import app.aistudio.mobile.contract.UiDependencies
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaSameFrameGenerationTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun pendingGenerationAndPendingSaveRejectStaleGenerateActions() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val generationRelease = CompletableDeferred<Unit>()
        val saveRelease = CompletableDeferred<Unit>()
        val requests = CopyOnWriteArrayList<MediaRequest>()
        val saved = CopyOnWriteArrayList<Byte>()
        val savesStarted = AtomicInteger()
        val deps = object : UiDependencies by base {
            override val media = object : MediaRepository by base.media {
                override fun generate(req: MediaRequest) = flow<MediaEvent> {
                    requests.add(req)
                    generationRelease.await()
                    emit(MediaEvent.Result("image/png", byteArrayOf(8)))
                }
                override suspend fun saveToGallery(mimeType: String, bytes: ByteArray, name: String): String {
                    savesStarted.incrementAndGet()
                    saveRelease.await()
                    saved.add(bytes.single())
                    return "content://demo/saved"
                }
            }
        }
        compose.setContent { GenerateMediaScreen(deps, onBack = {}) }
        try {
            compose.onNodeWithText("Gambar Demo").performScrollTo().performClick()
            compose.onNodeWithText(text(R.string.composer_hint)).performScrollTo().performTextInput("Contoh")
            val generate = requireNotNull(compose.onNode(hasText(text(R.string.media_generate)) and hasClickAction())
                .performScrollTo().fetchSemanticsNode().config[SemanticsActions.OnClick].action)
            compose.runOnIdle { assertTrue(generate()); assertTrue(generate()) }
            compose.waitUntil(10_000) { requests.isNotEmpty() }
            assertEquals(1, requests.size)
            compose.runOnIdle { generationRelease.complete(Unit) }
            compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.media_save)).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(text(R.string.media_save)).performScrollTo().performClick()
            compose.waitUntil(10_000) { savesStarted.get() == 1 }
            // A captured action from before the save must not clear the result or start another request.
            compose.runOnIdle { assertTrue(generate()) }
            compose.waitForIdle()
            assertEquals(1, requests.size)
            compose.onNodeWithText(text(R.string.media_save)).assertExists()
            compose.runOnIdle { saveRelease.complete(Unit) }
            compose.waitUntil(10_000) { saved.isNotEmpty() }
            assertEquals(listOf(8.toByte()), saved.toList())
        } finally {
            generationRelease.complete(Unit)
            saveRelease.complete(Unit)
        }
    }
}
