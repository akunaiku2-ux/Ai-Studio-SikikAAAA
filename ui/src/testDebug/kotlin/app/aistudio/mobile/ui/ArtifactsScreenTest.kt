package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aistudio.mobile.contract.ArtifactFile
import app.aistudio.mobile.contract.ArtifactRepository
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtifactsScreenTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun browserPreviewRequiresConfirmationAndCancelDoesNotOpen() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        var opened = 0
        val deps = object : UiDependencies by base {
            override val artifacts = object : ArtifactRepository by base.artifacts {
                override fun artifactsOf(sessionId: String) = flowOf(listOf(ArtifactFile("index.html", "html", "<h1>Demo</h1>")))
                override fun openInExternalBrowser(html: String) { opened++ }
            }
        }
        compose.setContent { ArtifactsScreen(deps, "session", onBack = {}) }
        compose.onNodeWithText("index.html").performClick()
        compose.onNodeWithText(text(R.string.artifacts_browser)).performClick()
        compose.onNodeWithText(text(R.string.artifacts_browser_warning)).assertIsDisplayed()
        assertEquals(0, opened)
        compose.onNodeWithText(text(R.string.close_view)).performClick()
        assertEquals(0, opened)
        compose.onNodeWithText(text(R.string.artifacts_browser)).performClick()
        compose.onNode(hasText(text(R.string.artifacts_browser)) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        assertEquals(1, opened)
    }

    @Test fun changedArtifactRequiresFreshBrowserConfirmationEvenIfOldVersionReturns() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val original = ArtifactFile("index.html", "html", "<h1>First</h1>")
        val changed = original.copy(content = "<h1>Updated</h1>")
        val files = MutableStateFlow(listOf(original))
        val opened = mutableListOf<String>()
        val deps = object : UiDependencies by base {
            override val artifacts = object : ArtifactRepository by base.artifacts {
                override fun artifactsOf(sessionId: String) = files
                override fun openInExternalBrowser(html: String) { opened += html }
            }
        }
        compose.setContent { ArtifactsScreen(deps, "session", onBack = {}) }
        compose.onNodeWithText("index.html").performClick()
        compose.onNodeWithText(text(R.string.artifacts_browser)).performClick()
        compose.onNodeWithText(text(R.string.artifacts_browser_warning)).assertIsDisplayed()
        compose.runOnIdle { files.value = listOf(changed) }
        compose.onAllNodesWithText(text(R.string.artifacts_browser_warning)).assertCountEquals(0)
        assertEquals(emptyList<String>(), opened)
        compose.runOnIdle { files.value = listOf(original) }
        compose.onAllNodesWithText(text(R.string.artifacts_browser_warning)).assertCountEquals(0)
        compose.onNodeWithText(text(R.string.artifacts_browser)).performClick()
        compose.onNode(hasText(text(R.string.artifacts_browser)) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf(original.content), opened)
    }

    @Test fun nonContentExportIsRejectedAndErrorDisplayed() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val deps = object : UiDependencies by base {
            override val artifacts = object : ArtifactRepository by base.artifacts {
                override fun artifactsOf(sessionId: String) = flowOf(listOf(ArtifactFile("demo.txt", "text", "demo")))
                override suspend fun export(sessionId: String) = "file:///private/demo.zip"
            }
        }
        compose.setContent { ArtifactsScreen(deps, "session", onBack = {}) }
        compose.onNodeWithText(text(R.string.artifacts_share)).performClick()
        val notice = compose.onNodeWithText(text(R.string.artifacts_failure)).assertIsDisplayed()
        assertEquals(LiveRegionMode.Polite, notice.fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
    }

    @Test fun pendingExportCannotBeStartedTwice() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        var calls = 0
        val deps = object : UiDependencies by base {
            override val artifacts = object : ArtifactRepository by base.artifacts {
                override fun artifactsOf(sessionId: String) = flowOf(listOf(ArtifactFile("demo.txt", "text", "demo")))
                override suspend fun export(sessionId: String): String {
                    calls++
                    awaitCancellation()
                }
            }
        }
        compose.setContent { ArtifactsScreen(deps, "session", onBack = {}) }
        compose.onNodeWithText(text(R.string.artifacts_share)).performClick()
        compose.onNodeWithText(text(R.string.artifacts_share)).assertIsNotEnabled()
        assertEquals(1, calls)
    }
}
