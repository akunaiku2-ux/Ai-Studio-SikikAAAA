package app.aistudio.mobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h640dp")
class TopBarSemanticsTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun iconActionsExposeLabelsRolesAndMinimumTargets() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        compose.setContent { AiStudioAppRoot(deps) }
        fun check(id: Int) = compose.onNodeWithContentDescription(text(id))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        check(R.string.history)
        check(R.string.new_chat).performClick()
        check(R.string.run_settings_short)
    }
    @Test fun allTopBarActionsStayVisibleAtDoubleFontScale() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                AiStudioAppRoot(deps)
            }
        }
        compose.onNodeWithContentDescription(text(R.string.new_chat)).assertIsDisplayed().performClick()
        for (id in listOf(R.string.history, R.string.new_chat, R.string.run_settings_short)) {
            compose.onNodeWithContentDescription(text(id)).assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        }
    }

}
