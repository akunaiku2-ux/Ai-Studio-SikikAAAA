package app.aistudio.mobile.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveOptionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun labelledSwitchIsSingleAccessibleToggleAndEntireRowIsClickable() {
        val label = RuntimeEnvironment.getApplication().getString(R.string.live_camera)
        var checked by mutableStateOf(false)
        var changes = 0
        compose.setContent {
            LiveOption(R.string.live_camera, checked) { checked = it; changes++ }
        }
        compose.onAllNodesWithText(label).assertCountEquals(1)
        compose.onNodeWithText(label)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .assertHeightIsAtLeast(48.dp)
            .assertIsOff()
            .performClick()
            .assertIsOn()
            .performClick()
            .assertIsOff()
        compose.runOnIdle { org.junit.Assert.assertEquals(2, changes) }
    }
}
