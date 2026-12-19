package app.aistudio.mobile.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.contract.Account
import app.aistudio.mobile.designsystem.AiStudioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h480dp")
class DrawerAccountHeaderTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun headerExposesIdentityStatusAndSwitchActionAsOneButton() {
        val current = mutableStateOf(Account("first", "First User", "first@example.invalid", null, true, false, true))
        var clicks = 0
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                DrawerAccountHeader(current.value) { clicks++ }
            }
        }
        compose.onNodeWithTag("drawer_account").assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        compose.onNodeWithText("First User").assertExists()
        compose.onNodeWithText("first@example.invalid").assertExists()
        compose.onNodeWithText(text(R.string.settings_key_configured)).assertExists()
        compose.onNodeWithText(text(R.string.settings_drive_unlinked)).assertExists()
        compose.onNodeWithText(text(R.string.switch_account)).performClick()
        assertEquals(1, clicks)
        compose.runOnIdle {
            current.value = Account("second", "Second User", "second@example.invalid", null, false, true, true)
        }
        compose.onNodeWithText("Second User").assertExists()
        compose.onNodeWithText(text(R.string.settings_key_missing)).assertExists()
        compose.onNodeWithText(text(R.string.settings_drive_linked)).assertExists()
    }

    @Test fun drawerModesAndSearchStayReachableOnSmallScreenAtDoubleFontScale() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                Box(Modifier.size(width = 320.dp, height = 480.dp)) { AiStudioAppRoot(deps) }
            }
        }
        compose.onNodeWithContentDescription(text(R.string.history)).performClick()
        val drawer = compose.onNodeWithTag("drawer_list")
        for (id in listOf(R.string.drawer_chat, R.string.live_title, R.string.media_title,
            R.string.templates_title, R.string.artifacts_title, R.string.settings_account, R.string.search_history)) {
            drawer.performScrollToNode(hasText(text(id)))
            compose.onNodeWithText(text(id)).assertIsDisplayed()
        }
    }

    @Test fun segmentedDestinationsExposeSelectionAndDisabledArtifacts() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(text(R.string.history)).performClick()
        val drawer = compose.onNodeWithTag("drawer_list")
        drawer.performScrollToNode(hasText(text(R.string.drawer_chat)))
        compose.onNodeWithText(text(R.string.drawer_chat)).assertIsSelected().assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        drawer.performScrollToNode(hasText(text(R.string.artifacts_title)))
        compose.onNodeWithText(text(R.string.artifacts_title)).assertIsNotEnabled().assertHeightIsAtLeast(48.dp)
    }

    @Test fun headerOpensSwitcherFromActualDrawer() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(text(R.string.history)).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("drawer_account").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("drawer_account").performClick()
        compose.onNodeWithText(text(R.string.account_isolation)).assertIsDisplayed()
        compose.onNodeWithText(RuntimeEnvironment.getApplication().getString(
            R.string.account_picker_active, "Akun Demo", "demo@example.invalid"), substring = true).assertExists()
    }
}
