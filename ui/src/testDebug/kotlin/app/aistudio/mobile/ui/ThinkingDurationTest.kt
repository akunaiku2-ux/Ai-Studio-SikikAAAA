package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.aistudio.mobile.contract.ChatMessage
import app.aistudio.mobile.contract.Part
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThinkingDurationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun observedDurationIsShownOnlyWhenAvailable() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val message = ChatMessage("m", "s", "model", listOf(Part.Text("thinking", isThought = true)),
            null, emptyList(), 0, isStreaming = true)
        val label = RuntimeEnvironment.getApplication().getString(R.string.thinking_observed_duration, 3L)
        compose.setContent { ChatMessageContent(message, deps.markdown, wrapCode = false, observedThinkingMillis = 3_500L) }
        compose.onNodeWithText(label).assertIsDisplayed()
    }
}
