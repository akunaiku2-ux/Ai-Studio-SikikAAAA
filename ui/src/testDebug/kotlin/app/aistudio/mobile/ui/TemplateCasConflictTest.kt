package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.TemplateDeleteResult
import app.aistudio.mobile.contract.TemplateRepository
import app.aistudio.mobile.contract.TemplateSaveResult
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TemplateCasConflictTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun saveConflictKeepsEditsAndOriginalExpectedRevision() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val template = PromptTemplate("id", "Original", "", null, "Prompt", RunSettings(), revision = 12)
        var attempted: PromptTemplate? = null
        val deps = object : UiDependencies by base {
            override val templates = object : TemplateRepository by base.templates {
                override val templates = MutableStateFlow(listOf(template))
                override suspend fun saveIfUnchanged(expected: PromptTemplate): TemplateSaveResult {
                    attempted = expected
                    return TemplateSaveResult.Conflict
                }
            }
        }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        compose.onNodeWithText(text(R.string.templates_edit)).performClick()
        val title = compose.onNodeWithText(text(R.string.templates_name))
        title.performTextClearance()
        title.performTextInput("My changes")
        compose.onNodeWithText(text(R.string.run_save)).performClick()
        compose.onNodeWithText(text(R.string.templates_changed)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.run_save)).assertIsNotEnabled()
        title.assertTextContains("My changes")
        assertEquals(template.copy(title = "My changes"), attempted)
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(text(R.string.templates_changed)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.run_save)).assertIsNotEnabled()
        title.assertTextContains("My changes")
    }

    @Test fun deleteConflictRetainsDialogAndRequiresReconfirmation() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val template = PromptTemplate("id", "Original", "", null, "Prompt", RunSettings(), revision = 9)
        var attempted: PromptTemplate? = null
        val deps = object : UiDependencies by base {
            override val templates = object : TemplateRepository by base.templates {
                override val templates = MutableStateFlow(listOf(template))
                override suspend fun deleteIfUnchanged(expected: PromptTemplate): TemplateDeleteResult {
                    attempted = expected
                    return TemplateDeleteResult.Conflict
                }
            }
        }
        compose.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        compose.onNodeWithText(text(R.string.attachment_remove)).performClick()
        val confirm = hasText(text(R.string.attachment_remove)) and hasClickAction() and hasAnyAncestor(isDialog())
        compose.onNode(confirm).performClick()
        compose.onNodeWithText(text(R.string.templates_changed)).assertIsDisplayed()
        compose.onNode(confirm).assertIsNotEnabled()
        assertEquals(template, attempted)
    }
}
