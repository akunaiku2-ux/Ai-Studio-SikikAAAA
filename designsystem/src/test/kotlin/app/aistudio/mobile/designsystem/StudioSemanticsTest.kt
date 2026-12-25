package app.aistudio.mobile.designsystem

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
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
import androidx.compose.ui.test.assertTextEquals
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

    @Test fun lazySegmentedItemsExposeRadioSelectionAndMinimumTarget() {
        val selected = mutableStateOf(0)
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                Column(Modifier.selectableGroup()) {
                    repeat(2) { index ->
                        SegmentedItem(selected = index == selected.value, first = index == 0, last = index == 1,
                            enabled = true, onClick = { selected.value = index }) { Text("Choice $index") }
                    }
                }
            }
        }
        compose.onNodeWithText("Choice 0").assertIsSelected().assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        compose.onNodeWithText("Choice 1").assertIsNotSelected().performClick().assertIsSelected()
        compose.onNodeWithText("Choice 0").assertIsNotSelected()
    }

    @Test fun disabledSegmentedItemIsReportedDisabledAndUnselected() {
        val selected = mutableStateOf(0)
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                Column(Modifier.selectableGroup()) {
                    SegmentedItem(selected = selected.value == 0, first = true, last = false,
                        enabled = true, onClick = { selected.value = 0 }) { Text("Aktif") }
                    SegmentedItem(selected = selected.value == 1, first = false, last = true,
                        enabled = false, onClick = { selected.value = 1 }) { Text("Nonaktif") }
                }
            }
        }
        compose.onNodeWithText("Aktif").assertIsSelected()
        compose.onNodeWithText("Nonaktif").assertIsNotEnabled().assertIsNotSelected()
        compose.runOnIdle { org.junit.Assert.assertEquals(0, selected.value) }
    }

    @Test fun tonalIconHasAnAccessibleLabelAndMinimumTargetEvenWhenDisabled() {
        var clicks = 0
        val enabled = mutableStateOf(true)
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                TonalCircleIcon(Sym.Add, "Create", enabled = enabled.value, onClick = { clicks++ })
            }
        }
        val action = compose.onNodeWithContentDescription("Create")
        action.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { org.junit.Assert.assertEquals(1, clicks); enabled.value = false }
        action.assertIsNotEnabled()
    }

    @Test fun tabularTextDisplaysTextVerbatim() {
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                Column {
                    TabularText("1.234.567")
                    TabularText("Total 42")
                }
            }
        }
        compose.onNodeWithText("1.234.567").assertTextEquals("1.234.567")
        compose.onNodeWithText("Total 42").assertTextEquals("Total 42")
    }

    @Test fun symIconSetHasExpectedNamesAndViewport() {
        val expected = listOf(
            Sym.Menu to "Menu", Sym.Tune to "Tune", Sym.Check to "Check", Sym.Add to "Add",
            Sym.Chat to "Chat", Sym.Live to "Live", Sym.Media to "Media",
            Sym.Templates to "Templates", Sym.Code to "Code",
        )
        expected.forEach { (icon, name) ->
            org.junit.Assert.assertEquals(name, icon.name)
            org.junit.Assert.assertEquals(24.dp, icon.defaultWidth)
            org.junit.Assert.assertEquals(24.dp, icon.defaultHeight)
        }
        org.junit.Assert.assertEquals(9, expected.size)
    }

    @Test fun everySymIconRendersThroughTonalCircleIcon() {
        val icons = listOf(
            Sym.Menu, Sym.Tune, Sym.Check, Sym.Add, Sym.Chat, Sym.Live, Sym.Media, Sym.Templates, Sym.Code,
        )
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                Column {
                    icons.forEach { icon -> TonalCircleIcon(icon, icon.name, onClick = {}) }
                }
            }
        }
        icons.forEach { icon -> compose.onNodeWithContentDescription(icon.name).assertExists() }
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

    @Test fun progressClampsNegativeInfinityAndNullFractions() {
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = true) {
                Column {
                    StudioProgress(Modifier.fillMaxWidth().testTag("negative"), fraction = -0.25f)
                    StudioProgress(Modifier.fillMaxWidth().testTag("infinite"), fraction = Float.POSITIVE_INFINITY)
                    StudioProgress(Modifier.fillMaxWidth().testTag("empty"))
                }
            }
        }
        compose.onNodeWithTag("negative").assert(SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(0f, 0f..1f),
        ))
        compose.onNodeWithTag("infinite").assert(SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate,
        ))
        compose.onNodeWithTag("empty").assert(SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate,
        ))
    }

    @Test fun animatedProgressExposesClampedDeterminateValue() {
        compose.setContent {
            AiStudioTheme(dynamicColor = false, reduceAnimations = false) {
                StudioProgress(Modifier.fillMaxWidth().testTag("animated"), fraction = 0.4f)
            }
        }
        compose.onNodeWithTag("animated").assert(SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(0.4f, 0f..1f),
        ))
    }
}
