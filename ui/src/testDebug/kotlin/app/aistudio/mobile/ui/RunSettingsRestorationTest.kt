package app.aistudio.mobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextReplacement
import app.aistudio.mobile.contract.ChatSession
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.ToolsConfig
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RunSettingsRestorationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun unsavedFormSurvivesSavedStateRestoration() {
        val session = ChatSession("s", "Chat", "model", null, RunSettings(), ToolsConfig(), 0, null)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            val form = rememberSaveable(session.id, saver = RunSettingsForm.saver(session)) { RunSettingsForm(session) }
            Column {
                BasicTextField(form.temperature, { form.temperature = it }, Modifier.testTag("temperature"))
                Text("Temperature: ${form.temperature}")
            }
        }
        compose.onNodeWithTag("temperature").performTextReplacement("0.75")
        compose.onNodeWithText("Temperature: 0.75").assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Temperature: 0.75").assertIsDisplayed()
    }
}
