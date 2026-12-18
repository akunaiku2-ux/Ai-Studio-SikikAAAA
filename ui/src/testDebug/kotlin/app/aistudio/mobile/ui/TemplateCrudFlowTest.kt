package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TemplateCrudFlowTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)
    private fun action(id: Int) = compose.onNode(hasText(text(id)) and hasClickAction())
    private fun dialogAction(id: Int) = compose.onNode(hasText(text(id)) and hasClickAction() and hasAnyAncestor(isDialog()))

    @Test fun createSearchEditApplyAndDeleteTemplate() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        var opened: String? = null
        compose.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = { opened = it }) }
        action(R.string.templates_new).performClick()
        compose.onNodeWithText(text(R.string.templates_name)).performTextInput("Example")
        compose.onNodeWithText(text(R.string.templates_category)).performTextInput("Writing")
        compose.onNodeWithText(text(R.string.run_system_instruction)).performTextInput("Be concise")
        compose.onNodeWithText(text(R.string.composer_hint)).performTextInput("Draft prompt")
        dialogAction(R.string.run_save).performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Example").fetchSemanticsNodes().isNotEmpty() }

        val search = compose.onNodeWithText(text(R.string.templates_search))
        search.performTextInput("no match")
        compose.onNodeWithText(text(R.string.templates_empty)).assertIsDisplayed()
        compose.onAllNodesWithText("Example").assertCountEquals(0)
        search.performTextClearance()
        search.performTextInput("writing")
        compose.onNodeWithText("Example").assertIsDisplayed()
        action(R.string.templates_edit).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.templates_name)).performTextClearance()
        compose.onNodeWithText(text(R.string.templates_name)).performTextInput("Revised")
        dialogAction(R.string.run_save).performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Revised").fetchSemanticsNodes().isNotEmpty() }
        action(R.string.templates_apply).performScrollTo().performClick()
        compose.waitUntil(10_000) { opened != null }
        val sessionId = opened
        assertNotNull(sessionId)
        runBlocking {
            val session = deps.chats.sessions().first().single()
            assertEquals(session.id, sessionId)
            assertEquals("Revised", session.title)
            assertEquals("Be concise", session.systemInstruction)
            assertEquals("Draft prompt", deps.chats.loadDraft(session.id))
            assertEquals(emptyList<Any>(), deps.chats.messages(session.id).first())
        }
        action(R.string.attachment_remove).performScrollTo().performClick()
        dialogAction(R.string.attachment_remove).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.templates_empty)).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Revised").assertCountEquals(0)
    }
}
