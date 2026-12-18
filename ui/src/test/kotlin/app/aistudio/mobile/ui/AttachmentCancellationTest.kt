package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.UploadEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentCancellationTest {
    @Test fun lateUploaderCannotDeliverAfterCancellation() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var delivered = false
        val job = launch {
            deliverCompletedUpload(upload = {
                entered.complete(Unit)
                withContext(NonCancellable) { release.await() }
                UploadEvent.Done("demo://late", "image/png", "late.png")
            }, onUploaded = { delivered = true })
        }
        entered.await()
        job.cancel()
        release.complete(Unit)
        job.join()
        assertFalse(delivered)
        assertTrue(job.isCancelled)
    }

    @Test fun successfulUploaderForwardsNameMimeAndUri() = runBlocking {
        var attachment: PendingAttachment? = null
        deliverCompletedUpload(upload = { UploadEvent.Done("demo://file", "image/png", "file.png") },
            onUploaded = { attachment = it })
        assertEquals("file.png", attachment?.name)
        assertEquals(Part.FileData("image/png", "demo://file"), attachment?.part)
        assertTrue(!attachment?.id.isNullOrBlank())
    }

    @Test fun cancelledCallerStillWaitsForCleanupAndResetsBusyState() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val cleaning = CompletableDeferred<Unit>()
        var reset = false
        val job = launch {
            try {
                started.complete(Unit)
                CompletableDeferred<Unit>().await()
            } finally {
                cleanupAttachmentAndReset(cleanup = {
                    cleaning.complete(Unit)
                    release.await()
                }, reset = { reset = true })
            }
        }
        started.await()
        job.cancel()
        cleaning.await()
        assertFalse(reset)
        release.complete(Unit)
        job.join()
        assertTrue(reset)
        assertTrue(job.isCancelled)
    }

    @Test fun resetRunsEvenWhenCleanupFails() = runBlocking {
        var reset = false
        try {
            cleanupAttachmentAndReset(cleanup = { throw IllegalStateException("failure") }, reset = { reset = true })
        } catch (_: IllegalStateException) { }
        assertTrue(reset)
    }
}
