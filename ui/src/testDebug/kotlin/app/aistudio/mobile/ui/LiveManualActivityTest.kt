package app.aistudio.mobile.ui

import android.Manifest
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.LiveChannel
import app.aistudio.mobile.contract.LiveConfig
import app.aistudio.mobile.contract.LiveEvent
import app.aistudio.mobile.contract.LiveRepository
import app.aistudio.mobile.contract.UiDependencies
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
class LiveManualActivityTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)
    private fun setupManual() {
        compose.onNodeWithText(text(R.string.pick_model)).performClick()
        compose.onNodeWithText("Live Demo").performClick()
        compose.onNodeWithTag("live_setup").performScrollToNode(hasText(text(R.string.live_manual_mode)))
        compose.onNodeWithText(text(R.string.live_manual_mode)).performClick()
        compose.onNodeWithText(text(R.string.live_start)).performClick()
    }

    @Test fun manualTurnsPairSignalsAndEndingSessionClosesOpenTurn() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val calls = mutableListOf<String>()
        var configSeen: LiveConfig? = null
        val deps = object : UiDependencies by base {
            override val live = object : LiveRepository by base.live {
                override suspend fun start(config: LiveConfig): LiveChannel {
                    configSeen = config
                    return object : LiveChannel {
                        private val updates = Channel<LiveEvent>(Channel.UNLIMITED)
                        override val events = updates.receiveAsFlow()
                        override val supportsManualActivity = true
                        override suspend fun beginActivity() { calls += "begin" }
                        override suspend fun endActivity() { calls += "end" }
                        override suspend fun sendAudio(pcm16k: ByteArray) = Unit
                        override suspend fun sendVideoFrame(jpeg: ByteArray) = Unit
                        override suspend fun sendText(text: String) = Unit
                        override suspend fun close() { calls += "close"; updates.close() }
                    }
                }
            }
        }
        compose.setContent { LiveStreamScreen(deps, onBack = {}) }
        setupManual()
        assertTrue(configSeen?.manualActivityDetection == true)
        compose.onNodeWithText(text(R.string.live_manual_begin)).performClick()
        compose.onNodeWithText(text(R.string.live_manual_end)).performClick()
        compose.onNodeWithText(text(R.string.live_manual_begin)).performClick()
        compose.onNodeWithText(text(R.string.live_end)).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.live_start)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf("begin", "end", "begin", "end", "close"), calls)
    }

    @Test fun unsupportedManualChannelExposesWarningAndNoActivityButton() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val deps = object : UiDependencies by base {
            override val live = object : LiveRepository by base.live {
                override suspend fun start(config: LiveConfig): LiveChannel = object : LiveChannel {
                    private val updates = Channel<LiveEvent>(Channel.UNLIMITED)
                    override val events = updates.receiveAsFlow()
                    override suspend fun sendAudio(pcm16k: ByteArray) = Unit
                    override suspend fun sendVideoFrame(jpeg: ByteArray) = Unit
                    override suspend fun sendText(text: String) = Unit
                    override suspend fun close() { updates.close() }
                }
            }
        }
        compose.setContent { LiveStreamScreen(deps, onBack = {}) }
        setupManual()
        compose.onNodeWithText(text(R.string.live_manual_unsupported)).assertExists()
        compose.onAllNodesWithText(text(R.string.live_manual_begin)).assertCountEquals(0)
        compose.onAllNodesWithText(text(R.string.live_manual_end)).assertCountEquals(0)
    }

    @Test fun failedBeginCanBeRetriedAndPendingBeginCannotBeDuplicated() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val gate = CompletableDeferred<Unit>()
        var begins = 0
        val deps = object : UiDependencies by base {
            override val live = object : LiveRepository by base.live {
                override suspend fun start(config: LiveConfig): LiveChannel = object : LiveChannel {
                    private val updates = Channel<LiveEvent>(Channel.UNLIMITED)
                    override val events = updates.receiveAsFlow()
                    override val supportsManualActivity = true
                    override suspend fun beginActivity() {
                        if (++begins == 1) throw CoreError.Network("offline")
                        gate.await()
                    }
                    override suspend fun endActivity() = Unit
                    override suspend fun sendAudio(pcm16k: ByteArray) = Unit
                    override suspend fun sendVideoFrame(jpeg: ByteArray) = Unit
                    override suspend fun sendText(text: String) = Unit
                    override suspend fun close() { updates.close() }
                }
            }
        }
        compose.setContent { LiveStreamScreen(deps, onBack = {}) }
        setupManual()
        compose.onNodeWithText(text(R.string.live_manual_begin)).performClick()
        compose.onNodeWithText(text(R.string.chat_network_error)).assertExists()
        compose.onNodeWithText(text(R.string.live_manual_begin)).performClick().assertIsNotEnabled()
        assertEquals(2, begins)
        compose.runOnIdle { gate.complete(Unit) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.live_manual_end)).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText(text(R.string.chat_network_error)).assertCountEquals(0)
    }

    @Test fun manualControlsRemainVisibleOnSmallScreenWithLargeText() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                Box(Modifier.size(320.dp, 480.dp)) { LiveStreamScreen(deps, onBack = {}) }
            }
        }
        setupManual()
        compose.onNodeWithText(text(R.string.live_manual_begin)).assertIsDisplayed().performClick()
        compose.onNodeWithText(text(R.string.live_manual_end)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.live_end)).assertIsDisplayed()
    }
}
