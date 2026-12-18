package app.aistudio.mobile.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveScreenAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    @Test fun setupOptionsAreReachableOnSmallScreenWithLargeText() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val proactive = RuntimeEnvironment.getApplication().getString(R.string.live_proactive)
        val start = RuntimeEnvironment.getApplication().getString(R.string.live_start)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                Box(Modifier.size(width = 320.dp, height = 480.dp)) {
                    LiveStreamScreen(deps, onBack = {})
                }
            }
        }
        compose.onNodeWithText(proactive).performScrollTo().assertIsDisplayed().assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText(start).assertIsDisplayed()
    }
}
