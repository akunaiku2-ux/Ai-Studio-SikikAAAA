package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.ChatSession
import app.aistudio.mobile.contract.ModelInfo
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.ToolsConfig
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RunSettingsCapabilityTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun unknownToolCapabilityDisablesControlsAndPreservesExistingValues() {
        val session = ChatSession("s", "Chat", "model", null, RunSettings(),
            ToolsConfig(googleSearch = true, functionDeclarationsJson = "legacy malformed"), 0, null)
        val model = ModelInfo("model", "Model", null, null, null, true, true, false, true)
        var saved: ChatSession? = null
        compose.setContent {
            RunSettingsSheet(session, listOf(model), saving = false, failed = false,
                onDismiss = {}, onSave = { value, _ -> saved = value })
        }
        compose.onNodeWithText(text(R.string.run_tools)).performClick()
        compose.onNodeWithText(text(R.string.run_search)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.run_save)).performClick()
        compose.runOnIdle { assertEquals(session.tools, saved?.tools) }
    }

    @Test fun savingTemporarilyDisablesEditingAndTabs() {
        val session = ChatSession("s", "Chat", "model", null, RunSettings(), ToolsConfig(), 0, null)
        val model = ModelInfo("model", "Model", null, null, null, true, true, false, true)
        val saving = mutableStateOf(false)
        compose.setContent {
            RunSettingsSheet(session, listOf(model), saving = saving.value, failed = false,
                onDismiss = {}, onSave = { _, _ -> saving.value = true })
        }
        compose.onNodeWithText(text(R.string.run_save)).performClick()
        compose.onNodeWithText(text(R.string.run_system_instruction)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.run_interactions)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.run_parameters)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.run_tools)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.run_save)).assertIsNotEnabled()
        compose.runOnIdle { saving.value = false }
        compose.onNodeWithText(text(R.string.run_system_instruction)).assertIsEnabled()
        compose.onNodeWithText(text(R.string.run_parameters)).assertIsEnabled()
    }

    @Test fun invalidParametersAreAnnouncedAsPoliteLiveRegion() {
        val session = ChatSession("s", "Chat", "model", null, RunSettings(), ToolsConfig(), 0, null)
        val model = ModelInfo("model", "Model", null, null, null, true, true, false, true)
        compose.setContent {
            RunSettingsSheet(session, listOf(model), saving = false, failed = false,
                onDismiss = {}, onSave = { _, _ -> })
        }
        compose.onNodeWithText(text(R.string.run_parameters)).performClick()
        val temperature = compose.onNodeWithText(text(R.string.run_temperature))
        temperature.performTextClearance()
        temperature.performTextInput("9")
        val error = compose.onNodeWithText(text(R.string.run_invalid)).assertIsDisplayed()
        assertEquals(LiveRegionMode.Polite, error.fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
        compose.onNodeWithText(text(R.string.run_save)).assertIsNotEnabled()
    }

    @Test fun failedSaveIsAnnouncedAsPoliteLiveRegion() {
        val session = ChatSession("s", "Chat", "model", null, RunSettings(), ToolsConfig(), 0, null)
        val model = ModelInfo("model", "Model", null, null, null, true, true, false, true)
        compose.setContent {
            RunSettingsSheet(session, listOf(model), saving = false, failed = true,
                onDismiss = {}, onSave = { _, _ -> })
        }
        val error = compose.onNodeWithText(text(R.string.preference_error)).assertIsDisplayed()
        assertEquals(LiveRegionMode.Polite, error.fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
    }

}
