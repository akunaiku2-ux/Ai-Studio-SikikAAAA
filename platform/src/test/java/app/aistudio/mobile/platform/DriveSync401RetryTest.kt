package app.aistudio.mobile.platform

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.aistudio.mobile.platform.data.AuthProvider
import app.aistudio.mobile.platform.data.db.AccountEntity
import app.aistudio.mobile.platform.data.db.AiStudioDatabase
import app.aistudio.mobile.platform.fake.FakeCoreGateway
import app.aistudio.mobile.platform.library.LibraryRepositoryImpl
import app.aistudio.mobile.platform.secure.SecureStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/**
 * C.7 — alur 401 sinkron Drive: token disegarkan SEKALI lewat refresher lalu
 * seluruh sinkron diulang satu kali (C.5.4); kegagalan kedua berhenti dengan
 * state error berbahasa Indonesia, bukan loop.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34]) // selaras dengan tes Robolectric :platform lain; runtime dipin offline via Gradle (Issue #47)
class DriveSync401RetryTest {

    private lateinit var context: Context
    private lateinit var db: AiStudioDatabase
    private lateinit var secure: SecureStore
    private lateinit var fake: FakeCoreGateway

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AiStudioDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val key = SecureStore.aesKeySpec(ByteArray(32) { i -> (i + 7).toByte() })
        secure = SecureStore(context) { key }
        fake = FakeCoreGateway()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun seedActiveAccount(driveToken: String?) {
        db.accountDao().upsert(
            AccountEntity(
                id = "acc-401",
                displayName = "akun401",
                email = "akun401@contoh.id",
                avatarUrl = null,
                driveLinked = true,
                driveScopeMode = "FULL_DRIVE",
                isActive = true,
                createdAtMillis = System.currentTimeMillis(),
            ),
        )
        secure.put("acc-401", SecureStore.FIELD_API_KEY, "fake-key")
        if (driveToken != null) {
            secure.put("acc-401", SecureStore.FIELD_DRIVE_TOKEN, driveToken)
        }
    }

    private fun library(refresher: suspend (String) -> String?): LibraryRepositoryImpl =
        LibraryRepositoryImpl(
            db = db,
            core = fake,
            authProvider = AuthProvider(db, secure),
            driveTokenRefresher = refresher,
        )

    @Test
    fun unauthorizedOnce_refreshesTokenAndRetriesSyncOnce() = runBlocking {
        // Tanpa token tersimpan doSync langsung Unauthorized; refresher
        // mengisi token segar dan retry harus berhasil.
        seedActiveAccount(driveToken = null)
        val refreshCalls = AtomicInteger(0)
        val repo = library { accountId ->
            refreshCalls.incrementAndGet()
            "token-segar".also { secure.put(accountId, SecureStore.FIELD_DRIVE_TOKEN, it) }
        }

        repo.sync()

        assertEquals(1, refreshCalls.get())
        assertEquals("idle", repo.syncState.first())
    }

    @Test
    fun unauthorizedTwice_stopsAfterSingleRetryWithErrorState() = runBlocking {
        seedActiveAccount(driveToken = null)
        val refreshCalls = AtomicInteger(0)
        val repo = library {
            refreshCalls.incrementAndGet()
            null // penyegaran gagal -> tidak ada retry
        }

        repo.sync()

        assertEquals(1, refreshCalls.get())
        val state = repo.syncState.first()
        assertTrue("state harus error berbahasa Indonesia: $state", state.startsWith("error:"))
    }
}
