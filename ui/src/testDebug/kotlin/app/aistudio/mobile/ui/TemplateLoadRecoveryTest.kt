package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.aistudio.mobile.contract.MediaResolution
import app.aistudio.mobile.contract.SafetySetting
import app.aistudio.mobile.contract.ThinkingConfig
import app.aistudio.mobile.contract.ThinkingLevel
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.TemplateSaveResult
import app.aistudio.mobile.contract.TemplateDeleteResult
import app.aistudio.mobile.contract.TemplateRepository
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TemplateLoadRecoveryTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun loadFailureDoesNotPretendToBeEmptyAndRetryResubscribes() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val attempts = AtomicInteger()
        val deps = object : UiDependencies by base {
            override val templates = object : TemplateRepository by base.templates {
                override val templates = flow {
                    if (attempts.incrementAndGet() == 1) throw CoreError.Network("synthetic failure")
                    emit(listOf(PromptTemplate("id", "Recovered", "", null, "Prompt", RunSettings())))
                }
            }
        }
        compose.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        compose.waitUntil(10_000) { attempts.get() == 1 }
        val error = compose.onNodeWithText(text(R.string.templates_load_failure)).assertIsDisplayed()
        assertEquals(LiveRegionMode.Polite, error.fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
        compose.onNodeWithText(text(R.string.templates_empty)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.templates_new)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.templates_retry_load)).performClick()
        compose.waitUntil(10_000) { attempts.get() == 2 }
        compose.onNodeWithText("Recovered").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.templates_load_failure)).assertDoesNotExist()
    }
    @Test fun openEditorKeepsTextAndCanRetryWhenListObservationFails() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val failNow = CompletableDeferred<Unit>()
        val attempts = AtomicInteger()
        val template = PromptTemplate("id", "Original", "", null, "Prompt", RunSettings())
        val deps = object : UiDependencies by base {
            override val templates = object : TemplateRepository by base.templates {
                override val templates = flow {
                    val attempt = attempts.incrementAndGet()
                    emit(listOf(template))
                    if (attempt == 1) {
                        failNow.await()
                        throw CoreError.Network("synthetic")
                    }
                }
            }
        }
        compose.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        compose.onNodeWithText(text(R.string.templates_edit)).performClick()
        val title = compose.onNodeWithText(text(R.string.templates_name))
        title.performTextClearance()
        title.performTextInput("Unsubmitted edit")
        compose.runOnIdle { failNow.complete(Unit) }
        val dialogError = hasText(text(R.string.templates_load_failure)) and hasAnyAncestor(isDialog())
        compose.onNode(dialogError).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.run_save)).assertIsNotEnabled()
        title.assertTextContains("Unsubmitted edit")
        compose.onNode(hasText(text(R.string.templates_retry_load)) and hasAnyAncestor(isDialog())).performScrollTo().performClick()
        compose.waitUntil(10_000) { attempts.get() == 2 }
        compose.onNodeWithText(text(R.string.run_save)).assertIsEnabled()
        title.assertTextContains("Unsubmitted edit")
    }

    @Test fun openDeleteDialogRequiresFreshListAndAllowsRetry() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val failNow = CompletableDeferred<Unit>()
        val attempts = AtomicInteger()
        val template = PromptTemplate("id", "Target", "", null, "Prompt", RunSettings())
        val deps = object : UiDependencies by base {
            override val templates = object : TemplateRepository by base.templates {
                override val templates = flow {
                    val attempt = attempts.incrementAndGet()
                    emit(listOf(template))
                    if (attempt == 1) {
                        failNow.await()
                        throw CoreError.Network("synthetic")
                    }
                }
            }
        }
        compose.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        compose.onNodeWithText(text(R.string.attachment_remove)).performClick()
        compose.runOnIdle { failNow.complete(Unit) }
        val confirm = hasText(text(R.string.attachment_remove)) and hasClickAction() and hasAnyAncestor(isDialog())
        compose.onNode(confirm).assertIsNotEnabled()
        compose.onNode(hasText(text(R.string.templates_retry_load)) and hasAnyAncestor(isDialog())).performClick()
        compose.waitUntil(10_000) { attempts.get() == 2 }
        compose.onNode(confirm).assertIsEnabled()
    }

    @Test fun externallyRemovedTemplateKeepsEditorTextButDisablesSaving() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val template = PromptTemplate("id", "Original", "", null, "Prompt", RunSettings())
        val source = MutableStateFlow(listOf(template))
        val deps = object : UiDependencies by base {
            override val templates = object : TemplateRepository by base.templates {
                override val templates = source
            }
        }
        compose.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        compose.onNodeWithText(text(R.string.templates_edit)).performClick()
        val title = compose.onNodeWithText(text(R.string.templates_name))
        title.performTextClearance()
        title.performTextInput("Keep my changes")
        compose.runOnIdle { source.value = emptyList() }
        compose.onNodeWithText(text(R.string.templates_missing)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.run_save)).assertIsNotEnabled()
        title.assertTextContains("Keep my changes")
    }

    @Test fun changedTemplatePreservesEditsAndBlocksOverwritingNewerContent() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val original = PromptTemplate("id", "Original", "", null, "Prompt", RunSettings())
        val source = MutableStateFlow(listOf(original))
        val deps = object : UiDependencies by base {
            override val templates = object : TemplateRepository by base.templates {
                override val templates = source
            }
        }
        compose.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        compose.onNodeWithText(text(R.string.templates_edit)).performClick()
        val title = compose.onNodeWithText(text(R.string.templates_name))
        title.performTextClearance()
        title.performTextInput("My unsaved change")
        compose.runOnIdle { source.value = listOf(original.copy(userPrompt = "Someone else's change")) }
        compose.onNodeWithText(text(R.string.templates_changed)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.run_save)).assertIsNotEnabled()
        title.assertTextContains("My unsaved change")
    }

    @Test fun deleteRequiresConfirmationOfCurrentTemplateVersion() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val original = PromptTemplate("id", "Original", "", null, "Prompt", RunSettings())
        val source = MutableStateFlow(listOf(original))
        val deleted = mutableListOf<String>()
        val deps = object : UiDependencies by base {
            override val templates = object : TemplateRepository by base.templates {
                override val templates = source
                override suspend fun deleteIfUnchanged(expected: PromptTemplate): TemplateDeleteResult { deleted.add(expected.id); return TemplateDeleteResult.Deleted }
            }
        }
        compose.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        compose.onNodeWithText(text(R.string.attachment_remove)).performClick()
        compose.runOnIdle { source.value = listOf(original.copy(title = "Updated")) }
        val confirm = hasText(text(R.string.attachment_remove)) and hasClickAction() and hasAnyAncestor(isDialog())
        compose.onNodeWithText(text(R.string.templates_changed)).assertIsDisplayed()
        compose.onNode(confirm).assertIsNotEnabled()
        assertEquals(emptyList<String>(), deleted)
        compose.onNodeWithText(text(R.string.close_view)).performClick()
        compose.onNodeWithText(text(R.string.attachment_remove)).performClick()
        compose.onNode(confirm).assertIsEnabled().performClick()
        compose.waitUntil(10_000) { deleted.isNotEmpty() }
        assertEquals(listOf("id"), deleted)
    }

    @Test fun recreationKeepsOriginalVersionAndUnsavedEditWhenSourceChanged() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val original = PromptTemplate("id", "Original", "", null, "Prompt", RunSettings())
        val source = MutableStateFlow(listOf(original))
        val deps = object : UiDependencies by base {
            override val templates = object : TemplateRepository by base.templates {
                override val templates = source
            }
        }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        compose.onNodeWithText(text(R.string.templates_edit)).performClick()
        val title = compose.onNodeWithText(text(R.string.templates_name))
        title.performTextClearance()
        title.performTextInput("Unsaved draft")
        compose.runOnIdle { source.value = listOf(original.copy(userPrompt = "Newer version")) }
        compose.onNodeWithText(text(R.string.templates_changed)).performScrollTo().assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(text(R.string.templates_changed)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.run_save)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.templates_name)).assertTextContains("Unsaved draft")
    }

    @Test fun recreationKeepsEditorWhenOriginalWasRemoved() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val original = PromptTemplate("id", "Original", "", null, "Prompt", RunSettings())
        val source = MutableStateFlow(listOf(original))
        val deps = object : UiDependencies by base {
            override val templates = object : TemplateRepository by base.templates {
                override val templates = source
            }
        }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        compose.onNodeWithText(text(R.string.templates_edit)).performClick()
        val title = compose.onNodeWithText(text(R.string.templates_name))
        title.performTextClearance()
        title.performTextInput("Keep this text")
        compose.runOnIdle { source.value = emptyList() }
        compose.onNodeWithText(text(R.string.templates_missing)).performScrollTo().assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(text(R.string.templates_missing)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.run_save)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.templates_name)).assertTextContains("Keep this text")
    }

    @Test fun recreationPreservesAllOriginalSettingsWhenSavingEditedTemplate() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        val settings = RunSettings(temperature = 0.5, topP = 0.7, topK = 4, maxOutputTokens = 300,
            stopSequences = listOf("end", "stop"), thinking = ThinkingConfig(ThinkingLevel.HIGH, 256, false),
            mediaResolution = MediaResolution.HIGH, responseMimeType = "application/json",
            responseSchemaJson = "{}", safety = listOf(SafetySetting("category", "threshold")))
        val original = PromptTemplate("id", "Original", "Category", "System", "Prompt", settings, revision = 7)
        val source = MutableStateFlow(listOf(original))
        val saved = java.util.concurrent.CopyOnWriteArrayList<PromptTemplate>()
        val deps = object : UiDependencies by base {
            override val templates = object : TemplateRepository by base.templates {
                override val templates = source
                override suspend fun saveIfUnchanged(expected: PromptTemplate): TemplateSaveResult { saved.add(expected); return TemplateSaveResult.Saved(expected) }
            }
        }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        compose.onNodeWithText(text(R.string.templates_edit)).performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(text(R.string.run_save)).assertIsEnabled().performClick()
        compose.waitUntil(10_000) { saved.size == 1 }
        assertEquals(original, saved.single())
    }

}
