package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.TemplateRepository
import app.aistudio.mobile.contract.TemplateSaveResult
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Issue #252: baseline editor untuk templat besar disimpan ringan
 * (id+revision). Deteksi perubahan dan simpan tetap eksak via revision;
 * settings yang tidak diedit editor diambil dari data tersimpan terkini.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TemplateEditorLargeSnapshotTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun largeTemplate() = PromptTemplate(
        id = "large-1",
        title = "Large",
        category = "",
        systemInstruction = null,
        userPrompt = "x".repeat(70_000),
        settings = RunSettings(temperature = 0.5, stopSequences = listOf("STOP")),
        revision = 7,
    )

    @Test fun largeTemplateSavesByRevisionAfterRecreationAndPreservesSettings() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val large = largeTemplate()
        var attempted: PromptTemplate? = null
        val deps = object : UiDependencies by base {
            override val templates = object : TemplateRepository by base.templates {
                override val templates = MutableStateFlow(listOf(large))
                override suspend fun saveIfUnchanged(expected: PromptTemplate): TemplateSaveResult {
                    attempted = expected
                    return TemplateSaveResult.Saved(expected.copy(revision = 8))
                }
            }
        }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        compose.onNodeWithText(text(R.string.templates_edit)).performClick()
        val title = compose.onNodeWithText(text(R.string.templates_name))
        title.performTextClearance()
        title.performTextInput("Large title")
        // Recreation memaksa baseline melewati TemplateSnapshotSaver:
        // konten besar hanya boleh tersimpan sebagai (id, revision).
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(text(R.string.templates_name)).assertTextContains("Large title")
        compose.onNodeWithText(text(R.string.run_save)).performClick()
        val saved = attempted
        assertEquals("Large title", saved?.title)
        assertEquals(7L, saved?.revision)
        assertEquals(large.settings, saved?.settings)
        assertEquals(large.userPrompt, saved?.userPrompt)
    }

    @Test fun largeTemplateRevisionChangeAfterRecreationBlocksSave() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val large = largeTemplate()
        val stored = MutableStateFlow(listOf(large))
        var attempted: PromptTemplate? = null
        val deps = object : UiDependencies by base {
            override val templates = object : TemplateRepository by base.templates {
                override val templates = stored
                override suspend fun saveIfUnchanged(expected: PromptTemplate): TemplateSaveResult {
                    attempted = expected
                    return TemplateSaveResult.Saved(expected.copy(revision = 8))
                }
            }
        }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        compose.onNodeWithText(text(R.string.templates_edit)).performClick()
        restoration.emulateSavedInstanceStateRestore()
        // Perubahan tersimpan lain menaikkan revision: baseline ringan
        // harus mendeteksinya dan memblokir simpan.
        compose.runOnIdle { stored.value = listOf(large.copy(title = "Changed elsewhere", revision = 8)) }
        compose.onNodeWithText(text(R.string.templates_changed)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.run_save)).assertIsNotEnabled()
        assertNull(attempted)
    }
}
