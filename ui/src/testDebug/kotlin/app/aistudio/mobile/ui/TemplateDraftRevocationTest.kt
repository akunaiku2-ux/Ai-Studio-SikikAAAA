package app.aistudio.mobile.ui

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Issue #352: pencabutan draf saat sign-out. Epoch per-akun yang diikat
 * editor lama tidak boleh menulis ulang draf akun yang sudah keluar,
 * termasuk penulisan yang sedang berjalan dan flush dispose sesudahnya.
 * Epoch bersifat proses-global dan hanya naik, jadi tes menangkap epoch
 * terkini alih-alih mengasumsikan nilai awal.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TemplateDraftRevocationTest {
    private val context = RuntimeEnvironment.getApplication()
    private val store = TemplateDraftStore(context)
    private val draft = TemplateDraftData("Judul", "Kat", "Sistem", "isi draf")

    @Before fun clean() {
        File(context.filesDir, "template-drafts").deleteRecursively()
    }

    @Test fun staleEditorEpochIsRevokedButNewEditorEpochCanSaveAfterResignIn() {
        val staleEpoch = store.accountEpoch("acc-a")
        assertEquals(
            DraftWriteResult.SAVED,
            store.save("acc-a", "tpl-1", 7, draft, expectedEpoch = staleEpoch),
        )
        store.deleteAccount("acc-a")
        assertNull(store.load("acc-a", "tpl-1", 7))

        // Editor lama (epoch sebelum sign-out) tidak dapat menghidupkan
        // kembali drafnya, juga lewat instance store lain.
        val otherInstance = TemplateDraftStore(context)
        assertEquals(
            DraftWriteResult.REVOKED,
            otherInstance.save("acc-a", "tpl-1", 7, draft.copy(title = "stale"), expectedEpoch = staleEpoch),
        )
        assertNull(store.load("acc-a", "tpl-1", 7))

        // Sign-in ulang: editor baru memakai epoch terkini dan dapat
        // menyimpan; epoch lama tetap tertolak dan tidak menimpa.
        val freshEpoch = store.accountEpoch("acc-a")
        assertEquals(
            DraftWriteResult.SAVED,
            store.save("acc-a", "tpl-1", 7, draft.copy(title = "fresh"), expectedEpoch = freshEpoch),
        )
        assertEquals(
            DraftWriteResult.REVOKED,
            store.save("acc-a", "tpl-1", 7, draft.copy(title = "stale"), expectedEpoch = staleEpoch),
        )
        assertEquals("fresh", store.load("acc-a", "tpl-1", 7)?.title)
    }

    @Test fun revocationDeletesOnlyRevokedAccountAndKeepsOtherEpochValid() {
        assertEquals(DraftWriteResult.SAVED, store.save("acc-a", "tpl-1", 7, draft))
        assertEquals(DraftWriteResult.SAVED, store.save("acc-b", "tpl-1", 7, draft.copy(title = "milik b")))
        val epochB = store.accountEpoch("acc-b")
        store.deleteAccount("acc-a")
        assertNull(store.load("acc-a", "tpl-1", 7))
        assertEquals("milik b", store.load("acc-b", "tpl-1", 7)?.title)
        assertEquals(
            DraftWriteResult.SAVED,
            store.save("acc-b", "tpl-1", 7, draft.copy(title = "b baru"), expectedEpoch = epochB),
        )
        assertEquals("b baru", store.load("acc-b", "tpl-1", 7)?.title)
    }

    @Test fun revocationWaitsForRunningWriteThenDeletesItsResult() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val revokeDone = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val blocking = TemplateDraftStore(context, writeFile = { file, bytes ->
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            writeDraftAtomically(file, bytes)
        })
        try {
            val epoch = store.accountEpoch("acc-a")
            val write = pool.submit<DraftWriteResult> {
                blocking.save("acc-a", "tpl-1", 7, draft, expectedEpoch = epoch)
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val revoke = pool.submit {
                store.deleteAccount("acc-a")
                revokeDone.countDown()
            }
            // Pencabutan terserialisasi di belakang penulisan yang sedang
            // berjalan: tidak selesai sebelum penulisan melepaskan lock.
            assertFalse(revokeDone.await(200, TimeUnit.MILLISECONDS))
            release.countDown()
            assertEquals(DraftWriteResult.SAVED, write.get(5, TimeUnit.SECONDS))
            revoke.get(5, TimeUnit.SECONDS)
            assertNull(store.load("acc-a", "tpl-1", 7))
            assertEquals(
                DraftWriteResult.REVOKED,
                store.save("acc-a", "tpl-1", 7, draft, expectedEpoch = epoch),
            )
            assertNull(store.load("acc-a", "tpl-1", 7))
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun saveWithoutEpochStillWorksForCurrentEditor() {
        store.deleteAccount("acc-a")
        assertEquals(DraftWriteResult.SAVED, store.save("acc-a", "tpl-1", 7, draft))
        assertEquals(draft, store.load("acc-a", "tpl-1", 7))
    }
}
