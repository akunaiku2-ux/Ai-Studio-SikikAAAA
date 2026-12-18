package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ArtifactRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ArtifactExportCancellationTest {
    @Test fun cancelledScreenDoesNotShareLateExport() = runBlocking {
        val base = FakeUiDependencies(CatalogScenario.NORMAL).artifacts
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val repository = object : ArtifactRepository by base {
            override suspend fun export(sessionId: String): String {
                entered.complete(Unit)
                withContext(NonCancellable) { release.await() }
                return "content://demo/artifact.zip"
            }
        }
        var shared = false
        val job = launch { exportArtifactAndShare(repository, "session") { shared = true } }
        entered.await()
        job.cancel()
        release.complete(Unit)
        job.join()
        assertFalse(shared)
    }

    @Test fun completedExportIsShared() = runBlocking {
        val base = FakeUiDependencies(CatalogScenario.NORMAL).artifacts
        val repository = object : ArtifactRepository by base {
            override suspend fun export(sessionId: String) = "content://demo/$sessionId.zip"
        }
        var result: String? = null
        exportArtifactAndShare(repository, "session") { result = it }
        assertEquals("content://demo/session.zip", result)
    }
}
