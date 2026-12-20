package app.aistudio.mobile.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.ChatMessage
import app.aistudio.mobile.contract.Part
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessageEditConflictTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)
    private fun message(body: String) = ChatMessage("id", "session", "user", listOf(Part.Text(body)), null, emptyList(), 1)

    @Test fun changedSourcePreservesTextAndRemainsBlockedAfterReversionAndRestoration() {
        val original = message("Original")
        val source = mutableStateOf(original)
        var rerun: String? = null
        val restoration = StateRestorationTester(compose)
        restoration.setContent { MessageActions(source.value, true, {}, { rerun = it }) }
        compose.onNodeWithText(text(R.string.edit_rerun)).performClick()
        val field = compose.onNodeWithText(text(R.string.message_edit_label))
        field.performTextClearance()
        field.performTextInput("My edit")
        val confirm = hasText(text(R.string.edit_rerun)) and hasClickAction() and hasAnyAncestor(isDialog())
        compose.onNode(confirm).assertIsEnabled()
        compose.runOnIdle { source.value = message("Changed elsewhere") }
        compose.onNodeWithText(text(R.string.message_edit_changed)).performScrollTo().assertIsDisplayed()
        compose.onNode(confirm).assertIsNotEnabled()
        field.assertTextContains("My edit")
        compose.runOnIdle { source.value = original }
        compose.onNode(confirm).assertIsNotEnabled()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(text(R.string.message_edit_changed)).performScrollTo().assertIsDisplayed()
        compose.onNode(confirm).assertIsNotEnabled()
        field.assertTextContains("My edit")
        assertNull(rerun)
    }
}
