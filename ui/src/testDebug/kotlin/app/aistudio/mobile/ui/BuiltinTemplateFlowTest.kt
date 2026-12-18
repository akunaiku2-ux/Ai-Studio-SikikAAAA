package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertCountEquals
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BuiltinTemplateFlowTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)
    private fun action(id: Int) = compose.onNode(hasText(text(id)) and hasClickAction())
    private fun dialogAction(id: Int) = compose.onNode(hasText(text(id)) and hasClickAction() and hasAnyAncestor(isDialog()))

    @Test fun editAndDeleteBuiltinAreIsolatedFromAnotherAccount() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val builtin = catalogBuiltinTemplates().first()
        compose.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        val search = compose.onNodeWithText(text(R.string.templates_search))
        search.performTextInput("Ringkaskan")
        compose.waitUntil(10_000) { compose.onAllNodesWithText(builtin.title).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(builtin.title).assertExists()
        action(R.string.templates_edit).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.templates_name)).performTextClearance()
        compose.onNodeWithText(text(R.string.templates_name)).performTextInput("Ringkasan pribadi")
        dialogAction(R.string.run_save).performClick()
        search.performTextClearance()
        search.performTextInput("pribadi")
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Ringkasan pribadi").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("Ringkasan pribadi", runBlocking { deps.templates.templates.first().single { it.id == builtin.id }.title })
        action(R.string.attachment_remove).performScrollTo().performClick()
        dialogAction(R.string.attachment_remove).performClick()
        compose.waitUntil(10_000) { runBlocking { deps.templates.templates.first().none { it.id == builtin.id } } }
        compose.runOnIdle { runBlocking { deps.accounts.switchTo("secondary") } }
        compose.waitUntil(10_000) { runBlocking { deps.templates.templates.first().any { it == builtin } } }
        assertEquals(builtin, runBlocking { deps.templates.templates.first().single { it.id == builtin.id } })
        compose.runOnIdle { runBlocking { deps.accounts.switchTo("primary") } }
        compose.waitUntil(10_000) { runBlocking { deps.templates.templates.first().none { it.id == builtin.id } } }
        assertTrue(runBlocking { deps.templates.templates.first().none { it.id == builtin.id } })
        compose.onAllNodesWithText("Ringkasan pribadi").assertCountEquals(0)
    }
}
