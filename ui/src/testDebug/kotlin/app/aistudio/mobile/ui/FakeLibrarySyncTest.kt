package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.CoreError
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FakeLibrarySyncTest {
    @Test fun normalSyncReturnsToIdle() = runBlocking {
        val library = FakeUiDependencies(CatalogScenario.NORMAL).library
        val job = launch { library.sync() }
        library.syncState.first { it == "syncing" }
        job.join()
        assertEquals("idle", library.syncState.first())
    }

    @Test fun failureScenarioReportsErrorAndThrows() = runBlocking {
        val library = FakeUiDependencies(CatalogScenario.FAILURE).library
        try {
            library.sync()
            fail("expected simulated network failure")
        } catch (_: CoreError.Network) {
            assertTrue(library.syncState.first().startsWith("error:"))
        }
    }

    @Test fun cancelledSlowSyncResetsToIdle() = runBlocking {
        val library = FakeUiDependencies(CatalogScenario.SLOW).library
        val job = launch { library.sync() }
        library.syncState.first { it == "syncing" }
        job.cancelAndJoin()
        assertEquals("idle", library.syncState.first())
    }

    @Test fun syncWithoutAccountIsRejected() = runBlocking {
        val library = FakeUiDependencies(CatalogScenario.EMPTY).library
        try {
            library.sync()
            fail("expected missing account error")
        } catch (_: CoreError.Unauthorized) {
            assertTrue(library.syncState.first().startsWith("error:"))
        }
    }
}
