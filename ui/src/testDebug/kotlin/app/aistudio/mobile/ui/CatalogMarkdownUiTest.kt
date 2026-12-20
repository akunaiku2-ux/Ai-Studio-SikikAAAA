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
class CatalogMarkdownUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun fakeMarkdownShowsRealCodeCardControls() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val message = ChatMessage("message", "session", "model",
            listOf(Part.Text("# Demo\n\n```kotlin\nprintln(1)\n```")), null, emptyList(), 0)
        compose.setContent { ChatMessageContent(message, deps.markdown, wrapCode = true) }
        compose.onNodeWithText("Demo").assertIsDisplayed()
        compose.onNodeWithText("kotlin").assertIsDisplayed()
        compose.onNodeWithText("println(1)").assertIsDisplayed()
        compose.onNodeWithText(RuntimeEnvironment.getApplication().getString(R.string.copy_code)).assertIsDisplayed()
    }
}
