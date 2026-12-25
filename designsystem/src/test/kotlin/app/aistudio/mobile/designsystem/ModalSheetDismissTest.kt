package app.aistudio.mobile.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModalSheetDismissTest {
    @get:Rule val compose = createComposeRule()

    @Test fun blockedUserSwipeDoesNotPreventProgrammaticClose() {
        var open by mutableStateOf(true)
        var dismissed = false
        compose.setContent {
            AiStudioTheme(dynamicColor = false) {
                if (open) AiModalSheet(onDismiss = { dismissed = true; open = false }, dismissible = false) {
                    val close = LocalSheetClose.current
                    Box(Modifier.fillMaxWidth().height(200.dp).testTag("sheet_body")) {
                        TextButton(onClick = close) { Text("Complete") }
                    }
                }
            }
        }
        compose.onNodeWithTag("sheet_body").assertIsDisplayed().performTouchInput { swipeDown() }
        compose.runOnIdle { assertFalse(dismissed) }
        compose.onNodeWithTag("sheet_body").assertIsDisplayed()
        compose.onNodeWithText("Complete").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { dismissed }
    }

    @Test fun userSwipeDismissesSheetWhenDismissible() {
        var open by mutableStateOf(true)
        var dismissed = false
        compose.setContent {
            AiStudioTheme(dynamicColor = false) {
                if (open) AiModalSheet(onDismiss = { dismissed = true; open = false }) {
                    Box(Modifier.fillMaxWidth().height(200.dp).testTag("sheet_body")) {
                        Text("Sheet")
                    }
                }
            }
        }
        compose.onNodeWithTag("sheet_body").assertIsDisplayed().performTouchInput { swipeDown() }
        compose.waitUntil(timeoutMillis = 10_000) { dismissed }
    }

    @Test fun programmaticCloseWithReducedMotionSkipsAnimation() {
        var open by mutableStateOf(true)
        var dismissed = false
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                if (open) AiModalSheet(onDismiss = { dismissed = true; open = false }, dismissible = false) {
                    val close = LocalSheetClose.current
                    Box(Modifier.fillMaxWidth().height(200.dp).testTag("sheet_body")) {
                        TextButton(onClick = close) { Text("Complete") }
                    }
                }
            }
        }
        compose.onNodeWithText("Complete").performClick()
        compose.runOnIdle { org.junit.Assert.assertTrue(dismissed) }
    }
}
