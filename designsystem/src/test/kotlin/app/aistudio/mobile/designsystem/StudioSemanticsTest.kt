package app.aistudio.mobile.designsystem

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StudioSemanticsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun segmentedGroupExposesSelectionAndRespondsToClick() {
        val selected = mutableStateOf("Terang")
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                SegmentedGroup(listOf("Terang", "Gelap"), selected.value, { it }, { selected.value = it })
            }
        }
        compose.onNodeWithText("Terang").assertIsSelected()
        compose.onNodeWithText("Gelap").assertIsNotSelected().performClick().assertIsSelected()
        compose.onNodeWithText("Terang").assertIsNotSelected()
    }

    @Test fun disabledSegmentedGroupExposesDisabledStateAndDoesNotSelect() {
        val selected = mutableStateOf("Terang")
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                SegmentedGroup(listOf("Terang", "Gelap"), selected.value, { it }, { selected.value = it }, enabled = false)
            }
        }
        compose.onNodeWithText("Terang").assertIsNotEnabled().assertIsSelected()
        compose.onNodeWithText("Gelap").assertIsNotEnabled().assertIsNotSelected()
        compose.runOnIdle { org.junit.Assert.assertEquals("Terang", selected.value) }
    }

    @Test fun reducedMotionKeepsDeterminateAndIndeterminateProgressAccessible() {
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                Column {
                    StudioProgress(Modifier.fillMaxWidth().testTag("known"), fraction = 1.5f)
                    StudioProgress(Modifier.fillMaxWidth().testTag("unknown"), fraction = Float.NaN)
                }
            }
        }
        compose.onNodeWithTag("known").assert(SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(1f, 0f..1f),
        ))
        compose.onNodeWithTag("unknown").assert(SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate,
        ))
    }
}
