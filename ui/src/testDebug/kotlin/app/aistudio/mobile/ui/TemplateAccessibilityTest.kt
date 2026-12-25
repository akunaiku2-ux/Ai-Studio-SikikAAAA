package app.aistudio.mobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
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

    @Test fun eachTemplatesActionsIdentifyTheirTargetAndConfirmationNamesIt() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL, includeBuiltins = false)
        runBlocking {
            deps.templates.save(PromptTemplate("a", "Alpha", "", null, "First", RunSettings()))
            deps.templates.save(PromptTemplate("b", "Beta", "", null, "Second", RunSettings()))
        }
        val resources = RuntimeEnvironment.getApplication().resources
        compose.setContent { PromptTemplatesScreen(deps, onBack = {}, openChat = {}) }
        for (title in listOf("Alpha", "Beta")) {
            for (id in listOf(R.string.templates_apply_named, R.string.templates_edit_named, R.string.templates_delete_named)) {
                compose.onNodeWithContentDescription(resources.getString(id, title)).performScrollTo()
                    .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            }
        }
        compose.onNodeWithContentDescription(resources.getString(R.string.templates_delete_named, "Beta"))
            .performScrollTo().performClick()
        compose.onNode(hasText(resources.getString(R.string.templates_delete_target, "Beta"))).assertIsDisplayed()
    }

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
        compose.onNode(hasText(text(R.string.templates_delete_draft_retained))).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(text(R.string.attachment_remove)) and hasClickAction() and hasAnyAncestor(isDialog()))
            .assertIsDisplayed()
    }
}
