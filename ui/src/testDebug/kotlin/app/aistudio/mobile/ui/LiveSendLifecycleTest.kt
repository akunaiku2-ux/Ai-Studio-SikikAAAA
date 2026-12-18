package app.aistudio.mobile.ui

import android.Manifest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.LiveChannel
import app.aistudio.mobile.contract.LiveConfig
import app.aistudio.mobile.contract.LiveEvent
import app.aistudio.mobile.contract.LiveRepository
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withContext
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
class LiveSendLifecycleTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun endingSessionCancelsItsSendWithoutAffectingTheNextSession() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val firstGate = CompletableDeferred<Unit>()
        val secondGate = CompletableDeferred<Unit>()
        var starts = 0
        val deps = object : UiDependencies by base {
            override val live = object : LiveRepository by base.live {
                override suspend fun start(config: LiveConfig): LiveChannel {
                    val gate = if (++starts == 1) firstGate else secondGate
                    return object : LiveChannel {
                        private val updates = Channel<LiveEvent>(Channel.UNLIMITED)
                        override val events = updates.receiveAsFlow()
                        // Simulate a non-cooperative transport returning after cancellation.
                        override suspend fun sendText(text: String) { withContext(NonCancellable) { gate.await() } }
                        override suspend fun sendAudio(pcm16k: ByteArray) = Unit
                        override suspend fun sendVideoFrame(jpeg: ByteArray) = Unit
                        override suspend fun close() { updates.close() }
                    }
                }
            }
        }
        compose.setContent { LiveStreamScreen(deps, onBack = {}) }
        compose.onNodeWithText(text(R.string.pick_model)).performClick()
        compose.onNodeWithText("Model Demo").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.live_start)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.live_start)).performClick()
        compose.onNodeWithText(text(R.string.composer_hint)).performTextInput("Draft")
        compose.onNodeWithText(text(R.string.send_chat)).performClick().assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.live_end)).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.live_start)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.live_start)).performClick()
        compose.onNodeWithText(text(R.string.send_chat)).assertIsEnabled().performClick().assertIsNotEnabled()
        compose.runOnIdle { firstGate.complete(Unit) }
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.send_chat)).assertIsNotEnabled()
        val input = compose.onNodeWithText(text(R.string.composer_hint))
        assertEquals("Draft", input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        compose.runOnIdle { secondGate.complete(Unit) }
        compose.waitUntil(10_000) { input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text.isEmpty() }
    }
}
