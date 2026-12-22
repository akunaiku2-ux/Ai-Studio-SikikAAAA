package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DraftCleanupNoticeTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)
    @Before fun clear() { DraftCleanupNotice.dismiss(DraftCleanupNotice.current.value) }
    @After fun clean() { DraftCleanupNotice.dismiss(DraftCleanupNotice.current.value) }

    @Test fun staleDismissalDoesNotHideNewFailure() {
        DraftCleanupNotice.report()
        val first = DraftCleanupNotice.current.value
        DraftCleanupNotice.report()
        val second = DraftCleanupNotice.current.value
        assertNotEquals(first, second)
        DraftCleanupNotice.dismiss(first)
        assertEquals(second, DraftCleanupNotice.current.value)
        DraftCleanupNotice.dismiss(second)
        assertEquals(0L, DraftCleanupNotice.current.value)
    }

    @Test fun warningAppearsAtRootAndCanBeDismissed() {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        compose.setContent { AiStudioAppRoot(deps) }
        compose.runOnIdle { DraftCleanupNotice.report() }
        val warning = compose.onNodeWithText(text(R.string.draft_cleanup_warning))
        warning.assertIsDisplayed()
        assertEquals(LiveRegionMode.Polite, warning.fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
        compose.onNodeWithText(text(R.string.close_view)).performClick()
        warning.assertDoesNotExist()
    }
}
