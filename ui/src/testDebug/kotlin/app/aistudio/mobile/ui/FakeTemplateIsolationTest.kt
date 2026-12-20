package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FakeTemplateIsolationTest {
    private fun template(title: String) = PromptTemplate("same-id", title, "", null, "Prompt", RunSettings())

    @Test fun sameIdSaveAndDeleteAreIsolatedByAccount() = runBlocking {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val first = template("First")
        val second = template("Second")
        suspend fun userRows() = deps.templates.templates.first().filter { it.id == "same-id" }
        deps.templates.save(first)
        deps.accounts.switchTo("secondary")
        assertTrue(userRows().isEmpty())
        deps.templates.save(second)
        assertEquals(listOf(second.copy(revision = 1)), userRows())
        deps.accounts.switchTo("primary")
        assertEquals(listOf(first.copy(revision = 1)), userRows())
        deps.templates.delete(first.id)
        assertTrue(userRows().isEmpty())
        deps.accounts.switchTo("secondary")
        assertEquals(listOf(second.copy(revision = 1)), userRows())
    }

    @Test fun noAccountSeesOnlyBuiltinsAndCannotSaveTemplates() = runBlocking {
        val deps = FakeUiDependencies(CatalogScenario.EMPTY)
        assertEquals(catalogBuiltinTemplates(), deps.templates.templates.first())
        try {
            deps.templates.save(template("Private"))
            fail("Expected an account requirement")
        } catch (_: CoreError.Unauthorized) { }
        deps.templates.delete("builtin-ringkas")
        deps.accounts.switchTo("primary")
        assertEquals(catalogBuiltinTemplates(), deps.templates.templates.first())
    }

    @Test fun builtinsCanBeOverriddenHiddenAndRestoredWithoutAffectingAnotherAccount() = runBlocking {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val original = catalogBuiltinTemplates().first()
        val edited = original.copy(title = "Personal edit")
        deps.templates.save(edited)
        assertEquals(edited.copy(revision = 1), deps.templates.templates.first().single { it.id == original.id })
        deps.accounts.switchTo("secondary")
        assertEquals(original, deps.templates.templates.first().single { it.id == original.id })
        deps.accounts.switchTo("primary")
        deps.templates.delete(original.id)
        assertTrue(deps.templates.templates.first().none { it.id == original.id })
        deps.accounts.switchTo("secondary")
        assertEquals(original, deps.templates.templates.first().single { it.id == original.id })
        deps.accounts.switchTo("primary")
        deps.templates.save(edited)
        assertEquals(edited.copy(revision = 3), deps.templates.templates.first().single { it.id == original.id })
    }
}
