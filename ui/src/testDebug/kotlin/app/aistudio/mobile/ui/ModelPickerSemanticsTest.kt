package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.contract.ModelInfo
import app.aistudio.mobile.contract.ModelRepository
import app.aistudio.mobile.contract.UiDependencies
import app.aistudio.mobile.designsystem.AiStudioTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelPickerSemanticsTest {
    @get:Rule val compose = createComposeRule()
    private val first = ModelInfo("first", "Chat A", null, null, null, false, false, false, false)
    private val second = first.copy(id = "second", displayName = "Chat B")
    private val live = first.copy(id = "live", displayName = "Live Only", isMedia = true, supportsLive = true)
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun chatPickerExposesSelectionAndKeepsLiveOnlyDisabled() {
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                ModelPicker(listOf(first, second, live), onDismiss = {}, onSelectChatModel = {}, selectedId = first.id)
            }
        }
        compose.onNodeWithText("Chat A").assertIsSelected().assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        compose.onNodeWithText("Chat B").assertIsNotSelected()
        compose.onNodeWithText("Live Only").assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.model_filter_media)).performClick()
        compose.onNodeWithText("Chat A").assertDoesNotExist()
        compose.onNodeWithText("Live Only").assertIsNotEnabled()
    }

    @Test fun emptyFilterResultShowsNoMatchingMessage() {
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                ModelPicker(listOf(first), onDismiss = {}, onSelectChatModel = {})
            }
        }
        compose.onNodeWithText(text(R.string.model_filter_fast)).performClick()
        compose.onNodeWithText(text(R.string.no_matching_models)).assertExists()
        compose.onNodeWithText("Chat A").assertDoesNotExist()
    }

    @Test fun mediaRowInChatModeCarriesMediaNote() {
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                ModelPicker(listOf(first, live), onDismiss = {}, onSelectChatModel = {})
            }
        }
        compose.onNodeWithText("Live Only").assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.media_model_note)).assertExists()
    }

    @Test fun livePickerCanSelectLiveOnlyModel() {
        var selected: String? = null
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                ModelPicker(listOf(live), onDismiss = {}, onSelectChatModel = { selected = it }, liveMode = true)
            }
        }
        compose.onNodeWithText("Live Only").assertIsNotSelected().performClick()
        assertEquals("live", selected)
    }

    @Test fun modelReclassifiedAsMediaCannotBeUsedForNewChat() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val modelsFlow = MutableStateFlow(listOf(first, second))
        val deps = object : UiDependencies by base {
            override val models = object : ModelRepository {
                override val models = modelsFlow
                override suspend fun refresh() = Unit
            }
        }
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithText("Chat A").performClick()
        compose.onNodeWithText("Chat B").performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("Chat B")).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { modelsFlow.value = listOf(first, second.copy(isMedia = true)) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription(text(R.string.new_chat)).performClick()
        compose.waitUntil(10_000) { runBlocking { base.chats.sessions().first().isNotEmpty() } }
        assertEquals("first", runBlocking { base.chats.sessions().first().single().model })
    }
}
