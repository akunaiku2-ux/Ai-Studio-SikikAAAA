package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.TemplateSaveResult
import app.aistudio.mobile.contract.TemplateRepository
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TemplateEditorBusyTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun failedSaveReenablesFieldsWithoutLosingTheirContents() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val result = CompletableDeferred<Unit>()
        val deps = object : UiDependencies by base {
            override val templates = object : TemplateRepository by base.templates {
                override suspend fun saveIfUnchanged(expected: PromptTemplate): TemplateSaveResult { result.await(); return TemplateSaveResult.Saved(expected) }
            }
        }
        compose.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        compose.onNodeWithText(text(R.string.templates_new)).performClick()
        val title = compose.onNodeWithText(text(R.string.templates_name))
        val prompt = compose.onNodeWithText(text(R.string.composer_hint))
        title.performTextInput("My template")
        prompt.performTextInput("My prompt")
        compose.onNodeWithText(text(R.string.run_save)).performClick()
        title.assertIsNotEnabled()
        prompt.assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.templates_category)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.run_system_instruction)).assertIsNotEnabled()
        compose.runOnIdle { result.completeExceptionally(CoreError.Network("offline")) }
        val notice = compose.onNodeWithText(text(R.string.templates_failure)).fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, notice.config[SemanticsProperties.LiveRegion])
        title.assertIsEnabled().assertTextContains("My template")
        prompt.assertIsEnabled().assertTextContains("My prompt")
    }
}
