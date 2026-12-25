package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.AccountRepository
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
class TemplateDraftSignOutTest {
    private val context = RuntimeEnvironment.getApplication()
    private val draft = TemplateDraftData("private", "", "", "draft")

    @Before fun clear() {
        File(context.filesDir, "template-drafts").deleteRecursively()
    }

    @Test fun signOutBlocksOldEditorAndDeletesOnlyThatAccount() = runBlocking {
        val store = TemplateDraftStore(context)
        val otherInstance = TemplateDraftStore(context)
        val accounts = FakeUiDependencies(CatalogScenario.NORMAL).accounts
        val lease = requireNotNull(store.acquireWriteLease("primary"))
        assertEquals(DraftWriteResult.SAVED, store.save("primary", "x", 1, draft, lease = lease))
        assertEquals(DraftWriteResult.SAVED, store.save("secondary", "x", 1, draft))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val delayed = object : AccountRepository by accounts {
            override suspend fun signOut(accountId: String) {
                entered.complete(Unit)
                release.await()
                accounts.signOut(accountId)
            }
        }
        val job = async { signOutAndCleanTemplateDrafts(delayed, otherInstance, "primary") }
        entered.await()
        assertNull(store.acquireWriteLease("primary"))
        assertEquals(DraftWriteResult.REVOKED, store.save("primary", "x", 1, draft, lease = lease))
        assertNotNull(store.load("secondary", "x", 1))
        release.complete(Unit)
        job.await()
        assertNull(store.load("primary", "x", 1))
        assertNotNull(store.load("secondary", "x", 1))
        // Disposal or debounce from the old editor cannot recreate the file.
        assertEquals(DraftWriteResult.REVOKED, store.save("primary", "x", 1, draft, lease = lease))
        assertNull(store.load("primary", "x", 1))
        // A new generation is available to a new editor after re-sign-in.
        val newLease = requireNotNull(store.acquireWriteLease("primary"))
        assertEquals(DraftWriteResult.SAVED, store.save("primary", "x", 1, draft, lease = newLease))
    }

    @Test fun disposalOfCallerDoesNotSkipConfirmedSignOutCleanup() = runBlocking {
        val store = TemplateDraftStore(context)
        val accounts = FakeUiDependencies(CatalogScenario.NORMAL).accounts
        val lease = requireNotNull(store.acquireWriteLease("primary"))
        store.save("primary", "x", 1, draft, lease = lease)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val delayed = object : AccountRepository by accounts {
            override suspend fun signOut(accountId: String) {
                entered.complete(Unit)
                release.await()
                accounts.signOut(accountId)
            }
        }
        val job = launch { signOutAndCleanTemplateDrafts(delayed, store, "primary") }
        entered.await()
        job.cancel()
        release.complete(Unit)
        job.join()
        assertNull(store.load("primary", "x", 1))
        assertEquals(DraftWriteResult.REVOKED, store.save("primary", "x", 1, draft, lease = lease))
    }

    @Test fun signOutWaitsForInFlightWriteThenRemovesIt() = runBlocking {
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val store = TemplateDraftStore(context, writeFile = { file, bytes ->
            entered.countDown()
            check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
            writeDraftAtomically(file, bytes)
        })
        val cleanupStore = TemplateDraftStore(context)
        val accounts = FakeUiDependencies(CatalogScenario.NORMAL).accounts
        val lease = requireNotNull(store.acquireWriteLease("primary"))
        try {
            val write = async(Dispatchers.IO) { store.save("primary", "x", 1, draft, lease = lease) }
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            val signOut = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                signOutAndCleanTemplateDrafts(accounts, cleanupStore, "primary")
            }
            release.countDown()
            assertEquals(DraftWriteResult.SAVED, write.await())
            signOut.await()
            assertNull(cleanupStore.load("primary", "x", 1))
            assertEquals(DraftWriteResult.REVOKED, store.save("primary", "x", 1, draft, lease = lease))
        } finally {
            release.countDown()
        }
    }

    @Test fun failedSignOutPreservesFilesButInvalidatesOldEditorLease() = runBlocking {
        val store = TemplateDraftStore(context)
        val accounts = FakeUiDependencies(CatalogScenario.NORMAL).accounts
        val lease = requireNotNull(store.acquireWriteLease("primary"))
        store.save("primary", "x", 1, draft, lease = lease)
        val failed = object : AccountRepository by accounts {
            override suspend fun signOut(accountId: String) { throw IllegalStateException("offline") }
        }
        try {
            signOutAndCleanTemplateDrafts(failed, store, "primary")
            throw AssertionError("Expected sign-out failure")
        } catch (_: IllegalStateException) {
            assertEquals(draft, store.load("primary", "x", 1))
            assertEquals(DraftWriteResult.REVOKED, store.save("primary", "x", 1, draft, lease = lease))
            assertNotNull(store.acquireWriteLease("primary"))
        }
    }
    @Test fun failedDraftCleanupReleasesGateAndReportsFailureAfterSignOut() = runBlocking {
        val existing = TemplateDraftStore(context)
        val store = TemplateDraftStore(context, removeAccountDirectory = { false })
        val account = "cleanup-failure"
        val oldLease = requireNotNull(existing.acquireWriteLease(account))
        assertEquals(DraftWriteResult.SAVED, existing.save(account, "x", 1, draft, lease = oldLease))
        var signedOut = false
        val accounts = object : AccountRepository by FakeUiDependencies(CatalogScenario.NORMAL).accounts {
            override suspend fun signOut(accountId: String) { signedOut = true }
        }
        var notices = 0
        val failure = runCatching { signOutAndCleanTemplateDrafts(accounts, store, account) { notices++ } }.exceptionOrNull()
        assertEquals(1, notices)
        assertTrue(signedOut)
        assertTrue(failure is IllegalStateException)
        assertEquals(draft, existing.load(account, "x", 1))
        assertEquals(DraftWriteResult.REVOKED, existing.save(account, "x", 1, draft, lease = oldLease))
        assertNull(existing.refreshWriteLease(account, oldLease))
        assertNotNull(existing.acquireWriteLease(account))
    }

    @Test fun cleanupFailureIsReportedEvenAfterCallerCancellation() = runBlocking {
        kotlinx.coroutines.supervisorScope {
            val existing = TemplateDraftStore(context)
            val store = TemplateDraftStore(context, removeAccountDirectory = { false })
            val account = "cancelled-cleanup-failure"
            assertEquals(DraftWriteResult.SAVED, existing.save(account, "x", 1, draft))
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val reported = CompletableDeferred<Unit>()
            val accounts = object : AccountRepository by FakeUiDependencies(CatalogScenario.NORMAL).accounts {
                override suspend fun signOut(accountId: String) { entered.complete(Unit); release.await() }
            }
            val job = async { signOutAndCleanTemplateDrafts(accounts, store, account) { reported.complete(Unit) } }
            entered.await()
            job.cancel()
            release.complete(Unit)
            job.join()
            assertTrue(reported.isCompleted)
            assertEquals(draft, existing.load(account, "x", 1))
        }
    }

    @Test fun throwingDraftCleanupStillReleasesGateAndInvalidatesOldLease() = runBlocking {
        val existing = TemplateDraftStore(context)
        val store = TemplateDraftStore(context, removeAccountDirectory = { throw java.io.IOException("injected") })
        val account = "cleanup-exception"
        val oldLease = requireNotNull(existing.acquireWriteLease(account))
        assertEquals(DraftWriteResult.SAVED, existing.save(account, "x", 1, draft, lease = oldLease))
        val accounts = object : AccountRepository by FakeUiDependencies(CatalogScenario.NORMAL).accounts {
            override suspend fun signOut(accountId: String) = Unit
        }
        var notices = 0
        val failure = runCatching { signOutAndCleanTemplateDrafts(accounts, store, account) { notices++ } }.exceptionOrNull()
        assertEquals(1, notices)
        assertTrue(failure is java.io.IOException)
        assertEquals(draft, existing.load(account, "x", 1))
        assertEquals(DraftWriteResult.REVOKED, existing.save(account, "x", 1, draft, lease = oldLease))
        assertNull(existing.refreshWriteLease(account, oldLease))
        assertNotNull(existing.acquireWriteLease(account))
    }

    @Test fun finishSignOutWithoutBeginFailsClosedAndLeavesGateUsable() {
        val store = TemplateDraftStore(context)
        val account = "finish-without-begin"
        val failure = runCatching { store.finishSignOut(account, signedOut = true) }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        val lease = requireNotNull(store.acquireWriteLease(account))
        assertEquals(DraftWriteResult.SAVED, store.save(account, "x", 1, draft, lease = lease))
        assertEquals(draft, store.load(account, "x", 1))
    }

    @Test fun overlappingSignOutsKeepGateClosedUntilSecondFinish() {
        val store = TemplateDraftStore(context)
        val account = "overlapping-sign-outs"
        val oldLease = requireNotNull(store.acquireWriteLease(account))
        assertEquals(DraftWriteResult.SAVED, store.save(account, "x", 1, draft, lease = oldLease))
        store.beginSignOut(account)
        store.beginSignOut(account)
        assertTrue(store.finishSignOut(account, signedOut = true))
        assertNull(store.load(account, "x", 1))
        assertEquals(DraftWriteResult.REVOKED, store.save(account, "x", 1, draft, lease = oldLease))
        assertNull(store.acquireWriteLease(account))
        assertTrue(store.finishSignOut(account, signedOut = false))
        val newLease = requireNotNull(store.acquireWriteLease(account))
        assertEquals(DraftWriteResult.SAVED, store.save(account, "x", 1, draft, lease = newLease))
    }

    @Test fun refreshRejectsOldSessionButAllowsFailedSignOutAndNewSession() {
        val store = TemplateDraftStore(context)
        val account = "refresh-boundary"
        val original = requireNotNull(store.acquireWriteLease(account))
        store.beginSignOut(account)
        assertNull(store.refreshWriteLease(account, original))
        assertTrue(store.finishSignOut(account, signedOut = false))
        val afterFailure = requireNotNull(store.refreshWriteLease(account, original))
        store.beginSignOut(account)
        assertTrue(store.finishSignOut(account, signedOut = true))
        assertNull(store.refreshWriteLease(account, original))
        assertNull(store.refreshWriteLease(account, afterFailure))
        assertNull(store.refreshWriteLease(account, null))
        val newSession = requireNotNull(store.acquireWriteLease(account))
        store.beginSignOut(account)
        assertTrue(store.finishSignOut(account, signedOut = false))
        assertNotNull(store.refreshWriteLease(account, newSession))
    }

    @Test fun acquiringLeaseDoesNotWaitForBlockedDiskWrite() {
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        val blocking = TemplateDraftStore(context, writeFile = { file, bytes ->
            entered.countDown()
            check(release.await(10, java.util.concurrent.TimeUnit.SECONDS))
            writeDraftAtomically(file, bytes)
        })
        try {
            val write = pool.submit<DraftWriteResult> { blocking.save("lease-io", "x", 1, draft) }
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            val lease = pool.submit<Long?> { blocking.acquireWriteLease("lease-io") }
            assertNotNull(lease.get(2, java.util.concurrent.TimeUnit.SECONDS))
            val stamp = pool.submit<Long> { blocking.newWriteStamp() }
            assertTrue(stamp.get(2, java.util.concurrent.TimeUnit.SECONDS) != Long.MIN_VALUE)
            release.countDown()
            assertEquals(DraftWriteResult.SAVED, write.get(5, java.util.concurrent.TimeUnit.SECONDS))
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

}
