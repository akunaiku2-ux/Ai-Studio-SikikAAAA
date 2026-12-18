package app.aistudio.mobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h640dp")
class TemplateAccessibilityTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun templateActionsRemainReachableAtDoubleFontScale() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        runBlocking { deps.templates.save(PromptTemplate("id", "Demo", "", null, "Prompt", RunSettings())) }
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                PromptTemplatesScreen(deps, onBack = {}, openChat = {})
            }
        }
        fun action(id: Int) = compose.onNode(hasText(text(id)) and hasClickAction())
        action(R.string.templates_apply).performScrollTo().assertIsDisplayed()
        action(R.string.templates_edit).performScrollTo().assertIsDisplayed()
        action(R.string.attachment_remove).performScrollTo().assertIsDisplayed().performClick()
        compose.onNode(hasText(text(R.string.templates_confirm_delete))).assertIsDisplayed()
    }
}
