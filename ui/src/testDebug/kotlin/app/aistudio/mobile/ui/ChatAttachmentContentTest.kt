package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
class ChatAttachmentContentTest {
    @get:Rule val compose = createComposeRule()

    @Test fun attachmentOnlyMessageShowsTypeButNotSensitiveUri() {
        val secret = "https://private.example/sensitive"
        val message = ChatMessage("m", "s", "user", listOf(Part.FileData("application/pdf", secret)),
            null, emptyList(), 0)
        val markdown = FakeUiDependencies(CatalogScenario.NORMAL).markdown
        compose.setContent { ChatMessageContent(message, markdown, wrapCode = false) }
        val label = RuntimeEnvironment.getApplication().getString(R.string.chat_attachment_type, "application/pdf")
        compose.onNodeWithText(label).assertIsDisplayed()
        compose.onAllNodesWithText(secret, substring = true).assertCountEquals(0)
    }
}
