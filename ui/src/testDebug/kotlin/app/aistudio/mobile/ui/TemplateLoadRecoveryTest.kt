package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.TemplateRepository
import app.aistudio.mobile.contract.UiDependencies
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
}
