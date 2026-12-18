package app.aistudio.mobile.designsystem

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StudioPressFeedbackTest {
    @get:Rule val compose = createComposeRule()

    @Test fun targetIsNeutralWhenMotionIsReduced() {
        assertEquals(0.96f, pressScaleTarget(pressed = true, reduceMotion = false), 0f)
        assertEquals(1f, pressScaleTarget(pressed = true, reduceMotion = true), 0f)
        assertEquals(1f, pressScaleTarget(pressed = false, reduceMotion = false), 0f)
    }

    @Test fun feedbackDoesNotChangeButtonClickSemantics() {
        var clicks = 0
        compose.setContent {
            AiStudioTheme(reduceAnimations = true, dynamicColor = false) {
                val interaction = remember { MutableInteractionSource() }
                Button(onClick = { clicks++ }, interactionSource = interaction) {
                    Text("Send", Modifier.studioPressFeedback(interaction))
                }
            }
        }
        compose.onNodeWithText("Send").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, clicks) }
    }
}
