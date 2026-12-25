package app.aistudio.mobile.ui

import android.content.ClipboardManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.ChatMessage
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.UsageInfo
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessageActionsTest {
    @get:Rule val compose = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()
    private fun text(id: Int) = context.getString(id)

    private fun message(
        role: String,
        parts: List<Part>,
        usage: UsageInfo? = null,
    ) = ChatMessage("id", "session", role, parts, usage, emptyList(), 1)

    @Test fun modelMessageShowsRegenerateAndCopyButNotEdit() {
        var regenerated = false
        compose.setContent {
            MessageActions(message("model", listOf(Part.Text("Jawaban"))), true, { regenerated = true }, {})
        }
        compose.onNodeWithText(text(R.string.edit_rerun)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.copy_markdown)).assertExists()
        compose.onNodeWithText(text(R.string.regenerate)).assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(true, regenerated) }
    }

    @Test fun disabledFlagBlocksRegenerateButCopyStaysAvailable() {
        compose.setContent {
            MessageActions(message("model", listOf(Part.Text("Jawaban"))), false, {}, {})
        }
        compose.onNodeWithText(text(R.string.regenerate)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.copy_markdown)).assertIsEnabled().performClick()
        val clipboard = context.getSystemService(ClipboardManager::class.java)!!
        val clip = clipboard.primaryClip!!
        assertEquals(text(R.string.copy_markdown), clip.description.label.toString())
        assertEquals("Jawaban", clip.getItemAt(0).coerceToText(context).toString())
    }

    @Test fun userEditFlowSubmitsEditedTextAndClosesDialog() {
        var rerun: String? = null
        compose.setContent {
            MessageActions(message("user", listOf(Part.Text("Original"))), true, {}, { rerun = it })
        }
        compose.onNodeWithText(text(R.string.regenerate)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.edit_rerun)).performClick()
        val field = compose.onNodeWithText(text(R.string.message_edit_label))
        field.performTextClearance()
        field.performTextInput("Revisi")
        val confirm = hasText(text(R.string.edit_rerun)) and hasClickAction() and hasAnyAncestor(isDialog())
        compose.onNode(confirm).assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals("Revisi", rerun) }
        compose.onNodeWithText(text(R.string.message_edit_label)).assertDoesNotExist()
    }

    @Test fun thoughtOnlyBodyHidesEditAndCopy() {
        compose.setContent {
            MessageActions(message("user", listOf(Part.Text("berpikir", isThought = true))), true, {}, {})
        }
        compose.onNodeWithText(text(R.string.edit_rerun)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.copy_markdown)).assertDoesNotExist()
    }

    @Test fun tokenDetailsDialogShowsBreakdownAndCloses() {
        val usage = UsageInfo(promptTokens = 10, outputTokens = 20, thoughtTokens = 5, totalTokens = 35)
        compose.setContent {
            MessageActions(message("model", listOf(Part.Text("Jawaban")), usage), true, {}, {})
        }
        compose.onNodeWithText(text(R.string.token_details)).performClick()
        compose.onNodeWithText(
            context.getString(R.string.token_breakdown, 10, 20, 5, 35),
        ).assertIsDisplayed()
        compose.onNode(
            hasText(text(R.string.close_view)) and hasClickAction() and hasAnyAncestor(isDialog()),
        ).performClick()
        compose.onNodeWithText(context.getString(R.string.token_breakdown, 10, 20, 5, 35)).assertDoesNotExist()
    }
}
