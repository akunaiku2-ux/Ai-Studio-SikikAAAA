package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ArtifactFile
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.UploadEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// Pengiriman hasil unggahan dan pembersihan lampiran: hasil basi dari
// uploader non-kooperatif tidak boleh pernah terlampir, dan reset UI
// selalu terjadi walau pemanggil sudah dibatalkan atau cleanup gagal.
class AttachmentDeliveryTest {

    @Test fun completedUploadIsDeliveredOnce() = runBlocking {
        var delivered: PendingAttachment? = null
        deliverCompletedUpload(
            upload = { UploadEvent.Done("file:///docs/a.txt", "text/plain", "a.txt") },
            onUploaded = { delivered = it },
        )
        val attachment = delivered
        assertTrue(attachment != null)
        assertEquals("a.txt", attachment!!.name)
        assertEquals(Part.FileData("text/plain", "file:///docs/a.txt"), attachment.part)
    }

    @Test fun staleUploadResultIsNeverDeliveredAfterCancellation() = runBlocking {
        var deliveries = 0
        val job = async {
            deliverCompletedUpload(
                upload = {
                    withContext(NonCancellable) { delay(50) }
                    UploadEvent.Done("file:///docs/a.txt", "text/plain", "a.txt")
                },
                onUploaded = { deliveries++ },
            )
        }
        delay(10)
        job.cancel()
        val failure = runCatching { job.await() }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertEquals(0, deliveries)
    }

    @Test fun cleanupRunsAndResetsEvenWhenCallerAlreadyCancelled() = runBlocking {
        var cleaned = false
        var reset = false
        val job = launch {
            cancel()
            cleanupAttachmentAndReset({ cleaned = true }, { reset = true })
        }
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(cleaned)
        assertTrue(reset)
    }

    @Test fun resetStillRunsWhenCleanupThrows() {
        var reset = false
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                cleanupAttachmentAndReset({ throw IllegalStateException("cleanup failed") }, { reset = true })
            }
        }
        assertTrue(reset)
    }

    @Test fun artifactTreeBuildsSortedEntriesAndSkipsUnsafePaths() {
        val files = listOf(
            ArtifactFile("src/main/App.kt", "kotlin", ""),
            ArtifactFile("README.md", null, ""),
            ArtifactFile("src/util/Helper.kt", "kotlin", ""),
            ArtifactFile("../evil.txt", null, ""),
            ArtifactFile("a//b.txt", null, ""),
            ArtifactFile("a\\win.txt", null, ""),
            ArtifactFile("./dot.txt", null, ""),
        )
        assertEquals(
            listOf(
                ArtifactEntry("README.md", "README.md", 0, false),
                ArtifactEntry("src", "src", 0, true),
                ArtifactEntry("src/main", "main", 1, true),
                ArtifactEntry("src/main/App.kt", "App.kt", 2, false),
                ArtifactEntry("src/util", "util", 1, true),
                ArtifactEntry("src/util/Helper.kt", "Helper.kt", 2, false),
            ),
            artifactTree(files, closed = emptySet()),
        )
    }

    @Test fun artifactTreeHidesDescendantsOfClosedFolders() {
        val files = listOf(
            ArtifactFile("src/main/App.kt", "kotlin", ""),
            ArtifactFile("src/util/Helper.kt", "kotlin", ""),
        )
        assertEquals(
            listOf(
                ArtifactEntry("src", "src", 0, true),
                ArtifactEntry("src/main", "main", 1, true),
                ArtifactEntry("src/main/App.kt", "App.kt", 2, false),
                ArtifactEntry("src/util", "util", 1, true),
            ),
            artifactTree(files, closed = setOf("src/util")),
        )
        assertEquals(
            listOf(ArtifactEntry("src", "src", 0, true)),
            artifactTree(files, closed = setOf("src")),
        )
    }
}
