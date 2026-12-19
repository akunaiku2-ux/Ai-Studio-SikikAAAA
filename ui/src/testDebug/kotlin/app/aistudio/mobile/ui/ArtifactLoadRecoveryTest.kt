package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aistudio.mobile.contract.ArtifactFile
import app.aistudio.mobile.contract.ArtifactRepository
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.UiDependencies
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.flow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtifactLoadRecoveryTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun failureIsNotEmptyAndRetryResubscribes() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val attempts = AtomicInteger()
        val deps = object : UiDependencies by base {
            override val artifacts = object : ArtifactRepository by base.artifacts {
                override fun artifactsOf(sessionId: String) = flow {
                    if (attempts.incrementAndGet() == 1) throw CoreError.Network("synthetic")
                    emit(listOf(ArtifactFile("demo.txt", "text", "hello")))
                }
            }
        }
        compose.setContent { ArtifactsScreen(deps, "session", onBack = {}) }
        compose.waitUntil(10_000) { attempts.get() == 1 }
        val error = compose.onNodeWithText(text(R.string.artifacts_load_failure)).assertIsDisplayed()
        assertEquals(LiveRegionMode.Polite, error.fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
        compose.onNodeWithText(text(R.string.artifacts_empty)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.artifacts_share)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.artifacts_retry_load)).performClick()
        compose.waitUntil(10_000) { attempts.get() == 2 }
        compose.onNodeWithText("demo.txt").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.artifacts_load_failure)).assertDoesNotExist()
    }

    @Test fun failureAfterSnapshotClosesPreviewConfirmationAndDisablesExternalActions() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val failNow = CompletableDeferred<Unit>()
        val deps = object : UiDependencies by base {
            override val artifacts = object : ArtifactRepository by base.artifacts {
                override fun artifactsOf(sessionId: String) = flow {
                    emit(listOf(ArtifactFile("index.html", "html", "<h1>Demo</h1>")))
                    failNow.await()
                    throw CoreError.Network("synthetic")
                }
            }
        }
        compose.setContent { ArtifactsScreen(deps, "session", onBack = {}) }
        compose.onNodeWithText("index.html").performClick()
        compose.onNodeWithText(text(R.string.artifacts_browser)).performClick()
        compose.onNodeWithText(text(R.string.artifacts_browser_warning)).assertIsDisplayed()
        compose.runOnIdle { failNow.complete(Unit) }
        compose.onNodeWithText(text(R.string.artifacts_load_failure)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.artifacts_browser_warning)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.artifacts_share)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.artifacts_browser)).assertIsNotEnabled()
    }
    @Test fun observationFailureCancelsAnExportBeforeItCanLaunchAChooser() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val failNow = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Job>()
        val deps = object : UiDependencies by base {
            override val artifacts = object : ArtifactRepository by base.artifacts {
                override fun artifactsOf(sessionId: String) = flow {
                    emit(listOf(ArtifactFile("demo.txt", "text", "hello")))
                    failNow.await()
                    throw CoreError.Network("synthetic")
                }
                override suspend fun export(sessionId: String): String {
                    entered.complete(currentCoroutineContext()[Job]!!)
                    withContext(NonCancellable) { release.await() }
                    return "content://demo/artifact.zip"
                }
            }
        }
        compose.setContent { ArtifactsScreen(deps, "session", onBack = {}) }
        compose.onNodeWithText(text(R.string.artifacts_share)).performClick()
        compose.waitUntil(10_000) { entered.isCompleted }
        val job = kotlinx.coroutines.runBlocking { entered.await() }
        compose.runOnIdle { failNow.complete(Unit) }
        compose.onNodeWithText(text(R.string.artifacts_load_failure)).assertIsDisplayed()
        compose.waitUntil(10_000) { job.isCancelled }
        compose.runOnIdle { release.complete(Unit) }
        compose.onNodeWithText(text(R.string.artifacts_share)).assertIsNotEnabled()
    }

}
