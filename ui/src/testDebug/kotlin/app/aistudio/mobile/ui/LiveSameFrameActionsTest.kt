package app.aistudio.mobile.ui

import android.Manifest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.LiveChannel
import app.aistudio.mobile.contract.LiveConfig
import app.aistudio.mobile.contract.LiveEvent
import app.aistudio.mobile.contract.LiveRepository
import app.aistudio.mobile.contract.UiDependencies
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w480dp-h1000dp")
class LiveSameFrameActionsTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun repeatedActionsBeforeRecompositionOnlyStartOneManualTurnAndOneSend() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val beginGate = CompletableDeferred<Unit>()
        val sendGate = CompletableDeferred<Unit>()
        val begins = AtomicInteger()
        val sends = CopyOnWriteArrayList<String>()
        val deps = object : UiDependencies by base {
            override val live = object : LiveRepository by base.live {
                override suspend fun start(config: LiveConfig): LiveChannel = object : LiveChannel {
                    private val updates = Channel<LiveEvent>(Channel.UNLIMITED)
                    override val events = updates.receiveAsFlow()
                    override val supportsManualActivity = true
                    override suspend fun beginActivity() { begins.incrementAndGet(); beginGate.await() }
                    override suspend fun endActivity() = Unit
                    override suspend fun sendAudio(pcm16k: ByteArray) = Unit
                    override suspend fun sendVideoFrame(jpeg: ByteArray) = Unit
                    override suspend fun sendText(text: String) { sends.add(text); sendGate.await() }
                    override suspend fun close() { updates.close() }
                }
            }
        }
        compose.setContent { LiveStreamScreen(deps, onBack = {}) }
        try {
            compose.onNodeWithText(text(R.string.pick_model)).performClick()
            compose.onNodeWithText("Live Demo").performClick()
            compose.onNodeWithTag("live_setup").performScrollToNode(hasText(text(R.string.live_manual_mode)))
            compose.onNodeWithText(text(R.string.live_manual_mode)).performClick()
            compose.onNodeWithText(text(R.string.live_start)).performClick()
            val begin = requireNotNull(compose.onNodeWithText(text(R.string.live_manual_begin))
                .fetchSemanticsNode().config[SemanticsActions.OnClick].action)
            compose.runOnIdle { assertTrue(begin()); assertTrue(begin()) }
            compose.waitUntil(10_000) { begins.get() > 0 }
            assertEquals(1, begins.get())
            compose.onNodeWithText(text(R.string.composer_hint)).performTextInput("hello")
            val send = requireNotNull(compose.onNodeWithText(text(R.string.send_chat))
                .fetchSemanticsNode().config[SemanticsActions.OnClick].action)
            compose.runOnIdle { assertTrue(send()); assertTrue(send()) }
            compose.waitUntil(10_000) { sends.isNotEmpty() }
            assertEquals(listOf("hello"), sends.toList())
            compose.runOnIdle { beginGate.complete(Unit); sendGate.complete(Unit) }
            compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.live_manual_end)).fetchSemanticsNodes().isNotEmpty() }
            compose.waitForIdle()
            assertEquals(1, begins.get())
            assertEquals(listOf("hello"), sends.toList())
            compose.onNodeWithText(text(R.string.live_end)).performClick()
        } finally {
            beginGate.complete(Unit)
            sendGate.complete(Unit)
        }
    }
}
