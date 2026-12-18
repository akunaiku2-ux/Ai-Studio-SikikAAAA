package app.aistudio.mobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h640dp")
class CodeBlockAccessibilityTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun fullScreenActionsRemainReachableAtDoubleFontScale() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                CodeBlockCard("val answer = 42", "kotlin", defaultWrap = false)
            }
        }
        compose.onNode(hasText(text(R.string.code_fullscreen)) and hasClickAction()).performScrollTo().performClick()
        fun dialogAction(label: Int) = compose.onNode(hasText(text(label)) and hasClickAction() and hasAnyAncestor(isDialog()))
        dialogAction(R.string.copy_code).performScrollTo().assertIsDisplayed()
        dialogAction(R.string.code_wrap).performScrollTo().assertIsDisplayed().performClick()
        dialogAction(R.string.code_no_wrap).performScrollTo().assertIsDisplayed()
        dialogAction(R.string.close_view).performScrollTo().assertIsDisplayed().performClick()
    }
}
