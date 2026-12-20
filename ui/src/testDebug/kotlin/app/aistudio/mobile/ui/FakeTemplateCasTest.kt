package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.TemplateDeleteResult
import app.aistudio.mobile.contract.TemplateSaveResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeTemplateCasTest {
    @Test fun staleUpdateDeleteAndRecreatedIdsCannotOverwrite() = runBlocking {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val original = PromptTemplate("same", "First", "", null, "Prompt", RunSettings())
        val first = (deps.templates.saveIfUnchanged(original) as TemplateSaveResult.Saved).template
        assertEquals(1L, first.revision)
        val second = (deps.templates.saveIfUnchanged(first.copy(title = "Second")) as TemplateSaveResult.Saved).template
        assertEquals(2L, second.revision)
        assertEquals(TemplateSaveResult.Conflict, deps.templates.saveIfUnchanged(first))
        assertEquals(TemplateDeleteResult.Conflict, deps.templates.deleteIfUnchanged(first))
        assertEquals(TemplateDeleteResult.Deleted, deps.templates.deleteIfUnchanged(second))
        assertEquals(TemplateSaveResult.Conflict, deps.templates.saveIfUnchanged(original))
        deps.templates.save(original.copy(title = "Replacement"))
        val replacement = deps.templates.templates.first().single()
        assertEquals(4L, replacement.revision)
        assertEquals(TemplateDeleteResult.Conflict, deps.templates.deleteIfUnchanged(first))
        assertEquals(TemplateSaveResult.Conflict, deps.templates.saveIfUnchanged(second))
        assertEquals(replacement, deps.templates.templates.first().single())
    }

    @Test fun revisionsAndConflictsAreIsolatedBetweenAccounts() = runBlocking {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val template = PromptTemplate("same", "First", "", null, "Prompt", RunSettings())
        val primary = (deps.templates.saveIfUnchanged(template) as TemplateSaveResult.Saved).template
        deps.accounts.switchTo("secondary")
        assertTrue(deps.templates.templates.first().isEmpty())
        val secondary = (deps.templates.saveIfUnchanged(template.copy(title = "Second")) as TemplateSaveResult.Saved).template
        assertEquals(1L, secondary.revision)
        deps.accounts.switchTo("primary")
        assertEquals(primary, deps.templates.templates.first().single())
        assertEquals(TemplateDeleteResult.Deleted, deps.templates.deleteIfUnchanged(primary))
        deps.accounts.switchTo("secondary")
        assertEquals(secondary, deps.templates.templates.first().single())
    }
}
