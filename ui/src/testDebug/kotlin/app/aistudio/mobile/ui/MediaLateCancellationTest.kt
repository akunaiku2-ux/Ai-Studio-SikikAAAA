package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertCountEquals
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaLateCancellationTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @OptIn(InternalCoroutinesApi::class)
    @Test fun cancelledGenerationRejectsLateResultAndKeepsStopNotice() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val deps = object : UiDependencies by base {
            override val media = object : MediaRepository by base.media {
                override fun generate(req: MediaRequest): Flow<MediaEvent> = object : Flow<MediaEvent> {
                    override suspend fun collect(collector: FlowCollector<MediaEvent>) {
                        started.complete(Unit)
                        withContext(NonCancellable) { release.await() }
                        collector.emit(MediaEvent.Result("image/png", byteArrayOf(1)))
                    }
                }
            }
        }
        compose.setContent { GenerateMediaScreen(deps, onBack = {}) }
        compose.onNodeWithText("Gambar Demo").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.composer_hint)).performScrollTo().performTextInput("Demo")
        compose.onNode(hasText(text(R.string.media_generate)) and hasClickAction()).performScrollTo().performClick()
        compose.waitUntil(10_000) { started.isCompleted }
        compose.onNodeWithText(text(R.string.stop_chat)).performScrollTo().performClick()
        compose.runOnIdle { release.complete(Unit) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.media_generate)).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText(text(R.string.media_save)).assertCountEquals(0)
        compose.onAllNodesWithText(text(R.string.media_no_results)).assertCountEquals(0)
        compose.onNodeWithText(text(R.string.media_cancelled)).assertExists()
    }

    @OptIn(InternalCoroutinesApi::class)
    @Test fun cancelledEmptyCompletionDoesNotOverwriteStopNotice() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val deps = object : UiDependencies by base {
            override val media = object : MediaRepository by base.media {
                override fun generate(req: MediaRequest): Flow<MediaEvent> = object : Flow<MediaEvent> {
                    override suspend fun collect(collector: FlowCollector<MediaEvent>) {
                        started.complete(Unit)
                        withContext(NonCancellable) { release.await() }
                    }
                }
            }
        }
        compose.setContent { GenerateMediaScreen(deps, onBack = {}) }
        compose.onNodeWithText("Gambar Demo").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.composer_hint)).performScrollTo().performTextInput("Demo")
        compose.onNode(hasText(text(R.string.media_generate)) and hasClickAction()).performScrollTo().performClick()
        compose.waitUntil(10_000) { started.isCompleted }
        compose.onNodeWithText(text(R.string.stop_chat)).performScrollTo().performClick()
        compose.runOnIdle { release.complete(Unit) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.media_generate)).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText(text(R.string.media_no_results)).assertCountEquals(0)
        compose.onNodeWithText(text(R.string.media_cancelled)).assertExists()
    }
    @OptIn(InternalCoroutinesApi::class)
    @Test fun stoppedGenerationPreservesPartialResultButRejectsLaterResults() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val release = CompletableDeferred<Unit>()
        val deps = object : UiDependencies by base {
            override val media = object : MediaRepository by base.media {
                override fun generate(req: MediaRequest): Flow<MediaEvent> = object : Flow<MediaEvent> {
                    override suspend fun collect(collector: FlowCollector<MediaEvent>) {
                        collector.emit(MediaEvent.Result("image/png", byteArrayOf(1)))
                        withContext(NonCancellable) { release.await() }
                        collector.emit(MediaEvent.Result("image/png", byteArrayOf(2)))
                    }
                }
            }
        }
        compose.setContent { GenerateMediaScreen(deps, onBack = {}) }
        compose.onNodeWithText("Gambar Demo").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.composer_hint)).performScrollTo().performTextInput("Demo")
        compose.onNode(hasText(text(R.string.media_generate)) and hasClickAction()).performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.media_save)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.stop_chat)).performScrollTo().performClick()
        compose.runOnIdle { release.complete(Unit) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.media_generate)).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText(text(R.string.media_save)).assertCountEquals(1)
        compose.onNodeWithText(text(R.string.media_cancelled)).assertExists()
    }

}
