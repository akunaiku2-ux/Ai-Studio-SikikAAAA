package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import app.aistudio.mobile.contract.PreferencesRepository
import app.aistudio.mobile.contract.UiDependencies
import app.aistudio.mobile.contract.UiPreferences
import kotlinx.coroutines.flow.Flow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PreferenceErrorLiveRegionTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    // Kegagalan menyimpan preferensi pada layar akun & penampilan
    // diumumkan sebagai polite live region.
    @Test fun failedPreferenceSaveIsAnnouncedAsPoliteLiveRegion() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val failingPreferences = object : PreferencesRepository {
            override val ui: Flow<UiPreferences> = base.preferences.ui
            override suspend fun update(transform: (UiPreferences) -> UiPreferences) {
                throw IllegalStateException("persist unavailable")
            }
        }
        val deps = object : UiDependencies by base {
            override val preferences: PreferencesRepository = failingPreferences
        }
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(text(R.string.history)).performClick()
        val drawer = compose.onNodeWithTag("drawer_list")
        drawer.performScrollToNode(hasText(text(R.string.settings_account)))
        compose.onNodeWithText(text(R.string.settings_account)).performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.reduce_motion)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text(R.string.reduce_motion)).performScrollTo().performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text(R.string.preference_error)).fetchSemanticsNodes().isNotEmpty()
        }
        val error = compose.onNodeWithText(text(R.string.preference_error))
        error.performScrollTo().assertIsDisplayed()
        assertEquals(
            LiveRegionMode.Polite,
            error.fetchSemanticsNode().config[SemanticsProperties.LiveRegion],
        )
    }
}
