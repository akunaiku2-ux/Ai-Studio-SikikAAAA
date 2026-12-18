package app.aistudio.mobile.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.SemanticsProperties
import app.aistudio.mobile.contract.LiveRepository
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import android.Manifest
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveScreenAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    @Test fun setupOptionsAreReachableOnSmallScreenWithLargeText() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val proactive = RuntimeEnvironment.getApplication().getString(R.string.live_proactive)
        val start = RuntimeEnvironment.getApplication().getString(R.string.live_start)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                Box(Modifier.size(width = 320.dp, height = 480.dp)) {
                    LiveStreamScreen(deps, onBack = {})
                }
            }
        }
        compose.onNodeWithTag("live_setup").performScrollToNode(hasText(proactive))
        compose.onNodeWithText(proactive).assertIsDisplayed().assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText(start).assertIsDisplayed()
    }

    @Test fun failedLiveSessionKeepsTranscriptVisibleWhileOfferingRestart() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val deps = FakeUiDependencies(CatalogScenario.FAILURE)
        val resources = RuntimeEnvironment.getApplication()
        val pickModel = resources.getString(R.string.pick_model)
        val start = resources.getString(R.string.live_start)
        val message = resources.getString(R.string.live_user_line, "Halo")
        val error = resources.getString(R.string.chat_network_error)
        compose.setContent { LiveStreamScreen(deps, onBack = {}) }
        compose.onNodeWithText(pickModel).performClick()
        compose.onNodeWithText("Model Demo").performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText(start).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(start).performClick()
        compose.onNodeWithText(resources.getString(R.string.composer_hint)).performTextInput("Halo")
        compose.onNodeWithText(resources.getString(R.string.send_chat)).performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText(error).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText(start).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(message).assertIsDisplayed()
        compose.onNodeWithText(start).assertIsDisplayed()
    }

    @Test fun microphoneMeterExposesItsLabelAndBoundedProgress() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val levels = MutableStateFlow(0.4f)
        val deps = object : UiDependencies by base {
            override val live = object : LiveRepository by base.live {
                override fun micLevel() = levels
            }
        }
        val resources = RuntimeEnvironment.getApplication()
        compose.setContent { LiveStreamScreen(deps, onBack = {}) }
        compose.onNodeWithText(resources.getString(R.string.pick_model)).performClick()
        compose.onNodeWithText("Model Demo").performClick()
        val start = resources.getString(R.string.live_start)
        compose.waitUntil(10_000) { compose.onAllNodesWithText(start).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(start).performClick()
        val meter = compose.onNodeWithContentDescription(resources.getString(R.string.live_mic_level))
        assertEquals(0.4f, meter.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, 0.001f)
        compose.runOnIdle { levels.value = 1.5f }
        compose.waitForIdle()
        assertEquals(1f, meter.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, 0.001f)
        compose.runOnIdle { levels.value = Float.NaN }
        compose.waitForIdle()
        assertEquals(0f, meter.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, 0.001f)
    }

}
