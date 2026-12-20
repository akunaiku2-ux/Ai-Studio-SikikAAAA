package app.aistudio.mobile.ui

import android.Manifest
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aistudio.mobile.contract.LiveChannel
import app.aistudio.mobile.contract.LiveConfig
import app.aistudio.mobile.contract.LiveEvent
import app.aistudio.mobile.contract.LiveRepository
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveLateStartTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun cancelledStartupClosesLateChannelWithoutCollectingItsEvents() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val collected = AtomicInteger()
        val closed = AtomicInteger()
        val deps = object : UiDependencies by base {
            override val live = object : LiveRepository by base.live {
                override suspend fun start(config: LiveConfig): LiveChannel {
                    started.complete(Unit)
                    withContext(NonCancellable) { release.await() }
                    return object : LiveChannel {
                        override val events = flow<LiveEvent> { collected.incrementAndGet(); awaitCancellation() }
                        override suspend fun sendText(text: String) = Unit
                        override suspend fun sendAudio(pcm16k: ByteArray) = Unit
                        override suspend fun sendVideoFrame(jpeg: ByteArray) = Unit
                        override suspend fun close() { closed.incrementAndGet() }
                    }
                }
            }
        }
        compose.setContent { LiveStreamScreen(deps, onBack = {}) }
        compose.onNodeWithText(text(R.string.pick_model)).performClick()
        compose.onNodeWithText("Live Demo").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.live_start)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.live_start)).performClick()
        compose.waitUntil(10_000) { started.isCompleted }
        compose.onNodeWithText(text(R.string.live_end)).performClick()
        compose.runOnIdle { release.complete(Unit) }
        compose.waitUntil(10_000) { closed.get() == 1 }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.live_start)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.live_start)).assertIsEnabled()
        assertEquals(0, collected.get())
        assertEquals(1, closed.get())
    }
    @Test fun accountChangeCancelsLateStartAndClosesReturnedChannel() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val collected = AtomicInteger()
        val closed = AtomicInteger()
        val deps = object : UiDependencies by base {
            override val live = object : LiveRepository by base.live {
                override suspend fun start(config: LiveConfig): LiveChannel {
                    started.complete(Unit)
                    withContext(NonCancellable) { release.await() }
                    return object : LiveChannel {
                        override val events = flow<LiveEvent> { collected.incrementAndGet(); awaitCancellation() }
                        override suspend fun sendText(text: String) = Unit
                        override suspend fun sendAudio(pcm16k: ByteArray) = Unit
                        override suspend fun sendVideoFrame(jpeg: ByteArray) = Unit
                        override suspend fun close() { closed.incrementAndGet() }
                    }
                }
            }
        }
        compose.setContent { LiveStreamScreen(deps, onBack = {}) }
        compose.onNodeWithText(text(R.string.pick_model)).performClick()
        compose.onNodeWithText("Live Demo").performClick()
        compose.onNodeWithText(text(R.string.live_start)).performClick()
        compose.waitUntil(10_000) { started.isCompleted }
        compose.runOnIdle { runBlocking { base.accounts.switchTo("secondary") } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.pick_model)).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { release.complete(Unit) }
        compose.waitUntil(10_000) { closed.get() == 1 }
        assertEquals(0, collected.get())
        compose.onNodeWithText(text(R.string.pick_model)).assertIsEnabled()
    }
}
