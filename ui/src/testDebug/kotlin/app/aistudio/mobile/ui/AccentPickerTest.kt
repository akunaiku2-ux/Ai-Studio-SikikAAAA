package app.aistudio.mobile.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aistudio.mobile.contract.ThemeMode
import app.aistudio.mobile.contract.UiPreferences
import app.aistudio.mobile.designsystem.AiStudioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccentPickerTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun dynamicOverrideExplainsDisabledAccentAndPreservesSelection() {
        val prefs = mutableStateOf(UiPreferences(themeMode = ThemeMode.LIGHT, dynamicColor = true, accentId = "ochre"))
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                AccentPicker(prefs.value) { prefs.value = prefs.value.copy(accentId = it) }
            }
        }
        compose.onNodeWithText(text(R.string.settings_accent_dynamic_note)).assertExists()
        compose.onNodeWithText(text(R.string.settings_accent_ochre)).assertIsSelected().assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.settings_accent_default)).assertIsNotEnabled()
        compose.runOnIdle { prefs.value = prefs.value.copy(themeMode = ThemeMode.DUSK) }
        compose.onNodeWithText(text(R.string.settings_accent_dynamic_note)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.settings_accent_default)).assertIsEnabled().performClick()
        assertEquals("default", prefs.value.accentId)
        compose.runOnIdle { prefs.value = prefs.value.copy(themeMode = ThemeMode.SYSTEM) }
        compose.onNodeWithText(text(R.string.settings_accent_default)).assertIsSelected().assertIsNotEnabled()
        compose.runOnIdle { prefs.value = prefs.value.copy(dynamicColor = false) }
        compose.onNodeWithText(text(R.string.settings_accent_default)).assertIsSelected().assertIsEnabled()
    }
}
