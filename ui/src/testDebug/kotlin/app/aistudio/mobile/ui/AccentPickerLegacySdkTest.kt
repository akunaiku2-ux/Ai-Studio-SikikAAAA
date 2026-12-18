package app.aistudio.mobile.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.aistudio.mobile.contract.ThemeMode
import app.aistudio.mobile.contract.UiPreferences
import app.aistudio.mobile.designsystem.AiStudioTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccentPickerLegacySdkTest {
    @get:Rule val compose = createComposeRule()
    @Test fun storedAccentRemainsAvailableWhenDynamicColorIsUnsupported() {
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                AccentPicker(UiPreferences(themeMode = ThemeMode.LIGHT, dynamicColor = true), sdkInt = 28) { }
            }
        }
        val resources = RuntimeEnvironment.getApplication()
        compose.onNodeWithText(resources.getString(R.string.settings_accent_default)).assertIsEnabled()
        compose.onNodeWithText(resources.getString(R.string.settings_accent_ochre)).assertIsEnabled()
        compose.onNodeWithText(resources.getString(R.string.settings_accent_dynamic_note)).assertDoesNotExist()
    }
}
