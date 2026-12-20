package app.aistudio.mobile.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.aistudio.mobile.designsystem.StudioPalette
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CatalogComponentsTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun segmentStateAndDisabledControlsWorkAcrossFourPalettes() {
        val palette = mutableStateOf(StudioPalette.LIGHT)
        compose.setContent { CatalogComponents(palette.value, onBack = {}) }
        for (theme in listOf(StudioPalette.LIGHT, StudioPalette.DARK, StudioPalette.DUSK, StudioPalette.OLED)) {
            compose.runOnIdle { palette.value = theme }
            compose.onNodeWithText(text(R.string.catalog_components_option_two)).performScrollTo().assertIsEnabled().performClick()
            compose.onNodeWithText(text(R.string.catalog_components_option_two)).assertIsSelected()
        }
        compose.onNodeWithContentDescription(text(R.string.catalog_components_enabled)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.catalog_components_option_one)).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithContentDescription(text(R.string.catalog_components_icon)).performScrollTo().assertIsNotEnabled()
    }

    @Test fun sheetCanBeOpenedAndClosedWithReducedMotion() {
        compose.setContent { CatalogComponents(StudioPalette.DARK, onBack = {}) }
        compose.onNodeWithContentDescription(text(R.string.catalog_components_reduce_motion)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.catalog_components_sheet_open)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.catalog_components_sheet_body)).assertExists()
        compose.onNodeWithText(text(R.string.close_view)).performClick()
        compose.onNodeWithText(text(R.string.catalog_components_sheet_body)).assertDoesNotExist()
    }
}
