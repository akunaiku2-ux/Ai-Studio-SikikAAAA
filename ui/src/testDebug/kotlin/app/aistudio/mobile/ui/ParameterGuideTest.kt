package app.aistudio.mobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ParameterGuideTest {
    @get:Rule val compose = createComposeRule()
    private fun label(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun explanationsExpandAndCollapse() {
        compose.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { ParameterGuide() } }
        val title = label(R.string.guide_system)
        val description = label(R.string.guide_system_description)
        compose.onNodeWithText(description).assertDoesNotExist()
        compose.onNodeWithText(title).performClick()
        compose.onNodeWithText(description).assertIsDisplayed()
        compose.onNodeWithText(title).performClick()
        compose.onNodeWithText(description).assertDoesNotExist()
    }
}
