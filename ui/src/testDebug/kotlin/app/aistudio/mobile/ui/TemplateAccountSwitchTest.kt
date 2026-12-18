package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TemplateAccountSwitchTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun switchingAccountsDiscardsOpenEditorEvenWhenTemplateIdsMatch() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        runBlocking {
            deps.templates.save(PromptTemplate("shared-id", "Private first", "", null, "First prompt", RunSettings()))
            deps.accounts.switchTo("secondary")
            deps.templates.save(PromptTemplate("shared-id", "Private second", "", null, "Second prompt", RunSettings()))
            deps.accounts.switchTo("primary")
        }
        compose.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Private first").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText(text(R.string.templates_edit)) and hasClickAction()).performClick()
        compose.onNodeWithText("First prompt").assertExists()
        compose.runOnIdle { runBlocking { deps.accounts.switchTo("secondary") } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Private second").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Private first").assertCountEquals(0)
        compose.onAllNodesWithText("First prompt").assertCountEquals(0)
        compose.onNode(hasText(text(R.string.templates_edit)) and hasClickAction()).performClick()
        compose.onNodeWithText("Second prompt").assertExists()
    }
}
