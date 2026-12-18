package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aistudio.mobile.contract.ChatRepository
import app.aistudio.mobile.contract.UiDependencies
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        val deps = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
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
    @Test fun switchingAccountPreventsLateTemplateApplyFromOpeningChat() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        runBlocking { base.templates.save(PromptTemplate("id", "First template", "", null, "Draft", RunSettings())) }
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val cleanup = CompletableDeferred<Unit>()
        var opened: String? = null
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override suspend fun saveDraft(sessionId: String, draft: String) {
                    entered.complete(Unit)
                    withContext(NonCancellable) { release.await() }
                }
                override suspend fun deleteSession(sessionId: String) {
                    cleanup.complete(Unit)
                    base.chats.deleteSession(sessionId)
                }
            }
        }
        compose.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = { opened = it }) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("First template").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText(text(R.string.templates_apply)) and hasClickAction()).performClick()
        compose.waitUntil(10_000) { entered.isCompleted }
        compose.runOnIdle { runBlocking { base.accounts.switchTo("secondary") } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.templates_empty)).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { release.complete(Unit) }
        compose.waitUntil(10_000) { cleanup.isCompleted }
        compose.waitForIdle()
        assertNull(opened)
    }

    @Test fun switchingAccountsDiscardsPendingDeleteConfirmation() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        runBlocking {
            deps.templates.save(PromptTemplate("same", "First template", "", null, "First", RunSettings()))
            deps.accounts.switchTo("secondary")
            deps.templates.save(PromptTemplate("same", "Second template", "", null, "Second", RunSettings()))
            deps.accounts.switchTo("primary")
        }
        compose.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("First template").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText(text(R.string.attachment_remove)) and hasClickAction()).performClick()
        compose.onNodeWithText(text(R.string.templates_confirm_delete)).assertExists()
        compose.runOnIdle { runBlocking { deps.accounts.switchTo("secondary") } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Second template").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText(text(R.string.templates_confirm_delete)).assertCountEquals(0)
        compose.onNode(hasText(text(R.string.attachment_remove)) and hasClickAction()).performClick()
        compose.onNode(hasText(text(R.string.attachment_remove)) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.templates_empty)).fetchSemanticsNodes().isNotEmpty() }
        runBlocking {
            deps.accounts.switchTo("primary")
            assertEquals("First template", deps.templates.templates.first().single().title)
        }
    }

    @Test fun withoutAccountTemplateActionsAreNotAvailable() {
        val deps = FakeUiDependencies(CatalogScenario.EMPTY)
        compose.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        compose.onNodeWithText(text(R.string.no_active_account)).assertExists()
        compose.onAllNodesWithText(text(R.string.templates_new)).assertCountEquals(0)
        compose.onAllNodesWithText(text(R.string.templates_apply)).assertCountEquals(0)
    }

}
