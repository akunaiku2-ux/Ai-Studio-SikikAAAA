package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ChatSession
import app.aistudio.mobile.contract.LibraryRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonTransferCancellationTest {
    private val base = FakeUiDependencies(CatalogScenario.NORMAL)

    @Test fun lateImportDoesNotNavigateAfterCancellation() = runBlocking {
        val session = base.chats.createSession("demo-chat")
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val library = object : LibraryRepository by base.library {
            override suspend fun importJson(json: String): ChatSession {
                entered.complete(Unit)
                withContext(NonCancellable) { release.await() }
                return session
            }
        }
        var navigated = false
        val job = launch { importJsonAndOpen(library, "{}") { navigated = true } }
        entered.await()
        job.cancel()
        release.complete(Unit)
        job.join()
        assertFalse(navigated)
        assertTrue(job.isCancelled)
    }

    @Test fun lateExportDoesNotBeginWritingAfterCancellation() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val library = object : LibraryRepository by base.library {
            override suspend fun exportJson(sessionId: String): String {
                entered.complete(Unit)
                withContext(NonCancellable) { release.await() }
                return "{}"
            }
        }
        var wrote = false
        val job = launch { exportJsonAndWrite(library, "session") { wrote = true } }
        entered.await()
        job.cancel()
        release.complete(Unit)
        job.join()
        assertFalse(wrote)
        assertTrue(job.isCancelled)
    }

    @Test fun completedTransfersForwardTheReturnedData() = runBlocking {
        val session = base.chats.createSession("demo-chat")
        val library = object : LibraryRepository by base.library {
            override suspend fun importJson(json: String) = session
            override suspend fun exportJson(sessionId: String) = "exported:$sessionId"
        }
        var opened: String? = null
        var written: String? = null
        importJsonAndOpen(library, "{}") { opened = it }
        exportJsonAndWrite(library, session.id) { written = it }
        assertEquals(session.id, opened)
        assertEquals("exported:${session.id}", written)
    }

    @Test fun lateWriteDoesNotReturnSuccessAfterCancellation() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val library = object : LibraryRepository by base.library {
            override suspend fun exportJson(sessionId: String) = "{}"
        }
        var reported = false
        val job = launch {
            exportJsonAndWrite(library, "session") {
                entered.complete(Unit)
                withContext(NonCancellable) { release.await() }
            }
            reported = true
        }
        entered.await()
        job.cancel()
        release.complete(Unit)
        job.join()
        assertFalse(reported)
    }
}
