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
class MediaSameFrameSaveTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun repeatedSaveActionsBeforeRecompositionStartOnlyOneWrite() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val calls = AtomicInteger()
        val completed = CopyOnWriteArrayList<Byte>()
        val release = CompletableDeferred<Unit>()
        val deps = object : UiDependencies by base {
            override val media = object : MediaRepository by base.media {
                override fun generate(req: MediaRequest) = flow<MediaEvent> {
                    emit(MediaEvent.Result("image/png", byteArrayOf(7)))
                }
                override suspend fun saveToGallery(mimeType: String, bytes: ByteArray, name: String): String {
                    calls.incrementAndGet()
                    release.await()
                    completed.add(bytes.single())
                    return "content://demo/saved"
                }
            }
        }
        compose.setContent { GenerateMediaScreen(deps, onBack = {}) }
        compose.onNodeWithText("Gambar Demo").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.composer_hint)).performScrollTo().performTextInput("Contoh")
        compose.onNode(hasText(text(R.string.media_generate)) and hasClickAction()).performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.media_save)).fetchSemanticsNodes().isNotEmpty() }
        val action = requireNotNull(compose.onNodeWithText(text(R.string.media_save))
            .performScrollTo().fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        try {
            // Invoke the same captured handler twice without allowing recomposition.
            compose.runOnIdle { assertTrue(action()); assertTrue(action()) }
            compose.waitUntil(10_000) { calls.get() > 0 }
            assertEquals(1, calls.get())
            compose.runOnIdle { release.complete(Unit) }
            compose.waitUntil(10_000) { completed.isNotEmpty() }
            compose.waitForIdle()
            assertEquals(1, calls.get())
            assertEquals(listOf(7.toByte()), completed.toList())
        } finally {
            release.complete(Unit)
        }
    }
}
