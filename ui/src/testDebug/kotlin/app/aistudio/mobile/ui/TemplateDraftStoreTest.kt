package app.aistudio.mobile.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TemplateDraftStoreTest {
    private val context = RuntimeEnvironment.getApplication()
    private val store = TemplateDraftStore(context)
    private val draft = TemplateDraftData(
        title = "Judul",
        category = "Kat",
        system = "Sistem",
        prompt = "p".repeat(200_000),
    )

    @Before fun clean() {
        File(context.filesDir, "template-drafts").deleteRecursively()
    }

    @Test fun savedEditorRevokesOnlyItsOwnWritesAndPreservesAnotherEditor() {
        val first = TemplateDraftWriter()
        val second = TemplateDraftWriter()
        val otherStore = TemplateDraftStore(context)
        val newer = draft.copy(title = "other editor")
        assertEquals(DraftWriteResult.SAVED, store.save("race", "tpl", 7, draft, writer = first))
        assertEquals(DraftWriteResult.SAVED, otherStore.save("race", "tpl", 7, newer, writer = second))
        store.finishSavedEditor("race", "tpl", 7, first)
        assertEquals(newer, store.load("race", "tpl", 7))
        assertEquals(DraftWriteResult.REVOKED, otherStore.save("race", "tpl", 7, draft, writer = first))
        assertEquals(newer, store.load("race", "tpl", 7))
    }

    @Test fun savedEditorRemovesItsOwnSnapshotWithoutBlockingOtherPendingWriter() {
        val first = TemplateDraftWriter()
        val second = TemplateDraftWriter()
        assertEquals(DraftWriteResult.SAVED, store.save("race2", "tpl", 7, draft, writer = first))
        val stamp = store.newWriteStamp()
        store.finishSavedEditor("race2", "tpl", 7, first)
        assertNull(store.load("race2", "tpl", 7))
        val pending = draft.copy(title = "other")
        assertEquals(DraftWriteResult.SAVED, store.save("race2", "tpl", 7, pending, writeStamp = stamp, writer = second))
        assertEquals(pending, store.load("race2", "tpl", 7))
        assertEquals(DraftWriteResult.REVOKED, store.save("race2", "tpl", 7, draft, writer = first))
    }

    @Test fun savedEditorRetainsUnownedLegacySnapshot() {
        assertEquals(DraftWriteResult.SAVED, store.save("legacy-save", "tpl", 7, draft))
        store.finishSavedEditor("legacy-save", "tpl", 7, TemplateDraftWriter())
        assertEquals(draft, store.load("legacy-save", "tpl", 7))
    }

    @Test fun largeDraftRoundTripsOnlyForOwningAccountAndRevision() {
        store.save("acc-a", "tpl-1", 7, draft)
        assertEquals(draft, store.load("acc-a", "tpl-1", 7))
        assertNull(store.load("acc-b", "tpl-1", 7))
        assertNull(store.load("acc-a", "tpl-2", 7))
    }

    @Test fun revisionMismatchDoesNotShowOrDeleteDraft() {
        store.save("acc-a", "tpl-1", 7, draft)
        assertNull(store.load("acc-a", "tpl-1", 8))
        // Preserve unsaved content rather than silently deleting it.
        assertEquals(draft, store.load("acc-a", "tpl-1", 7))
    }

    @Test fun newRevisionCannotOverwriteOrDeleteOlderDraft() {
        assertEquals(DraftWriteResult.SAVED, store.save("acc-a", "tpl-1", 7, draft))
        assertEquals(DraftWriteResult.CONFLICT, store.save("acc-a", "tpl-1", 8, draft.copy(title = "new version")))
        store.delete("acc-a", "tpl-1", baselineRevision = 8)
        assertEquals(draft, store.load("acc-a", "tpl-1", 7))
        store.delete("acc-a", "tpl-1", baselineRevision = 7)
        assertNull(store.load("acc-a", "tpl-1", 7))
    }

    @Test(expected = kotlinx.coroutines.CancellationException::class)
    fun cancelledReadIsNotReportedAsStorageFailure() {
        val cancelling = TemplateDraftStore(context, beforeLoad = { throw kotlinx.coroutines.CancellationException("cancel") })
        cancelling.loadForEditor("acc-a", "x", 7)
    }

    @Test fun malformedExistingDraftReportsReadFailureAndPreservesBytes() {
        store.save("acc-a", "bad-read", 7, draft)
        val file = File(context.filesDir, "template-drafts").walkTopDown()
            .first { it.isFile && it.name.endsWith(".draft") }
        file.writeText("broken but retained")
        assertTrue(store.loadForEditor("acc-a", "bad-read", 7).isFailure)
        assertEquals("broken but retained", file.readText())
    }

    @Test fun corruptExistingDraftIsNotOverwritten() {
        store.save("acc-a", "tpl-1", 7, draft)
        val file = File(context.filesDir, "template-drafts").walkTopDown()
            .first { it.isFile && it.name.endsWith(".draft") }
        file.writeText("broken but retained")
        assertEquals(DraftWriteResult.FAILED, store.save("acc-a", "tpl-1", 7, draft.copy(title = "new")))
        assertEquals("broken but retained", file.readText())
    }

    @Test fun staleStampedWriteDoesNotOverwriteNewerWrite() {
        val stamp = System.nanoTime()
        store.save("acc-a", "tpl-1", 7, draft.copy(title = "new"), writeStamp = stamp)
        store.save("acc-a", "tpl-1", 7, draft.copy(title = "stale"), writeStamp = stamp - 1)
        assertEquals("new", store.load("acc-a", "tpl-1", 7)?.title)
    }

    @Test fun distinctStoreInstancesShareWriteOrderingAndDeleteTombstones() {
        val second = TemplateDraftStore(context)
        val oldStamp = System.nanoTime()
        assertEquals(DraftWriteResult.SAVED, second.save("acc-a", "tpl-1", 7, draft.copy(title = "new")))
        assertEquals(DraftWriteResult.SUPERSEDED, store.save("acc-a", "tpl-1", 7, draft, writeStamp = oldStamp))
        assertEquals("new", store.load("acc-a", "tpl-1", 7)?.title)
        val beforeDelete = System.nanoTime()
        second.delete("acc-a", "tpl-1", 7)
        assertEquals(DraftWriteResult.SUPERSEDED, store.save("acc-a", "tpl-1", 7, draft, writeStamp = beforeDelete))
        assertNull(store.load("acc-a", "tpl-1", 7))
    }

    @Test fun instancesSerializeOverlappingWrites() {
        val firstEntered = java.util.concurrent.CountDownLatch(1)
        val releaseFirst = java.util.concurrent.CountDownLatch(1)
        val secondStarted = java.util.concurrent.CountDownLatch(1)
        val secondDone = java.util.concurrent.CountDownLatch(1)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        val blocking = TemplateDraftStore(context, writeFile = { file, bytes ->
            firstEntered.countDown()
            check(releaseFirst.await(5, java.util.concurrent.TimeUnit.SECONDS))
            writeDraftAtomically(file, bytes)
        })
        try {
            val first = pool.submit<DraftWriteResult> { blocking.save("acc-a", "overlap", 7, draft.copy(title = "first")) }
            assertTrue(firstEntered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            val second = pool.submit<DraftWriteResult> {
                secondStarted.countDown()
                try { store.save("acc-a", "overlap", 7, draft.copy(title = "second")) }
                finally { secondDone.countDown() }
            }
            assertTrue(secondStarted.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertFalse(secondDone.await(200, java.util.concurrent.TimeUnit.MILLISECONDS))
            releaseFirst.countDown()
            assertEquals(DraftWriteResult.SAVED, first.get(5, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(DraftWriteResult.SAVED, second.get(5, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals("second", store.load("acc-a", "overlap", 7)?.title)
        } finally {
            releaseFirst.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun distinctIdsWithSameLegacySafeNameRemainIsolated() {
        val first = draft.copy(title = "slash")
        val second = draft.copy(title = "underscore")
        store.save("acc-a", "a/b", 7, first)
        store.save("acc-a", "a_b", 7, second)
        store.save("acc-a", "new", 0, draft.copy(title = "existing new"))
        store.save("acc-a", "", 0, draft.copy(title = "new editor"))
        assertEquals(first, store.load("acc-a", "a/b", 7))
        assertEquals(second, store.load("acc-a", "a_b", 7))
        assertEquals("existing new", store.load("acc-a", "new", 0)?.title)
        assertEquals("new editor", store.load("acc-a", "", 0)?.title)
        store.delete("acc-a", "a/b")
        assertEquals(second, store.load("acc-a", "a_b", 7))
    }

    @Test fun matchingLegacyDraftMigratesButCollisionDoesNotDeleteIt() {
        store.save("acc-a", "a/b", 7, draft)
        val v2 = File(context.filesDir, "template-drafts").walkTopDown()
            .first { it.isFile && it.name.endsWith(".draft") }
        val legacy = File(v2.parentFile, "a_b.draft")
        check(v2.renameTo(legacy))
        assertNull(store.load("acc-a", "a_b", 7))
        assertEquals(draft, store.load("acc-a", "a/b", 7))
        assertEquals(draft, store.load("acc-a", "a/b", 7))
    }

    @Test fun oversizedDraftIsRejectedWithoutDestroyingLastGoodCopy() {
        assertEquals(DraftWriteResult.SAVED, store.save("acc-a", "tpl-1", 7, draft))
        val oversized = draft.copy(prompt = "x".repeat(16 * 1024 * 1024))
        assertEquals(DraftWriteResult.TOO_LARGE, store.save("acc-a", "tpl-1", 7, oversized))
        assertEquals(draft, store.load("acc-a", "tpl-1", 7))
        assertEquals(DraftWriteResult.SAVED, store.save("acc-a", "tpl-1", 7, draft.copy(title = "retry")))
        assertEquals("retry", store.load("acc-a", "tpl-1", 7)?.title)
    }

    @Test fun writeFailureIsReportedAndPreviousCopyRemainsReadable() {
        assertEquals(DraftWriteResult.SAVED, store.save("acc-a", "tpl-1", 7, draft))
        val failing = TemplateDraftStore(context, writeFile = { _, _ -> throw java.io.IOException("disk") })
        assertEquals(DraftWriteResult.FAILED, failing.save("acc-a", "tpl-1", 7, draft.copy(title = "not saved")))
        assertEquals(draft, store.load("acc-a", "tpl-1", 7))
    }

    @Test fun backupOnlyDraftRestoresAndProtectsItsRevision() {
        assertEquals(DraftWriteResult.SAVED, store.save("backup-account", "x", 7, draft))
        val file = File(context.filesDir, "template-drafts").walkTopDown()
            .first { it.isFile && it.name.endsWith(".draft") }
        val backup = File(file.path + ".bak")
        check(file.renameTo(backup))
        assertEquals(DraftWriteResult.CONFLICT, store.save("backup-account", "x", 8, draft.copy(title = "new")))
        assertEquals(draft, store.load("backup-account", "x", 7))
        check(file.renameTo(backup))
        store.delete("backup-account", "x", baselineRevision = 8)
        assertEquals(draft, store.load("backup-account", "x", 7))
        check(file.renameTo(backup))
        assertEquals(draft, store.load("backup-account", "x", 7))
        check(file.renameTo(backup))
        store.delete("backup-account", "x", baselineRevision = 7)
        assertNull(store.load("backup-account", "x", 7))
        assertFalse(backup.exists())
    }

    @Test fun legacyBackupTakesPrecedenceOverBaseBeforeRevisionCheck() {
        assertEquals(DraftWriteResult.SAVED, store.save("backup-account", "x", 7, draft))
        val file = File(context.filesDir, "template-drafts").walkTopDown()
            .first { it.isFile && it.name.endsWith(".draft") }
        val backup = File(file.path + ".bak")
        backup.writeText(file.readText())
        file.writeText("incomplete replacement")
        assertEquals(DraftWriteResult.CONFLICT, store.save("backup-account", "x", 8, draft))
        assertEquals(draft, store.load("backup-account", "x", 7))
    }

    @Test fun invalidBackupEntryDoesNotDestroyBaseDraft() {
        assertEquals(DraftWriteResult.SAVED, store.save("backup-account", "x", 7, draft))
        val file = File(context.filesDir, "template-drafts").walkTopDown()
            .first { it.isFile && it.name.endsWith(".draft") }
        val original = file.readText()
        val invalidBackup = File(file.path + ".bak")
        check(invalidBackup.mkdir())
        assertTrue(store.loadForEditor("backup-account", "x", 7).isFailure)
        assertEquals(DraftWriteResult.FAILED, store.save("backup-account", "x", 7, draft))
        store.delete("backup-account", "x", baselineRevision = 7)
        assertEquals(original, file.readText())
        assertTrue(invalidBackup.isDirectory)
    }

    @Test fun orphanAtomicWriteIsPreservedAndNeverTreatedAsAnEmptyDraft() {
        assertEquals(DraftWriteResult.SAVED, store.save("orphan-account", "x", 7, draft))
        val file = File(context.filesDir, "template-drafts").walkTopDown()
            .first { it.isFile && it.name.endsWith(".draft") }
        check(file.delete())
        val pending = File(file.path + ".new")
        pending.writeText("possibly incomplete original bytes")

        assertTrue(store.loadForEditor("orphan-account", "x", 7).isFailure)
        assertEquals(DraftWriteResult.FAILED, store.save("orphan-account", "x", 7, draft.copy(title = "new")))
        store.delete("orphan-account", "x", baselineRevision = 7)
        assertEquals("possibly incomplete original bytes", pending.readText())
        assertFalse(file.exists())

        // Unconditional deletion is the existing explicit delete-account/template operation.
        store.delete("orphan-account", "x")
        assertFalse(pending.exists())
        assertNull(store.load("orphan-account", "x", 7))
    }

    @Test fun interruptedReplacementKeepsCommittedBaseReadable() {
        assertEquals(DraftWriteResult.SAVED, store.save("orphan-account", "x", 7, draft))
        val file = File(context.filesDir, "template-drafts").walkTopDown()
            .first { it.isFile && it.name.endsWith(".draft") }
        val pending = File(file.path + ".new")
        pending.writeText("partial replacement")
        assertEquals(draft, store.load("orphan-account", "x", 7))
        assertEquals("partial replacement", pending.readText())
    }

    @Test fun deletingDraftAlsoRemovesAtomicSidecars() {
        assertEquals(DraftWriteResult.SAVED, store.save("backup-account", "x", 7, draft))
        val file = File(context.filesDir, "template-drafts").walkTopDown()
            .first { it.isFile && it.name.endsWith(".draft") }
        val backup = File(file.path + ".bak")
        val pending = File(file.path + ".new")
        backup.writeText(file.readText())
        pending.writeText("partial")
        store.delete("backup-account", "x")
        assertFalse(file.exists())
        assertFalse(backup.exists())
        assertFalse(pending.exists())
        assertNull(store.load("backup-account", "x", 7))
    }

    @Test fun atomicWriteFailureDuringReplacementKeepsPreviousBytes() {
        val file = File(context.filesDir, "atomic-draft-test")
        file.writeText("original")
        try {
            writeDraftAtomically(file, "replacement".toByteArray()) { stream, bytes ->
                stream.write(bytes, 0, 3)
                throw java.io.IOException("simulated partial write")
            }
            throw AssertionError("expected write failure")
        } catch (_: java.io.IOException) {
            assertEquals("original", file.readText())
        } finally {
            file.delete()
        }
    }

    @Test fun delayedWriteCannotResurrectDeletedDraftButNewWriteCanProceed() {
        val beforeDelete = System.nanoTime()
        store.save("acc-a", "tpl-1", 7, draft, writeStamp = beforeDelete)
        store.delete("acc-a", "tpl-1")
        store.save("acc-a", "tpl-1", 7, draft.copy(title = "stale"), writeStamp = beforeDelete)
        assertNull(store.load("acc-a", "tpl-1", 7))
        store.save("acc-a", "tpl-1", 7, draft.copy(title = "fresh"))
        assertEquals("fresh", store.load("acc-a", "tpl-1", 7)?.title)
    }

    @Test fun confirmedSignOutCleansOnlyItsFilesAndRevokesPriorLease() {
        val lease = requireNotNull(store.acquireWriteLease("acc-b"))
        store.save("acc-a", "tpl-1", 7, draft)
        store.save("acc-b", "tpl-1", 7, draft, lease = lease)
        store.beginSignOut("acc-b")
        assertTrue(store.finishSignOut("acc-b", signedOut = true))
        assertNull(store.load("acc-b", "tpl-1", 7))
        assertEquals(DraftWriteResult.REVOKED, store.save("acc-b", "tpl-1", 7, draft, lease = lease))
        assertEquals(draft, store.load("acc-a", "tpl-1", 7))
    }

    @Test fun corruptedFileFailsClosed() {
        store.save("acc-a", "tpl-1", 7, draft)
        val file = File(context.filesDir, "template-drafts").walkTopDown()
            .first { it.isFile && it.name.endsWith(".draft") }
        file.writeText("bukan json")
        assertNull(store.load("acc-a", "tpl-1", 7))
    }

    @Test fun missingDraftLoadsNullAndDeleteIsIdempotent() {
        assertNull(store.load("acc-a", "tpl-1", 0))
        store.delete("acc-a", "tpl-1")
        assertNull(store.load("acc-a", "tpl-1", 0))
    }
}
