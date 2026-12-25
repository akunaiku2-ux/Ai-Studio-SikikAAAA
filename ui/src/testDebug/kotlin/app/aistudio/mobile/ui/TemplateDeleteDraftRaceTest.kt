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
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.TemplateDeleteResult
import app.aistudio.mobile.contract.TemplateRepository
import app.aistudio.mobile.contract.UiDependencies
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TemplateDeleteDraftRaceTest {
    @get:Rule val compose = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()
    private fun text(id: Int) = context.getString(id)
    @Before fun clear() { File(context.filesDir, "template-drafts").deleteRecursively() }

    @Test fun deletionPreservesDraftWrittenByAnotherEditorWhileDeleteIsInFlight() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val account = runBlocking { requireNotNull(base.accounts.active.first()) }
        val template = PromptTemplate("race-id", "Original", "", null, "Prompt", RunSettings(), revision = 9)
        val templates = MutableStateFlow(listOf(template))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val store = TemplateDraftStore(context)
        val old = TemplateDraftData("old", "", "", "older draft")
        val newer = TemplateDraftData("new", "", "", "newer unsaved draft")
        assertEquals(DraftWriteResult.SAVED, store.save(account.id, template.id, template.revision, old))
        val deps = object : UiDependencies by base {
            override val templates = object : TemplateRepository by base.templates {
                override val templates = templates
                override suspend fun deleteIfUnchanged(expected: PromptTemplate): TemplateDeleteResult {
                    entered.complete(Unit)
                    release.await()
                    templates.value = emptyList()
                    return TemplateDeleteResult.Deleted
                }
            }
        }
        compose.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        try {
            compose.onNodeWithText(text(R.string.attachment_remove)).performClick()
            compose.onNodeWithText(text(R.string.templates_delete_draft_retained)).assertExists()
            compose.onNode(hasText(text(R.string.attachment_remove)) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
            compose.waitUntil(10_000) { entered.isCompleted }
            assertEquals(DraftWriteResult.SAVED, store.save(account.id, template.id, template.revision, newer))
            compose.runOnIdle { release.complete(Unit) }
            compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.templates_confirm_delete)).fetchSemanticsNodes().isEmpty() }
            compose.onAllNodesWithText(text(R.string.templates_empty)).assertCountEquals(1)
            assertEquals(newer, store.load(account.id, template.id, template.revision))
        } finally {
            release.complete(Unit)
        }
    }
}
