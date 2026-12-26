package app.aistudio.mobile.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.TemplateRepository
import app.aistudio.mobile.contract.TemplateSaveResult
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
class TemplateSaveDraftRaceTest {
    @get:Rule val compose = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()
    private fun text(id: Int) = context.getString(id)
    @Before fun clear() { File(context.filesDir, "template-drafts").deleteRecursively() }

    @Test fun successfulSaveDoesNotDeleteAnotherEditorsSameRevisionDraft() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val account = runBlocking { requireNotNull(base.accounts.active.first()) }
        val template = PromptTemplate("save-race", "Original", "", null, "Prompt", RunSettings(), revision = 9)
        val source = MutableStateFlow(listOf(template))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val store = TemplateDraftStore(context)
        val newer = TemplateDraftData("Other editor", "", "", "unsaved")
        val deps = object : UiDependencies by base {
            override val templates = object : TemplateRepository by base.templates {
                override val templates = source
                override suspend fun saveIfUnchanged(expected: PromptTemplate): TemplateSaveResult {
                    entered.complete(Unit)
                    release.await()
                    return TemplateSaveResult.Saved(expected.copy(revision = expected.revision + 1))
                }
            }
        }
        compose.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        try {
            compose.onNodeWithText(text(R.string.templates_edit)).performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.templates_name)).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(text(R.string.templates_name)).performTextInput(" edited")
            compose.waitUntil(10_000) { store.load(account.id, template.id, template.revision) != null }
            compose.onNodeWithText(text(R.string.run_save)).performClick()
            compose.waitUntil(10_000) { entered.isCompleted }
            assertEquals(DraftWriteResult.SAVED, store.save(account.id, template.id, template.revision, newer, writer = TemplateDraftWriter()))
            compose.runOnIdle { release.complete(Unit) }
            compose.waitUntil(10_000) { compose.onAllNodesWithText(text(R.string.templates_name)).fetchSemanticsNodes().isEmpty() }
            assertEquals(newer, store.load(account.id, template.id, template.revision))
        } finally {
            release.complete(Unit)
        }
    }
}
