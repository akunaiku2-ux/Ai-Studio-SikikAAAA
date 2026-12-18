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
        deps.templates.save(first)
        deps.accounts.switchTo("secondary")
        assertTrue(deps.templates.templates.first().isEmpty())
        deps.templates.save(second)
        assertEquals(listOf(second), deps.templates.templates.first())
        deps.accounts.switchTo("primary")
        assertEquals(listOf(first), deps.templates.templates.first())
        deps.templates.delete(first.id)
        assertTrue(deps.templates.templates.first().isEmpty())
        deps.accounts.switchTo("secondary")
        assertEquals(listOf(second), deps.templates.templates.first())
    }

    @Test fun noAccountCannotReadOrSaveTemplates() = runBlocking {
        val deps = FakeUiDependencies(CatalogScenario.EMPTY)
        assertTrue(deps.templates.templates.first().isEmpty())
        try {
            deps.templates.save(template("Private"))
            fail("Expected an account requirement")
        } catch (_: CoreError.Unauthorized) {
            // No template was stored for a missing account.
        }
        deps.templates.delete("same-id")
        deps.accounts.switchTo("primary")
        assertTrue(deps.templates.templates.first().isEmpty())
    }
}
