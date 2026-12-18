package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aistudio.mobile.contract.ModelInfo
import app.aistudio.mobile.contract.ModelRepository
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveModelSelectionTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)
    private val chat = ModelInfo("chat", "Chat Only", null, null, null, false, false, false, false)
    private val media = chat.copy(id = "media", displayName = "Media Only", isMedia = true)
    private val live = chat.copy(id = "live", displayName = "Live Only", isMedia = true, supportsLive = true)

    @Test fun livePickerUsesConfirmedCapabilityAndInvalidatesRemovedSelection() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val modelFlow = MutableStateFlow(listOf(chat, media, live))
        val deps = object : UiDependencies by base {
            override val models = object : ModelRepository {
                override val models = modelFlow
                override suspend fun refresh() = Unit
            }
        }
        compose.setContent { LiveStreamScreen(deps, onBack = {}) }
        compose.onNodeWithText(text(R.string.live_start)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.pick_model)).performClick()
        compose.onNodeWithText("Chat Only").assertDoesNotExist()
        compose.onNodeWithText("Media Only").assertDoesNotExist()
        compose.onNodeWithText("Live Only").assertIsEnabled().performClick()
        compose.onNodeWithText(text(R.string.live_start)).assertIsEnabled()
        compose.runOnIdle { modelFlow.value = listOf(chat, media) }
        compose.onNodeWithText(text(R.string.live_start)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.live_no_models)).assertExists()
        compose.onNodeWithText(text(R.string.pick_model)).assertIsNotEnabled()
    }

    @Test fun liveOnlyModelRemainsDisabledInChatPicker() {
        compose.setContent { ModelPicker(listOf(chat, live), onDismiss = {}, onSelectChatModel = {}) }
        compose.onNodeWithText("Chat Only").assertIsEnabled()
        compose.onNodeWithText("Live Only").assertIsNotEnabled()
    }

    @Test fun mediaScreenExcludesLiveOnlyModel() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val deps = object : UiDependencies by base {
            override val models = object : ModelRepository {
                override val models = MutableStateFlow(listOf(chat, this@LiveModelSelectionTest.media, this@LiveModelSelectionTest.live))
                override suspend fun refresh() = Unit
            }
        }
        compose.setContent { GenerateMediaScreen(deps, onBack = {}) }
        compose.onNodeWithText("Media Only").assertExists()
        compose.onNodeWithText("Chat Only").assertDoesNotExist()
        compose.onNodeWithText("Live Only").assertDoesNotExist()
    }
}
