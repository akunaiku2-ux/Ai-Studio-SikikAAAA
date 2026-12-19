package app.aistudio.mobile.ui

import android.Manifest
import androidx.compose.ui.test.assertCountEquals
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
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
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
class LiveLateEventTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun endingSessionRejectsTranscriptFromNoncooperativeSource() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var closes = 0
        val deps = object : UiDependencies by base {
            override val live = object : LiveRepository by base.live {
                override suspend fun start(config: LiveConfig): LiveChannel = object : LiveChannel {
                    @OptIn(InternalCoroutinesApi::class)
                    override val events = object : Flow<LiveEvent> {
                        override suspend fun collect(collector: FlowCollector<LiveEvent>) {
                            entered.complete(Unit)
                            withContext(NonCancellable) {
                                gate.await()
                                collector.emit(LiveEvent.Transcript("Late old transcript", fromUser = false))
                            }
                        }
                    }
                    override suspend fun sendAudio(pcm16k: ByteArray) = Unit
                    override suspend fun sendVideoFrame(jpeg: ByteArray) = Unit
                    override suspend fun sendText(text: String) = Unit
                    override suspend fun close() { closes++ }
                }
            }
        }
        compose.setContent { LiveStreamScreen(deps, onBack = {}) }
        compose.onNodeWithText(text(R.string.pick_model)).performClick()
        compose.onNodeWithText("Live Demo").performClick()
        compose.onNodeWithText(text(R.string.live_start)).performClick()
        compose.waitUntil(10_000) { entered.isCompleted }
        compose.onNodeWithText(text(R.string.live_end)).performClick()
        compose.runOnIdle { gate.complete(Unit) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.live_start)).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Late old transcript", substring = true).assertCountEquals(0)
        assertEquals(1, closes)
    }
}
