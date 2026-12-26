package app.aistudio.mobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.aistudio.mobile.designsystem.AiStudioTheme
import app.aistudio.mobile.designsystem.Sym
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DrawerModeItemTest {
    @get:Rule val compose = createComposeRule()

    @Test fun selectedItemIsMarkedSelectedEnabledAndClickable() {
        val selected = mutableStateOf("chat")
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                Column {
                    DrawerModeItem("Chat", Sym.Chat, selected = selected.value == "chat", first = true,
                        onClick = { selected.value = "chat" })
                    DrawerModeItem("Live", Sym.Live, selected = selected.value == "live", last = true,
                        onClick = { selected.value = "live" })
                }
            }
        }
        compose.onNodeWithText("Chat").assertIsSelected().assertIsEnabled().assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        compose.onNodeWithText("Live").assertIsNotSelected()
        compose.onNodeWithText("Live").performClick()
        compose.onNodeWithText("Live").assertIsSelected()
        compose.onNodeWithText("Chat").assertIsNotSelected()
    }

    @Test fun disabledItemCannotBeSelectedByClick() {
        var clicked = false
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                Column {
                    DrawerModeItem("Artifacts", Sym.Code, selected = false, enabled = false,
                        onClick = { clicked = true })
                }
            }
        }
        compose.onNodeWithText("Artifacts").assertIsNotEnabled().assertIsNotSelected().assertHeightIsAtLeast(48.dp)
        // Node disabled tidak memasang aksi klik; performClick yang melempar
        // AssertionError tertangkap di sini — yang penting onClick tidak jalan.
        runCatching { compose.onNodeWithText("Artifacts").performClick() }
        compose.runOnIdle { assertEquals(false, clicked) }
    }
}
