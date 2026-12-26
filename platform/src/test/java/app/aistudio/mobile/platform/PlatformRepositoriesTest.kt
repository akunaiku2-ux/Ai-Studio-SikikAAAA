package app.aistudio.mobile.platform

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.aistudio.mobile.contract.AuthContext
import app.aistudio.mobile.contract.ChatUiEvent
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.CoreGateway
import app.aistudio.mobile.contract.LiveChannel
import app.aistudio.mobile.contract.DriveScopeMode
import app.aistudio.mobile.contract.LiveConfig
import app.aistudio.mobile.contract.LiveEvent
import app.aistudio.mobile.contract.MdBlock
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.StudioChunk
import app.aistudio.mobile.contract.StudioPrompt
import app.aistudio.mobile.contract.ThemeMode
import app.aistudio.mobile.contract.TokenCount
import app.aistudio.mobile.contract.UiDependencies
import app.aistudio.mobile.platform.data.db.AccountEntity
import app.aistudio.mobile.platform.data.db.AiStudioDatabase
import app.aistudio.mobile.platform.fake.FakeCoreGateway
import app.aistudio.mobile.platform.fake.FakeLiveChannel
import app.aistudio.mobile.platform.live.LiveRepositoryImpl
import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ProcessLifecycleOwner
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.TemplateDeleteResult
import app.aistudio.mobile.contract.TemplateSaveResult
import app.aistudio.mobile.contract.ToolsConfig
import app.aistudio.mobile.platform.data.AuthProvider
import app.aistudio.mobile.platform.data.db.ChatMessageEntity
import app.aistudio.mobile.platform.data.db.ArtifactEntity
import app.aistudio.mobile.platform.data.db.ChatSessionEntity
import app.aistudio.mobile.platform.diagnostics.DiagnosticsRepositoryImpl
import app.aistudio.mobile.platform.media.normalizeMimeType
import app.aistudio.mobile.platform.media.writeBytesDeletingOnFailure
import app.aistudio.mobile.platform.secure.SecureStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlatformRepositoriesTest {

    private lateinit var context: Context
    private lateinit var db: AiStudioDatabase
    private lateinit var secure: SecureStore
    private lateinit var fake: FakeCoreGateway

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        // Live can start only while the process is foregrounded.
        val registry = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
        registry.currentState = Lifecycle.State.STARTED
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
        clearFileProviderCache()
    }

    /**
     * FileProvider meng-cache PathStrategy secara statis per-authority; di
     * Robolectric cacheDir berbeda per metode tes, jadi strategi dari metode
     * sebelumnya akan menolak berkas metode berikutnya ("Failed to find
     * configured root"). Bersihkan antar-tes (test-only, refleksi).
     */
    private fun clearFileProviderCache() {
        runCatching {
            val field = FileProvider::class.java.getDeclaredField("sCache")
            field.isAccessible = true
            (field.get(null) as MutableMap<*, *>).clear()
        }
    }

    private fun deps(): UiDependencies =
        PlatformFactory.createUiDependencies(context, fake, db, secure)

    private suspend fun insertAccount(id: String, email: String, active: Boolean) {
        db.accountDao().upsert(
            AccountEntity(
                id = id,
                displayName = email.substringBefore("@"),
                email = email,
                avatarUrl = null,
                driveLinked = true,
                driveScopeMode = "FULL_DRIVE",
                isActive = active,
                createdAtMillis = System.currentTimeMillis(),
            ),
        )
    }

    private suspend fun seedActiveAccount(apiKey: String = "fake-key", driveToken: String? = "fake-token") {
        insertAccount("acc-1", "satu@contoh.id", active = true)
        secure.put("acc-1", SecureStore.FIELD_API_KEY, apiKey)
        if (driveToken != null) secure.put("acc-1", SecureStore.FIELD_DRIVE_TOKEN, driveToken)
    }

    @Test
    fun chatSend_persistsStreamingResultDraftAndTokens() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val session = deps.chats.createSession("fake-fast")
        val events = deps.chats.send(session.id, "halo dunia", emptyList()).toList()
        assertEquals(1, events.size)
        val message = (events[0] as ChatUiEvent.Message).message
        assertTrue(message.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }.contains("Balasan fake"))
        assertNotNull(message.usage)

        val stored = deps.chats.messages(session.id).first()
        assertEquals(2, stored.size)
        assertTrue(stored.none { it.isStreaming })

        deps.chats.saveDraft(session.id, "draf yang bertahan")
        assertEquals("draf yang bertahan", deps.chats.loadDraft(session.id))
        assertTrue(deps.chats.countTokens(session.id, "tiga kata").totalTokens > 0)

        // Judul otomatis dari pesan pengguna pertama.
        val sessions = deps.chats.sessions().first()
        assertTrue(sessions.single().title.contains("halo dunia"))
    }

    @Test
    fun chatError429AndCancel_preservePartialText() = runBlocking {
        seedActiveAccount()
        val deps = deps()

        val s429 = deps.chats.createSession("fake-error-429")
        val events429 = deps.chats.send(s429.id, "tolong", emptyList()).toList()
        assertEquals(1, events429.size)
        val failure = events429[0] as ChatUiEvent.Failure
        assertTrue(failure.error is CoreError.RateLimited)
        val partialText = failure.partial?.parts?.filterIsInstance<Part.Text>()?.joinToString("") { it.text } ?: ""
        assertTrue(partialText.contains("sebagian"))
        val stored429 = deps.chats.messages(s429.id).first()
        assertTrue(stored429.none { it.isStreaming })
        assertTrue(stored429.last().parts.filterIsInstance<Part.Text>().joinToString("") { it.text }.contains("sebagian"))

        val sCancel = deps.chats.createSession("fake-cancel")
        val eventsCancel = deps.chats.send(sCancel.id, "tolong", emptyList()).toList()
        val cancelFailure = eventsCancel[0] as ChatUiEvent.Failure
        assertTrue(cancelFailure.error is CoreError.Cancelled)
        val cancelText = cancelFailure.partial?.parts?.filterIsInstance<Part.Text>()?.joinToString("") { it.text } ?: ""
        assertTrue(cancelText.contains("teks parsial"))
    }

    @Test
    fun chatNativeCancellationPersistsOnlyConfirmedPartialSuffix() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val cases = listOf(
            Triple("Halo ", "Halo dunia 🌍", "Halo dunia 🌍"),
            Triple("", "native saja", "native saja"),
            Triple("sudah", "sudah", "sudah"),
            Triple("sudah panjang", "sudah", "sudah panjang"),
            Triple("diterima", "berbeda", "diterima"),
        )
        for ((delta, nativePartial, expected) in cases) {
            fake.cancelledTextDelta = delta
            fake.cancelledPartialText = nativePartial
            val session = deps.chats.createSession("fake-cancel")
            val event = deps.chats.send(session.id, "tolong", emptyList()).toList().single()
                as ChatUiEvent.Failure
            assertTrue(event.error is CoreError.Cancelled)
            val eventText = event.partial?.parts?.filterIsInstance<Part.Text>()
                ?.joinToString("") { it.text }
            assertEquals(expected, eventText)
            val stored = deps.chats.messages(session.id).first().last()
            assertTrue(!stored.isStreaming)
            assertEquals(expected, stored.parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
        }
    }

    // C.5.1: switchTo mereset state akun lama — stream chat aktif dibatalkan
    // (parsial tetap tersimpan di sesi akun lama) dan sesi Live ditutup.
    @Test
    fun accountSwitch_cancelsActiveStreamPreservesPartialAndClosesLive() = runBlocking {
        seedActiveAccount()
        insertAccount("acc-2", "dua@contoh.id", active = false)
        val app = context.applicationContext as Application
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val deps = deps()

        deps.live.start(LiveConfig(model = "fake-smart"))
        assertEquals(false, fake.lastLiveChannel?.closed)

        val session = deps.chats.createSession("fake-slow")
        val sendJob = async { deps.chats.send(session.id, "halo", emptyList()).toList() }
        withTimeout(5_000) {
            while (db.messageDao().listForSession(session.id).none { it.isStreaming }) delay(10)
        }

        deps.accounts.switchTo("acc-2")

        assertTrue(sendJob.isCancelled)
        assertEquals(true, fake.lastLiveChannel?.closed)
        // Parsial tersimpan di sesi acc-1; terbaca lagi setelah kembali ke
        // acc-1 (messages() ter-scope akun aktif sejak D39).
        deps.accounts.switchTo("acc-1")
        val stored = deps.chats.messages(session.id).first()
        assertTrue(stored.none { it.isStreaming })
        assertTrue(
            stored.last().parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
                .contains("stream lambat"),
        )
    }

    // C.5.1: signOut membatalkan stream aktif SEBELUM data dihapus dan
    // menunggu selesai — tidak ada baris akun yang terlahir kembali dari
    // penyimpanan parsial pasca-batal.
    @Test
    fun signOut_cancelsActiveStreamAndLeavesNoResurrectedRows() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val session = deps.chats.createSession("fake-slow")
        val sendJob = async { deps.chats.send(session.id, "halo", emptyList()).toList() }
        withTimeout(5_000) {
            while (db.messageDao().listForSession(session.id).none { it.isStreaming }) delay(10)
        }

        deps.accounts.signOut("acc-1")

        assertTrue(sendJob.isCancelled)
        assertTrue(db.messageDao().listForSession(session.id).isEmpty())
        assertTrue(deps.chats.sessions().first().isEmpty())
    }

    // activateAccount bersama (switchTo/signIn): beralih ke akun yang sudah
    // aktif bukan peralihan — stream berjalan atas nama akun itu utuh.
    @Test
    fun switchToSameAccount_keepsActiveStreamRunning() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val session = deps.chats.createSession("fake-slow")
        val sendJob = async { deps.chats.send(session.id, "halo", emptyList()).toList() }
        withTimeout(5_000) {
            while (db.messageDao().listForSession(session.id).none { it.isStreaming }) delay(10)
        }

        deps.accounts.switchTo("acc-1")

        assertTrue(!sendJob.isCancelled)
        deps.chats.stop(session.id)
        runCatching { withTimeout(5_000) { sendJob.await() } }
        assertTrue(sendJob.isCancelled)
    }

    // C.5.3: hapus templat hanya boleh mengenai milik akun aktif.
    @Test
    fun templateDelete_scopedToActiveAccount() = runBlocking {
        insertAccount("acc-1", "satu@contoh.id", active = true)
        insertAccount("acc-2", "dua@contoh.id", active = false)
        val deps = deps()
        val mine = PromptTemplate("tpl-milik-1", "Milik satu", "Utama", null, "isi satu", RunSettings())
        val other = PromptTemplate("tpl-milik-2", "Milik dua", "Utama", null, "isi dua", RunSettings())
        deps.templates.save(mine)
        deps.accounts.switchTo("acc-2")
        deps.templates.save(other)

        deps.templates.delete(mine.id) // milik acc-1, akun aktif acc-2: tak boleh terhapus
        deps.accounts.switchTo("acc-1")
        assertTrue(deps.templates.templates.first().any { it.id == mine.id })

        deps.templates.delete(mine.id) // pemiliknya: terhapus
        assertTrue(deps.templates.templates.first().none { it.id == mine.id })
    }

    // C.5.3: hapus sesi hanya boleh mengenai milik akun aktif.
    @Test
    fun deleteSession_otherAccountSessionUntouched() = runBlocking {
        seedActiveAccount()
        insertAccount("acc-2", "dua@contoh.id", active = false)
        val deps = deps()
        val session = deps.chats.createSession("fake-fast")

        deps.accounts.switchTo("acc-2")
        deps.chats.deleteSession(session.id)

        deps.accounts.switchTo("acc-1")
        assertEquals(listOf(session.id), deps.chats.sessions().first().map { it.id })

        deps.chats.deleteSession(session.id)
        assertTrue(deps.chats.sessions().first().isEmpty())
    }

    // Berkas DataStore korup tidak boleh menghentikan pengoleksi
    // preferensi: flow jatuh ke default (pola resmi DataStore).
    @Test
    fun preferencesCorruptFile_fallsBackToDefaults() = runBlocking {
        val dir = File(context.filesDir, "datastore").apply { mkdirs() }
        File(dir, "aistudio_ui_prefs.preferences_pb")
            .writeBytes(byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0x0A, 0x7F))
        val deps = deps()

        val prefs = deps.preferences.ui.first()

        assertEquals(ThemeMode.SYSTEM, prefs.themeMode)
        assertEquals("default", prefs.accentId)
        assertTrue(prefs.dynamicColor)
        assertTrue(!prefs.wrapCode)
    }

    @Test
    fun accountIsolation_sessionsKeysAndSearch() = runBlocking {
        insertAccount("acc-1", "satu@contoh.id", active = true)
        insertAccount("acc-2", "dua@contoh.id", active = false)
        secure.put("acc-1", SecureStore.FIELD_API_KEY, "kunci-1")
        secure.put("acc-2", SecureStore.FIELD_API_KEY, "kunci-2")
        val deps = deps()

        val first = deps.chats.createSession("fake-fast")
        deps.chats.updateSession(first.copy(title = "Topik kopi pagi"))
        assertEquals(listOf(first.id), deps.chats.sessions().first().map { it.id })
        assertEquals(listOf(first.id), deps.chats.sessions("kopi").first().map { it.id })
        assertTrue(deps.chats.sessions("tidak-ada").first().isEmpty())

        deps.accounts.switchTo("acc-2")
        assertTrue(deps.chats.sessions().first().isEmpty())
        val second = deps.chats.createSession("fake-fast")
        assertEquals(listOf(second.id), deps.chats.sessions().first().map { it.id })

        assertEquals("kunci-1", secure.get("acc-1", SecureStore.FIELD_API_KEY))
        assertEquals("kunci-2", secure.get("acc-2", SecureStore.FIELD_API_KEY))
    }

    // C.5.1/C.5.6: mode drive.file tidak dapat melihat folder Google AI
    // Studio milik web — sync() harus berhenti tanpa panggilan Drive sama
    // sekali dan mengarahkan pengguna ke impor/ekspor JSON manual.
    @Test
    fun driveFileOnlySync_skipsRemoteAndStatesManualFallback() = runBlocking {
        seedActiveAccount()
        val account = db.accountDao().getById("acc-1")!!
        db.accountDao().upsert(account.copy(driveScopeMode = DriveScopeMode.DRIVE_FILE_ONLY.name))
        val deps = deps()

        deps.library.sync()

        val state = deps.library.syncState.first()
        assertTrue(state.startsWith("error:"))
        assertTrue(state.contains("drive.file"))
        assertTrue(state.contains("JSON manual"))
        assertEquals(0, fake.driveFindFolderCalls)
        assertEquals(0, fake.driveListCalls)
    }

    @Test
    fun drivePaginationRejectsRepeatedTokensWithoutImportingOrPushing() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val local = deps.chats.createSession("fake-fast")
        val prompt = StudioPrompt("Remote", null, RunSettings(), "fake-fast", emptyList(), "{}")
        val remote = fake.seedDriveFile("remote.json", prompt, "2026-01-01T00:00:00Z")
        fake.driveListOverride = { listOf(remote) to "repeated" }

        deps.library.sync()

        assertTrue(deps.library.syncState.first().startsWith("error:"))
        assertEquals(2, fake.driveListCalls)
        assertEquals(listOf(local.id), db.sessionDao().listForAccount("acc-1").map { it.id })
        assertEquals(listOf(remote.id), fake.driveFiles().map { it.id })
    }

    @Test
    fun drivePaginationRejectsAnUnfinishedFiftiethPage() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val local = deps.chats.createSession("fake-fast")
        fake.driveListOverride = { token -> emptyList<app.aistudio.mobile.contract.DriveFileMeta>() to ((token?.toInt() ?: 0) + 1).toString() }

        deps.library.sync()

        assertTrue(deps.library.syncState.first().startsWith("error:"))
        assertEquals(50, fake.driveListCalls)
        assertEquals(listOf(local.id), db.sessionDao().listForAccount("acc-1").map { it.id })
        assertTrue(fake.driveFiles().isEmpty())
    }

    @Test
    fun drivePaginationAcceptsCompleteFiftiethPage() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        fake.driveListOverride = { token ->
            val page = (token?.toInt() ?: 0) + 1
            emptyList<app.aistudio.mobile.contract.DriveFileMeta>() to if (page == 50) null else page.toString()
        }

        deps.library.sync()

        assertEquals("idle", deps.library.syncState.first())
        assertEquals(50, fake.driveListCalls)
    }

    @Test
    fun librarySync_importPushConflictAndExtraJson() = runBlocking {
        seedActiveAccount()
        val remotePrompt = StudioPrompt(
            title = "Halo Drive",
            systemInstruction = "sistem uji",
            settings = RunSettings(),
            model = "fake-fast",
            chunks = listOf(StudioChunk("user", "Halo dari Drive", false, listOf(Part.Text("Halo dari Drive")))),
            extraJson = """{"custom":1}""",
        )
        fake.seedDriveFile("Halo.json", remotePrompt, "2026-01-01T00:00:00Z")
        val deps = deps()

        deps.library.sync()
        assertEquals("idle", deps.library.syncState.first())
        val halo = db.sessionDao().listForAccount("acc-1").single { it.title == "Halo Drive" }
        assertTrue(halo.extraJson.contains("custom"))
        val exported = deps.library.exportJson(halo.id)
        assertTrue(exported.contains("Halo Drive"))
        assertTrue(exported.contains("custom"))
        val importedMessages = db.messageDao().listForSession(halo.id)
        assertTrue(importedMessages.any { m -> m.parts.filterIsInstance<Part.Text>().any { it.text.contains("Halo dari Drive") } })

        // Sesi lokal baru terdorong sebagai berkas Drive baru.
        deps.chats.createSession("fake-fast")
        deps.library.sync()
        assertTrue(fake.driveFiles().size >= 2)

        // Konflik: lokal berubah (syncPending) dan remote berubah lebih baru.
        val haloNow = db.sessionDao().getById(halo.id)!!
        deps.chats.updateSession(haloNow.toDomain().copy(title = "Versi lokal"))
        val remoteNewer = remotePrompt.copy(title = "Versi remote")
        fake.driveWritePrompt(
            AuthContext(driveAccessToken = "fake-token"),
            haloNow.driveFileId!!,
            "fake-folder-id",
            "Halo.json",
            remoteNewer,
        )
        deps.library.sync()
        val titles = db.sessionDao().listForAccount("acc-1").map { it.title }
        assertTrue("judul sesi: $titles", titles.any { it.contains("salinan konflik") })
        assertTrue(titles.contains("Versi remote"))
        assertEquals("idle", deps.library.syncState.first())
    }

    @Test
    fun libraryImportReconstructsTextOnlyChunksAndKeepsExtraJson() = runBlocking {
        seedActiveAccount()
        val prompt = StudioPrompt(
            title = "Bentuk chunk",
            systemInstruction = null,
            settings = RunSettings(),
            model = "fake-fast",
            chunks = listOf(
                StudioChunk("user", "hello", false, emptyList()),
                StudioChunk("model", "thinking", true, emptyList()),
                StudioChunk("user", "", false, emptyList()),
            ),
            extraJson = """{"_chunks":[{"future":true}]}""",
        )
        fake.seedDriveFile("Bentuk.json", prompt, "2026-01-01T00:00:00Z")
        val deps = deps()
        deps.library.sync()
        assertEquals("idle", deps.library.syncState.first())
        val session = db.sessionDao().listForAccount("acc-1").single { it.title == prompt.title }
        deps.library.exportJson(session.id)
        val exported = requireNotNull(fake.lastSerializedPrompt)
        assertEquals(prompt.extraJson, exported.extraJson)
        assertEquals(
            listOf(
                StudioChunk("user", "hello", false, listOf(Part.Text("hello"))),
                StudioChunk("model", null, true, listOf(Part.Text("thinking", isThought = true))),
                StudioChunk("user", null, false, listOf(Part.Text(""))),
            ),
            exported.chunks,
        )
    }

    // Issue #97: exportJson terisolasi per akun aktif — sesi akun lain (atau
    // tanpa akun aktif) tidak boleh tereksport walau ID-nya diketahui.
    @Test
    fun exportJson_scopedToActiveAccount() = runBlocking {
        seedActiveAccount()
        insertAccount("acc-2", "dua@contoh.id", active = false)
        db.sessionDao().upsert(
            ChatSessionEntity(
                id = "sesi-acc2", accountId = "acc-2", title = "Sesi Dua",
                model = "fake-fast", systemInstruction = null,
                settings = RunSettings(), tools = ToolsConfig(),
                updatedAtMillis = 1L,
            ),
        )
        val deps = deps()

        // Sesi sendiri tetap tereksport.
        val own = deps.chats.createSession("fake-fast")
        assertTrue(deps.library.exportJson(own.id).isNotBlank())

        // Sesi akun lain: pesan identik dengan tidak ditemukan (tanpa oracle).
        try {
            deps.library.exportJson("sesi-acc2")
            fail("ekspor sesi akun lain harus ditolak")
        } catch (e: IllegalStateException) {
            assertEquals("Sesi tidak ditemukan.", e.message)
        }

        // Ganti akun aktif: kini sesi acc-1 yang tertolak dan sesi acc-2 lolos.
        deps.accounts.switchTo("acc-2")
        try {
            deps.library.exportJson(own.id)
            fail("ekspor sesi akun sebelumnya harus ditolak setelah ganti akun")
        } catch (e: IllegalStateException) {
            assertEquals("Sesi tidak ditemukan.", e.message)
        }
        assertTrue(deps.library.exportJson("sesi-acc2").isNotBlank())
    }

    @Test
    fun exportJson_withoutActiveAccount_throws() = runBlocking {
        val deps = deps()
        try {
            deps.library.exportJson("sesi-apa-pun")
            fail("ekspor tanpa akun aktif harus ditolak")
        } catch (e: IllegalStateException) {
            assertEquals("Belum ada akun aktif.", e.message)
        }
    }

    @Test
    fun factoryAssembly_allDependenciesWorkTogether() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        assertNotNull(deps.accounts)
        assertNotNull(deps.preferences)
        assertNotNull(deps.chats)
        assertNotNull(deps.models)
        assertNotNull(deps.library)
        assertNotNull(deps.templates)
        assertNotNull(deps.live)
        assertNotNull(deps.media)
        assertNotNull(deps.artifacts)
        assertNotNull(deps.diagnostics)
        assertNotNull(deps.markdown)

        deps.preferences.update { it.copy(themeMode = ThemeMode.PURE_OLED, wrapCode = true) }
        val prefs = deps.preferences.ui.first()
        assertEquals(ThemeMode.PURE_OLED, prefs.themeMode)
        assertTrue(prefs.wrapCode)

        val templates = deps.templates.templates.first()
        assertTrue(templates.any { it.id == "builtin-ringkas" })

        val blocks = deps.markdown.newStream().append("# Judul Uji\n\nsebuah paragraf")
        assertTrue(blocks.first() is MdBlock.Heading)
        assertEquals("Judul Uji", ((blocks.first() as MdBlock.Heading).inlines.first() as app.aistudio.mobile.contract.MdInline.Text).text)

        val diagnostics = deps.diagnostics.runDiagnostics()
        assertTrue(diagnostics.any { it.first == "Library native Rust" })
        assertTrue(diagnostics.none { it.second.contains("fake-key") })

        // Artefak diekstrak dari blok berpagar pada riwayat sesi.
        val session = deps.chats.createSession("fake-fast")
        deps.chats.send(session.id, "buatkan kode:\n```kotlin\n// file: Contoh.kt\nval x = 1\n```", emptyList()).toList()
        val artifacts = deps.artifacts.artifactsOf(session.id).first()
        assertEquals(1, artifacts.size)
        assertEquals("Contoh.kt", artifacts[0].path)
        val zipUri = deps.artifacts.export(session.id)
        assertTrue(zipUri.startsWith("content://"))
        // Daftarkan penangan VIEW tiruan agar resolusi intent berhasil
        // (perilaku pemeriksaan platform untuk Issue #93 deterministik).
        // Intent pendaftar dibangun sama persis dengan intent platform
        // (action+data+type) karena pencocokan Robolectric membutuhkannya.
        val resolveInfo = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = context.packageName
                name = "BrowserStubActivity"
            }
        }
        val previewDir = File(context.cacheDir, "web").apply { mkdirs() }
        val previewUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            File(previewDir, "pratinjau.html"),
        )
        val viewIntent = Intent(Intent.ACTION_VIEW).apply { setDataAndType(previewUri, "text/html") }
        shadowOf(context.packageManager).addResolveInfoForIntent(viewIntent, resolveInfo)
        deps.artifacts.openInExternalBrowser("<html><body>halo</body></html>")
    }

    // Issue #93: tanpa aplikasi penangan, kegagalan dibuka ke UI sebagai
    // CoreError aman — pesan generik tanpa konten HTML/path berkas.
    @Test
    fun openInExternalBrowser_withoutHandler_throwsSafeError() {
        val deps = deps()
        try {
            deps.artifacts.openInExternalBrowser("<html>rahasia-lokal</html>")
            fail("membuka pranala tanpa penangan harus melempar CoreError")
        } catch (e: CoreError.Internal) {
            assertTrue(e.detail.isNotBlank())
            assertEquals(false, e.detail.contains("rahasia-lokal"))
            assertEquals(false, e.detail.contains("pratinjau"))
        }
    }

    @Test
    fun liveWithoutMicPermission_returnsFailedChannel() = runBlocking {
        seedActiveAccount()
        val app = context.applicationContext as Application
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val deps = deps()
        val channel = deps.live.start(LiveConfig(model = "fake-smart"))
        val first = channel.events.first()
        assertTrue(first is LiveEvent.Failed)
        assertTrue(((first as LiveEvent.Failed).error as CoreError.Internal).detail.contains("mikrofon", ignoreCase = true))
    }

    private suspend fun seedSessionWithInteraction(): String {
        val sessionId = "sesi-ix"
        db.sessionDao().upsert(
            ChatSessionEntity(
                id = sessionId, accountId = "acc-1", title = "Sesi IX",
                model = "fake-fast", systemInstruction = null,
                settings = RunSettings(), tools = ToolsConfig(),
                updatedAtMillis = 1L, interactionId = "ix-lama",
            ),
        )
        db.messageDao().upsert(
            ChatMessageEntity(
                id = "m-user", sessionId = sessionId, accountId = "acc-1", role = "user",
                parts = listOf(Part.Text("Halo")), usage = null, citations = emptyList(),
                createdAtMillis = 10L,
            ),
        )
        db.messageDao().upsert(
            ChatMessageEntity(
                id = "m-model", sessionId = sessionId, accountId = "acc-1", role = "model",
                parts = listOf(Part.Text("Hai")), usage = null, citations = emptyList(),
                createdAtMillis = 20L,
            ),
        )
        return sessionId
    }

    // Issue #16.1: cabang ulang tidak boleh meneruskan interactionId lama ke server.
    @Test
    fun regenerate_clearsInteractionIdBeforeBranching() = runBlocking {
        seedActiveAccount()
        val sessionId = seedSessionWithInteraction()
        deps().chats.regenerate(sessionId, "m-model").toList()
        val req = fake.generateRequests.last()
        assertEquals(null, req.previousInteractionId)
        assertEquals(false, req.useInteractionsApi)
        assertEquals(null, db.sessionDao().getById(sessionId)?.interactionId)
    }

    @Test
    fun editAndRerun_clearsInteractionIdBeforeBranching() = runBlocking {
        seedActiveAccount()
        val sessionId = seedSessionWithInteraction()
        deps().chats.editAndRerun(sessionId, "m-user", "Halo baru").toList()
        val req = fake.generateRequests.last()
        assertEquals(null, req.previousInteractionId)
        assertEquals(false, req.useInteractionsApi)
    }

    // Issue #16.2: judul kosong dari Drive memakai nama berkas sebagai fallback.
    @Test
    fun librarySync_blankTitleFallsBackToDriveFileName() = runBlocking {
        seedActiveAccount()
        val prompt = StudioPrompt(
            title = "", systemInstruction = null, settings = RunSettings(), model = "fake-fast",
            chunks = listOf(StudioChunk("user", "isi", false, listOf(Part.Text("isi")))), extraJson = "",
        )
        fake.seedDriveFile("Catatan Penting.json", prompt, "2026-01-01T00:00:00Z")
        deps().library.sync()
        val titles = db.sessionDao().listForAccount("acc-1").map { it.title }
        assertTrue("judul sesi: $titles", titles.contains("Catatan Penting"))
    }

    // Issue #16.2: pesan hanya lampiran non-teks bukan chunk thought (all{} vakum).
    @Test
    fun librarySync_attachmentOnlyMessageNotMarkedThought() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val session = deps.chats.createSession("fake-fast")
        db.messageDao().upsert(
            ChatMessageEntity(
                id = "m-att", sessionId = session.id, accountId = "acc-1", role = "user",
                parts = listOf(Part.InlineData("image/png", "@@@")),
                usage = null, citations = emptyList(), createdAtMillis = 30L,
            ),
        )
        deps.library.sync()
        val entity = db.sessionDao().getById(session.id)!!
        val stored = fake.driveReadPrompt(AuthContext(driveAccessToken = "fake-token"), entity.driveFileId!!)
        val chunk = stored.chunks.single { c -> c.parts.any { it is Part.InlineData } }
        assertEquals(false, chunk.isThought)
    }

    // Issue #16.3: probe native via CoreGateway + probe akses Drive nyata.
    @Test
    fun diagnostics_probesNativeLibAndDriveAccess() = runBlocking {
        seedActiveAccount()
        val diag = DiagnosticsRepositoryImpl(context, db, secure, AuthProvider(db, secure), fake) { "" }
        var results = diag.runDiagnostics().toMap()
        assertTrue(results["Library native Rust"] ?: "", results["Library native Rust"]!!.contains("Aktif"))
        assertTrue(results["Drive"] ?: "", results["Drive"]!!.contains("folder AI Studio ditemukan"))
        fake.simulateMissingNativeLib = true
        results = diag.runDiagnostics().toMap()
        assertTrue(results["Library native Rust"] ?: "", results["Library native Rust"]!!.contains("Tidak ditemukan"))
    }

    // Issue #16.4: MIME berparameter (TTS PCM) dinormalisasi sebelum MediaStore.
    @Test
    fun mediaMimeType_normalizesParameters() {
        assertEquals("audio/l16", normalizeMimeType("audio/L16;codec=pcm;rate=24000"))
        assertEquals("image/png", normalizeMimeType(" IMAGE/PNG "))
    }

    // Issue #130: baris MediaStore IS_PENDING wajib dibersihkan bila stream
    // null, tulis gagal, atau publikasi (update) ditolak — bukan yatim abadi.
    @Test
    fun saveToGallery_success_publishesPendingRow() = runBlocking {
        val provider = installFakeMediaProvider()
        val uri = deps().media.saveToGallery("image/png", byteArrayOf(1, 2, 3), "foto")
        assertTrue(uri.startsWith("content://media"))
        assertEquals(1, provider.insertedValues.size)
        assertEquals(
            1,
            provider.insertedValues.single().getAsInteger(MediaStore.MediaColumns.IS_PENDING),
        )
        assertEquals(1, provider.updateValues.size)
        assertEquals(
            0,
            provider.updateValues.single().getAsInteger(MediaStore.MediaColumns.IS_PENDING),
        )
        assertTrue(provider.deletedUris.isEmpty())
    }

    @Test
    fun saveToGallery_openFailure_deletesPendingRow() = runBlocking {
        val provider = installFakeMediaProvider()
        provider.failOpen = true
        try {
            deps().media.saveToGallery("image/png", byteArrayOf(1), "foto")
            fail("buka stream yang gagal harus terpropagasi")
        } catch (e: java.io.FileNotFoundException) {
            // Provider menolak membuka stream (FNFE) — platform membersihkan
            // baris pending lalu meneruskan kegagalan apa adanya.
        }
        assertEquals(1, provider.deletedUris.size)
        assertTrue(provider.updateValues.isEmpty())
    }

    @Test
    fun saveToGallery_writeFailure_deletesPendingRow() = runBlocking {
        val provider = installFakeMediaProvider()
        provider.failWrite = true
        try {
            deps().media.saveToGallery("image/png", byteArrayOf(1, 2, 3), "foto")
            fail("tulis yang gagal harus terpropagasi")
        } catch (e: java.io.IOException) {
            // ENOSPC dari /dev/full — kegagalan tulis asli, bukan yatim.
        }
        assertEquals(1, provider.deletedUris.size)
        assertTrue(provider.updateValues.isEmpty())
    }

    @Test
    fun saveToGallery_publishRejected_deletesPendingRow() = runBlocking {
        val provider = installFakeMediaProvider()
        provider.updateResult = 0
        try {
            deps().media.saveToGallery("image/png", byteArrayOf(1), "foto")
            fail("update publikasi 0 harus gagal")
        } catch (e: IllegalStateException) {
            assertEquals("MediaStore gagal menerbitkan berkas tujuan.", e.message)
        }
        assertEquals(1, provider.deletedUris.size)
    }

    // Issue #130: jalur berkas eksternal (API 26–28) — kegagalan tulis tidak
    // menyisakan berkas parsial.
    @Test
    fun writeExternalBytes_failureLeavesNoPartialFile() {
        val dir = File(context.cacheDir, "uji-media-gagal").apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            val blocker = File(dir, "penghalang").apply { writeText("x") }
            val target = File(blocker, "berkas.bin")
            try {
                writeBytesDeletingOnFailure(target, byteArrayOf(1, 2, 3))
                fail("target tak tertuliskah harus gagal")
            } catch (e: java.io.IOException) {
                assertEquals(false, target.exists())
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun writeExternalBytes_successWritesAllBytes() {
        val dir = File(context.cacheDir, "uji-media-sukses").apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            val target = File(dir, "berkas.bin")
            writeBytesDeletingOnFailure(target, byteArrayOf(9, 8, 7))
            assertTrue(target.readBytes().contentEquals(byteArrayOf(9, 8, 7)))
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun installFakeMediaProvider(): FakeMediaProviderForTest {
        val provider = FakeMediaProviderForTest()
        // attachInfo eksplisit ber-authority: registerProviderInternal versi
        // Robolectric ini tidak mengisi authority pada ProviderInfo sehingga
        // transport menolak dengan SecurityException.
        val info = android.content.pm.ProviderInfo().apply {
            authority = "media"
            packageName = context.packageName
            name = FakeMediaProviderForTest::class.java.name
        }
        provider.attachInfo(context, info)
        ShadowContentResolver.registerProviderInternal("media", provider)
        return provider
    }

    // Issue #16.4: close() menutup channel inti (NonCancellable) sebelum scope batal.
    @Test
    fun liveClose_closesUnderlyingChannel() = runBlocking {
        seedActiveAccount()
        val app = context.applicationContext as Application
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val channel = deps().live.start(LiveConfig(model = "fake-smart"))
        channel.close()
        assertEquals(true, fake.lastLiveChannel?.closed)
    }

    // Issue #107: penutupan transport dibatasi waktu — close() yang menggantung
    // secara kooperatif (delay 60 dtk) tidak boleh menahan close() sesi.
    @Test
    fun liveClose_boundedWhenTransportCloseDelays() = runBlocking {
        seedActiveAccount()
        val app = context.applicationContext as Application
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val channel = deps().live.start(LiveConfig(model = "fake-smart"))
        fake.lastLiveChannel!!.closeDelayMs = 60_000

        val startedAt = System.nanoTime()
        withTimeout(10_000) { channel.close() }
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
        assertTrue("close() harus berbatas, elapsed=${elapsedMs}ms", elapsedMs < 10_000)
    }

    // Issue #107: transport yang MEMBLOKIR thread (non-kooperatif) pun tidak
    // boleh menahan close() — penutupan berjalan di IO dengan timeout, thread
    // yang macet ditinggalkan dan scope tetap dibatalkan.
    @Test
    fun liveClose_boundedWhenTransportCloseBlocksThread() = runBlocking {
        seedActiveAccount()
        val app = context.applicationContext as Application
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val channel = deps().live.start(LiveConfig(model = "fake-smart"))
        fake.lastLiveChannel!!.closeBlockMs = 30_000

        val startedAt = System.nanoTime()
        withTimeout(10_000) { channel.close() }
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
        assertTrue("close() harus berbatas, elapsed=${elapsedMs}ms", elapsedMs < 10_000)
    }

    // Treaty 0003 (#176): wrapper mendelegasikan sinyal aktivitas manual
    // dan mengembalikan Network setelah sesi ditutup.
    @Test
    fun liveManualActivity_delegatesToCoreChannel() = runBlocking {
        seedActiveAccount()
        val app = context.applicationContext as Application
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val channel = deps().live.start(
            LiveConfig(model = "fake-smart", manualActivityDetection = true),
        )

        assertEquals(true, channel.supportsManualActivity)
        try {
            channel.sendAudio(byteArrayOf(1))
            fail("audio manual di luar aktivitas harus ditolak")
        } catch (_: CoreError.BadRequest) { }
        channel.beginActivity()
        channel.sendAudio(byteArrayOf(2))
        channel.endActivity()
        assertEquals(1, fake.lastLiveChannel?.beginActivityCount)
        assertEquals(1, fake.lastLiveChannel?.endActivityCount)

        channel.close()
        try {
            channel.beginActivity()
            fail("beginActivity setelah close harus gagal")
        } catch (_: CoreError.Network) {
            // Dilarang mengirim ke transport setelah sesi ditutup.
        }
        try {
            channel.endActivity()
            fail("endActivity setelah close harus gagal")
        } catch (_: CoreError.Network) {
            // Sama untuk akhir aktivitas.
        }
        assertEquals(1, fake.lastLiveChannel?.beginActivityCount)
        assertEquals(1, fake.lastLiveChannel?.endActivityCount)
    }

    // Treaty 0003 (#176): tanpa opt-in config, BadRequest inti terpropagasi
    // lewat wrapper apa adanya.
    @Test
    fun liveManualActivity_withoutConfigFlag_throwsBadRequest() = runBlocking {
        seedActiveAccount()
        val app = context.applicationContext as Application
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val channel = deps().live.start(LiveConfig(model = "fake-smart"))
        try {
            channel.beginActivity()
            fail("beginActivity tanpa manualActivityDetection harus ditolak")
        } catch (e: CoreError.BadRequest) {
            assertTrue(e.detail.contains("manualActivityDetection"))
        }
        channel.close()
        try {
            channel.beginActivity()
            fail("Network harus diprioritaskan setelah close")
        } catch (_: CoreError.Network) {
            // Penutupan lebih dulu daripada pemeriksaan konfigurasi manual.
        }
    }

    // Issue #107: startup yang dibatalkan setelah kanal inti diperoleh tidak
    // meninggalkan kanal yatim (inti menutup kanal buatannya saat batal), dan
    // start berikutnya pada repository yang sama berjalan normal.
    @Test
    fun liveStart_cancelledDuringConnect_closesAcquiredChannel() = runBlocking {
        seedActiveAccount()
        val app = context.applicationContext as Application
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val deps = deps()
        fake.liveConnectDelayMs = 60_000

        val startJob = async { deps.live.start(LiveConfig(model = "fake-smart")) }
        delay(200)
        startJob.cancel()
        withTimeout(5_000) { startJob.join() }

        assertTrue(startJob.isCancelled)
        assertEquals(true, fake.lastLiveChannel?.closed)

        fake.liveConnectDelayMs = 0
        val channel = deps.live.start(LiveConfig(model = "fake-smart"))
        channel.close()
        assertEquals(true, fake.lastLiveChannel?.closed)
    }

    @Test
    fun liveStart_lateConnectCannotReplaceNewerSession() = runBlocking {
        seedActiveAccount()
        val app = context.applicationContext as Application
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val first = FakeLiveChannel()
        val second = FakeLiveChannel()
        val core = object : CoreGateway by fake {
            override suspend fun liveConnect(auth: AuthContext, config: LiveConfig): LiveChannel {
                if (config.model == "first") {
                    firstStarted.complete(Unit)
                    releaseFirst.await()
                    return first
                }
                return second
            }
        }
        val repo = LiveRepositoryImpl(context, core, AuthProvider(db, secure))
        val pending = async { runCatching { repo.start(LiveConfig(model = "first")) } }
        withTimeout(5_000) { firstStarted.await() }
        val newer = withTimeout(5_000) { repo.start(LiveConfig(model = "second")) }
        releaseFirst.complete(Unit)
        val stale = withTimeout(5_000) { pending.await() }
        assertTrue(stale.exceptionOrNull() is CoreError.Network)
        assertTrue(first.closed)
        assertEquals(false, second.closed)
        // Late cleanup must not remove the newer session's background observer.
        val registry = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        shadowOf(Looper.getMainLooper()).idle()
        withTimeout(5_000) { while (!second.closed) delay(10) }
        newer.close()
        assertTrue(second.closed)
    }

    @Test
    fun liveClose_invalidatesPendingConnectWithoutWaitingForNetwork() = runBlocking {
        seedActiveAccount()
        val app = context.applicationContext as Application
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val channel = FakeLiveChannel()
        val core = object : CoreGateway by fake {
            override suspend fun liveConnect(auth: AuthContext, config: LiveConfig): LiveChannel {
                started.complete(Unit)
                release.await()
                return channel
            }
        }
        val repo = LiveRepositoryImpl(context, core, AuthProvider(db, secure))
        val pending = async { runCatching { repo.start(LiveConfig(model = "first")) } }
        withTimeout(5_000) { started.await() }
        // Closing must finish even while the core connection remains suspended.
        withTimeout(2_000) { repo.closeSession() }
        release.complete(Unit)
        val stale = withTimeout(5_000) { pending.await() }
        assertTrue(stale.exceptionOrNull() is CoreError.Network)
        assertTrue(channel.closed)
    }

    @Test
    fun liveStart_cancelledNonCooperativeConnectClosesLateChannel() = runBlocking {
        seedActiveAccount()
        val app = context.applicationContext as Application
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val channel = FakeLiveChannel()
        val core = object : CoreGateway by fake {
            override suspend fun liveConnect(auth: AuthContext, config: LiveConfig): LiveChannel {
                started.complete(Unit)
                withContext(NonCancellable) { release.await() }
                return channel
            }
        }
        val repo = LiveRepositoryImpl(context, core, AuthProvider(db, secure))
        val pending = async { repo.start(LiveConfig(model = "first")) }
        withTimeout(5_000) { started.await() }
        pending.cancel()
        release.complete(Unit)
        withTimeout(5_000) { pending.join() }
        assertTrue(pending.isCancelled)
        assertTrue(channel.closed)
    }

    @Test
    fun liveStart_backgroundDuringConnectInvalidatesLateChannel() = runBlocking {
        seedActiveAccount()
        val app = context.applicationContext as Application
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val registry = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val channel = FakeLiveChannel()
        val core = object : CoreGateway by fake {
            override suspend fun liveConnect(auth: AuthContext, config: LiveConfig): LiveChannel {
                started.complete(Unit)
                release.await()
                return channel
            }
        }
        val repo = LiveRepositoryImpl(context, core, AuthProvider(db, secure))
        val pending = async { runCatching { repo.start(LiveConfig(model = "first")) } }
        withTimeout(5_000) { started.await() }
        registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        shadowOf(Looper.getMainLooper()).idle()
        release.complete(Unit)
        val stale = withTimeout(5_000) { pending.await() }
        assertTrue(stale.exceptionOrNull() is CoreError.Network)
        assertTrue(channel.closed)
    }

    @Test
    fun liveStart_alreadyBackgroundedNeverConnects() = runBlocking {
        seedActiveAccount()
        val app = context.applicationContext as Application
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val registry = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
        registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        val repo = LiveRepositoryImpl(context, fake, AuthProvider(db, secure))
        try {
            repo.start(LiveConfig(model = "fake-smart"))
            fail("Live tidak boleh dimulai saat aplikasi berada di latar")
        } catch (_: CoreError.Network) { }
        assertEquals(null, fake.lastLiveChannel)
    }

    @Test
    fun liveStart_fromIoRegistersLifecycleOnMainThread() = runBlocking {
        seedActiveAccount()
        val app = context.applicationContext as Application
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val repo = LiveRepositoryImpl(context, fake, AuthProvider(db, secure))
        val pending = async(Dispatchers.IO) { repo.start(LiveConfig(model = "fake-smart")) }
        try {
            withTimeout(10_000) {
                while (!pending.isCompleted) {
                    shadowOf(Looper.getMainLooper()).idle()
                    delay(10)
                }
            }
            val channel = pending.await()
            assertEquals(false, fake.lastLiveChannel?.closed)
            channel.close()
        } finally {
            pending.cancel()
            repo.closeSession()
        }
    }

    // Issue #90: pembuatan sesi atomik terhadap pembatalan — batal di tengah
    // createSession tidak meninggalkan sesi yatim maupun antrean sync
    // (transaksi sesi+sync digugurkan utuh). async DEFAULT + cancel segera:
    // anak dibatalkan sebelum sempat menyelesaikan panggilan; Room in-memory
    // tidak benar-benar menangguhkan sehingga UNDISPATCHED tak bisa dipakai
    // menyela di tengah (createSession selesai sinkron sebelum cancel tiba).
    @Test
    fun createSession_cancelledMidFlight_leavesNoOrphan() = runBlocking {
        seedActiveAccount()
        val deps = deps()

        val createJob = async {
            deps.chats.createSession("fake-fast")
        }
        createJob.cancel()
        withTimeout(5_000) { createJob.join() }

        assertTrue(createJob.isCancelled)
        assertTrue(deps.chats.sessions().first().isEmpty())
        assertTrue(db.syncDao().pendingForAccount("acc-1").isEmpty())
    }

    @Test
    fun createSession_preCancelled_throwsAndCreatesNothing() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val cancelledJob = Job().apply { cancel() }
        try {
            withContext(cancelledJob) { deps.chats.createSession("fake-fast") }
            fail("createSession pada coroutine yang sudah batal harus gagal")
        } catch (e: CancellationException) {
            // Diharapkan: pembatalan diteruskan apa adanya, tanpa sesi tercipta.
        }
        assertTrue(deps.chats.sessions().first().isEmpty())
        assertTrue(db.syncDao().pendingForAccount("acc-1").isEmpty())
    }

    // Amandemen 0001 / Issue #32: opt-in Interactions memulai sesi stateful baru
    // (previous=null pada giliran pertama) lalu memakai interactionId berikutnya.
    @Test
    fun interactionsOptIn_startsStatefulThenReusesInteractionId() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val session = deps.chats.createSession("fake-fast")
        assertEquals(false, session.useInteractionsApi)
        deps.chats.updateSession(session.copy(useInteractionsApi = true))

        deps.chats.send(session.id, "Halo interaksi", emptyList()).toList()
        val first = fake.generateRequests.last()
        assertEquals(true, first.useInteractionsApi)
        assertEquals(null, first.previousInteractionId)
        assertEquals("fake-interaction-1", db.sessionDao().getById(session.id)?.interactionId)

        deps.chats.send(session.id, "Lanjut", emptyList()).toList()
        val second = fake.generateRequests.last()
        assertEquals(true, second.useInteractionsApi)
        assertEquals("fake-interaction-1", second.previousInteractionId)
    }

    // Amandemen 0001 / Issue #32: kapabilitas model ter-cache per akun dan terekspos presisi.
    @Test
    fun modelCapabilities_cachedPerAccountAndExposed() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.models.refresh()
        val models = deps.models.models.first()
        val smart = models.single { it.id == "fake-smart" }
        assertTrue(smart.supportsThinkingLevels)
        assertTrue(smart.supportsThinkingBudget)
        assertTrue(smart.supportsTools)
        assertTrue(smart.supportsSafetySettings)
        assertEquals(false, smart.supportsMediaResolution)
        val fast = models.single { it.id == "fake-fast" }
        assertEquals(false, fast.supportsTools)
        assertEquals(false, fast.supportsThinkingLevels)
        val media = models.single { it.id == "fake-media" }
        assertTrue(media.supportsMediaResolution)
        // Amandemen treaty 0002: kapabilitas Live diteruskan apa adanya —
        // true hanya untuk model Live terkonfirmasi (fake-live, isMedia=true
        // mengikuti klasifikasi inti), false untuk model lain.
        val live = models.single { it.id == "fake-live" }
        assertTrue(live.supportsLive)
        assertTrue(live.isMedia)
        assertEquals(false, smart.supportsLive)
        assertEquals(false, fast.supportsLive)
        assertEquals(false, media.supportsLive)

        // Round-trip cache Room: instance repository baru atas basis data yang
        // sama tetap mengekspos supportsLive (terpersist di model_cache v3).
        val cached = deps().models.models.first()
        assertTrue(cached.single { it.id == "fake-live" }.supportsLive)
        assertEquals(false, cached.single { it.id == "fake-smart" }.supportsLive)
    }

    // C.5.8: aplikasi masuk latar menutup sesi Live (channel inti ikut tertutup).
    // Server mengakhiri sesi (aliran events inti selesai tanpa Failed):
    // sesi lokal wajib memberi tahu UI lalu menutup diri — mikrofon lepas
    // dan kanal inti tertutup, bukan terus menangkap audio ke kanal mati.
    @Test
    fun liveSession_closesWhenCoreStreamCompletes() = runBlocking {
        seedActiveAccount()
        val app = context.applicationContext as Application
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        fake.liveEventsCompleteImmediately = true
        val channel = deps().live.start(LiveConfig(model = "fake-smart"))

        // Deterministik (Issue #135): downstream adalah SharedFlow replay=0,
        // jadi Failed yang di-emit sebelum ada langganan aktif akan hilang.
        // CoroutineStart.UNDISPATCHED menjalankan pengoleksi sinkron sampai
        // suspend pertamanya — langganan SharedFlow terdaftar saat async
        // dibuat, SEBELUM latch dibuka di baris berikutnya. (async DEFAULT
        // berlangganan belakangan dan kalah balapan dari thread IO di
        // runner yang sibuk.) finally-cancel wajib: tanpa itu, runBlocking
        // menunggu anak async yang menggantung selamanya bila Failed tak
        // kunjung tiba (hang CI PR #87) alih-alih gagal-cepat via withTimeout.
        val failedDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            channel.events.first { it is LiveEvent.Failed }
        }
        try {
            fake.lastLiveChannel!!.completionLatch.complete(Unit)
            val failed = withTimeout(5_000) { failedDeferred.await() }
            assertTrue((failed as LiveEvent.Failed).error is CoreError.Internal)
            withTimeout(5_000) {
                while (fake.lastLiveChannel?.closed != true) delay(10)
            }
            assertEquals(true, fake.lastLiveChannel?.closed)
        } finally {
            failedDeferred.cancel()
        }
    }

    @Test
    fun liveSession_closesWhenAppBackgrounded() {
        val app = context.applicationContext as Application
        runBlocking {
            seedActiveAccount()
            shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
            val channel = deps().live.start(LiveConfig(model = "fake-smart"))
            // ProcessLifecycleOwner 2.10 tidak mengekspos handleLifecycleEvent publik;
            // registry-nya yang dibuka (handleLifecycleEvent di LifecycleRegistry publik).
            val registry = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            shadowOf(Looper.getMainLooper()).idle()
            // Penutupan transport berjalan di IO (D35): tunggu sebentar alih-alih
            // assert seketika yang balapan dengan penjadwal IO (pola sama
            // dengan tes liveSession_closesWhenCoreStreamCompletes di atas).
            withTimeout(5_000) {
                while (fake.lastLiveChannel?.closed != true) delay(10)
            }
            assertEquals(true, fake.lastLiveChannel?.closed)
            channel.close()
        }
    }

    // C.5.7: templat bawaan selalu hadir berdampingan dengan templat pengguna.
    @Test
    fun templates_includeBuiltinsAndUserTemplates() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        var ids = deps.templates.templates.first().map { it.id }
        assertTrue(ids.contains("builtin-ringkas"))
        deps.templates.save(
            PromptTemplate(
                id = "t-pengguna", title = "Milikku", category = "Umum",
                systemInstruction = null, userPrompt = "Halo", settings = RunSettings(),
            ),
        )
        ids = deps.templates.templates.first().map { it.id }
        assertTrue(ids.contains("t-pengguna"))
        assertTrue(ids.contains("builtin-ringkas"))
    }

    // Issue #147: edit templat bawaan (UI mempertahankan id) menaungi versi
    // bawaan untuk akun itu — bukan tersembunyi di balik presedensi bawaan.
    @Test
    fun templateEdit_shadowsBuiltinForAccount() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.save(
            PromptTemplate(
                id = "builtin-ringkas", title = "Ringkas versi saya", category = "Produktivitas",
                systemInstruction = null, userPrompt = "Ringkas gaya saya:", settings = RunSettings(),
            ),
        )
        val templates = deps.templates.templates.first()
        val ringkas = templates.filter { it.id == "builtin-ringkas" }
        assertEquals(1, ringkas.size)
        assertEquals("Ringkas versi saya", ringkas.single().title)
        assertTrue(templates.any { it.id == "builtin-formal" })
    }

    // Issue #147: menghapus templat bawaan menyembunyikannya untuk akun itu
    // saja (tombstone per akun) — akun lain tetap melihat bawaan utuh.
    @Test
    fun templateDelete_hidesBuiltinOnlyForAccount() = runBlocking {
        seedActiveAccount()
        insertAccount("acc-2", "dua@contoh.id", active = false)
        val deps = deps()

        deps.templates.delete("builtin-ringkas")
        assertTrue(deps.templates.templates.first().none { it.id == "builtin-ringkas" })
        assertTrue(deps.templates.templates.first().any { it.id == "builtin-formal" })

        deps.accounts.switchTo("acc-2")
        assertTrue(deps.templates.templates.first().any { it.id == "builtin-ringkas" })
    }

    // Issue #147: edit lalu hapus bawaan menghilangkan templat itu sepenuhnya
    // (baris override terhapus DAN tombstone mencegah bawaan muncul kembali).
    @Test
    fun templateDeleteAfterEdit_removesBuiltinCompletely() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.save(
            PromptTemplate(
                id = "builtin-ringkas", title = "Suntingan", category = "Produktivitas",
                systemInstruction = null, userPrompt = "X", settings = RunSettings(),
            ),
        )
        deps.templates.delete("builtin-ringkas")
        assertTrue(deps.templates.templates.first().none { it.id == "builtin-ringkas" })
    }

    // Issue #147: menyimpan ulang id bawaan yang sudah dihapus membangkitkannya
    // sebagai override pengguna (tombstone dibersihkan oleh save).
    @Test
    fun templateSaveAfterDelete_resurrectsBuiltinAsOverride() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.delete("builtin-formal")
        assertTrue(deps.templates.templates.first().none { it.id == "builtin-formal" })

        deps.templates.save(
            PromptTemplate(
                id = "builtin-formal", title = "Formal versi saya", category = "Menulis",
                systemInstruction = null, userPrompt = "Y", settings = RunSettings(),
            ),
        )
        val formal = deps.templates.templates.first().single { it.id == "builtin-formal" }
        assertEquals("Formal versi saya", formal.title)
    }

    // Issue #147: PK komposit (id, accountId) — templat ber-id sama di dua akun
    // tidak lagi saling menimpa lintas akun (sebelumnya PK global + REPLACE).
    @Test
    fun templateSameIdAcrossAccounts_doesNotOverwrite() = runBlocking {
        seedActiveAccount()
        insertAccount("acc-2", "dua@contoh.id", active = false)
        val deps = deps()

        deps.templates.save(
            PromptTemplate(
                id = "t-bersama", title = "Punya Satu", category = "Umum",
                systemInstruction = null, userPrompt = "Satu", settings = RunSettings(),
            ),
        )
        deps.accounts.switchTo("acc-2")
        deps.templates.save(
            PromptTemplate(
                id = "t-bersama", title = "Punya Dua", category = "Umum",
                systemInstruction = null, userPrompt = "Dua", settings = RunSettings(),
            ),
        )
        assertEquals(
            "Punya Dua",
            deps.templates.templates.first().single { it.id == "t-bersama" }.title,
        )

        deps.accounts.switchTo("acc-1")
        assertEquals(
            "Punya Satu",
            deps.templates.templates.first().single { it.id == "t-bersama" }.title,
        )
    }

    // Issue #147: signOut menghapus tombstone akun — akun yang sama masuk lagi
    // melihat templat bawaan utuh (tidak ada status hapus yang tertinggal).
    @Test
    fun signOut_clearsTemplateTombstones() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.delete("builtin-belajar")
        assertTrue(deps.templates.templates.first().none { it.id == "builtin-belajar" })

        deps.accounts.signOut("acc-1")
        insertAccount("acc-1", "satu@contoh.id", active = true)
        assertTrue(deps.templates.templates.first().any { it.id == "builtin-belajar" })
    }

    // Issue #182: hapus templat atomik — batal sebelum delete berjalan tidak
    // meninggalkan keadaan setengah (override hilang tanpa tombstone, yang
    // akan membuat bawaan asli muncul kembali di mata UI yang menerima error).
    @Test
    fun templateDelete_preCancelled_leavesOverrideIntact() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.save(
            PromptTemplate(
                id = "builtin-ringkas", title = "Suntingan Saya", category = "Produktivitas",
                systemInstruction = null, userPrompt = "X", settings = RunSettings(),
            ),
        )
        val cancelledJob = Job().apply { cancel() }
        try {
            withContext(cancelledJob) { deps.templates.delete("builtin-ringkas") }
            fail("delete pada coroutine yang sudah batal harus gagal")
        } catch (e: CancellationException) {
            // Diharapkan: pembatalan diteruskan apa adanya.
        }
        val ringkas = deps.templates.templates.first().single { it.id == "builtin-ringkas" }
        assertEquals("Suntingan Saya", ringkas.title)
        assertTrue(db.templateDao().observeTombstoneIds("acc-1").first().isEmpty())
    }

    @Test
    fun templateDelete_cancelledMidFlight_leavesOverrideIntact() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.save(
            PromptTemplate(
                id = "builtin-ringkas", title = "Suntingan Saya", category = "Produktivitas",
                systemInstruction = null, userPrompt = "X", settings = RunSettings(),
            ),
        )
        val deleteJob = async { deps.templates.delete("builtin-ringkas") }
        deleteJob.cancel()
        withTimeout(5_000) { deleteJob.join() }

        assertTrue(deleteJob.isCancelled)
        val ringkas = deps.templates.templates.first().single { it.id == "builtin-ringkas" }
        assertEquals("Suntingan Saya", ringkas.title)
        assertTrue(db.templateDao().observeTombstoneIds("acc-1").first().isEmpty())
    }

    // Issue #182: simpan templat atomik — batal sebelum save berjalan tidak
    // menghapus tombstone tanpa override pengganti (id akan hilang tersembunyi
    // atau, sebaliknya, tombstone tertinggal menekan override yang baru).
    @Test
    fun templateSave_preCancelled_leavesTombstoneIntact() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.delete("builtin-formal")
        val cancelledJob = Job().apply { cancel() }
        try {
            withContext(cancelledJob) {
                deps.templates.save(
                    PromptTemplate(
                        id = "builtin-formal", title = "Formal Saya", category = "Menulis",
                        systemInstruction = null, userPrompt = "Y", settings = RunSettings(),
                    ),
                )
            }
            fail("save pada coroutine yang sudah batal harus gagal")
        } catch (e: CancellationException) {
            // Diharapkan: pembatalan diteruskan apa adanya.
        }
        assertTrue(deps.templates.templates.first().none { it.id == "builtin-formal" })
        assertEquals(listOf("builtin-formal"), db.templateDao().observeTombstoneIds("acc-1").first())
    }

    @Test
    fun templateSave_cancelledMidFlight_afterDelete_leavesTombstoneIntact() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.delete("builtin-formal")
        val saveJob = async {
            deps.templates.save(
                PromptTemplate(
                    id = "builtin-formal", title = "Formal Saya", category = "Menulis",
                    systemInstruction = null, userPrompt = "Y", settings = RunSettings(),
                ),
            )
        }
        saveJob.cancel()
        withTimeout(5_000) { saveJob.join() }

        assertTrue(saveJob.isCancelled)
        assertTrue(deps.templates.templates.first().none { it.id == "builtin-formal" })
        assertEquals(listOf("builtin-formal"), db.templateDao().observeTombstoneIds("acc-1").first())
    }

    // Issue #182: observasi delete-setelah-edit — tidak ada emisi yang pernah
    // mengekspos bawaan asli sesudah edit tersimpan (jendela non-atomik
    // "override terhapus, tombstone belum tertulis" tidak terlihat pengamat).
    @Test
    fun templateDeleteAfterEdit_noEmissionExposesOriginalBuiltin() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.save(
            PromptTemplate(
                id = "builtin-ringkas", title = "Suntingan Saya", category = "Produktivitas",
                systemInstruction = null, userPrompt = "X", settings = RunSettings(),
            ),
        )
        val emissions = mutableListOf<List<PromptTemplate>>()
        val collector = async(start = CoroutineStart.UNDISPATCHED) {
            deps.templates.templates.toList(emissions)
        }
        try {
            deps.templates.delete("builtin-ringkas")
            withTimeout(2_000) {
                while (emissions.isEmpty() || emissions.last().any { it.id == "builtin-ringkas" }) {
                    delay(10)
                }
            }
        } finally {
            collector.cancel()
            withTimeout(5_000) { collector.join() }
        }
        assertTrue(emissions.isNotEmpty())
        assertTrue(
            emissions.all { list ->
                list.none { it.id == "builtin-ringkas" && it.title == "Ringkaskan teks" }
            },
        )
        assertTrue(emissions.last().none { it.id == "builtin-ringkas" })
    }

    // Issue #182: observasi save-setelah-delete — tidak ada emisi yang pernah
    // mengekspos bawaan asli (jendela non-atomik "override tertulis, tombstone
    // belum terhapus" tak terlihat; keadaan akhir adalah override pengguna).
    @Test
    fun templateSaveAfterDelete_noEmissionExposesOriginalBuiltin() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.delete("builtin-formal")
        val emissions = mutableListOf<List<PromptTemplate>>()
        val collector = async(start = CoroutineStart.UNDISPATCHED) {
            deps.templates.templates.toList(emissions)
        }
        try {
            deps.templates.save(
                PromptTemplate(
                    id = "builtin-formal", title = "Formal Saya", category = "Menulis",
                    systemInstruction = null, userPrompt = "Y", settings = RunSettings(),
                ),
            )
            withTimeout(2_000) {
                while (
                    emissions.isEmpty() ||
                        emissions.last().singleOrNull { it.id == "builtin-formal" }?.title != "Formal Saya"
                ) {
                    delay(10)
                }
            }
        } finally {
            collector.cancel()
            withTimeout(5_000) { collector.join() }
        }
        assertTrue(emissions.isNotEmpty())
        assertTrue(
            emissions.all { list ->
                list.none { it.id == "builtin-formal" && it.title == "Tulis ulang formal" }
            },
        )
        assertEquals(
            "Formal Saya",
            emissions.last().single { it.id == "builtin-formal" }.title,
        )
    }

    // Issue #182: operasi templat bergantian antar-akun tetap terisolasi —
    // tombstone acc-1 tidak menekan override acc-2, dan penghapusan di acc-2
    // tidak menghidupkan kembali apa pun di acc-1.
    @Test
    fun templateOpsAcrossAccounts_interleavedStayIsolated() = runBlocking {
        seedActiveAccount()
        insertAccount("acc-2", "dua@contoh.id", active = false)
        val deps = deps()

        deps.templates.delete("builtin-ringkas") // tombstone acc-1
        deps.accounts.switchTo("acc-2")
        deps.templates.save(
            PromptTemplate(
                id = "builtin-ringkas", title = "Versi Dua", category = "Produktivitas",
                systemInstruction = null, userPrompt = "Dua", settings = RunSettings(),
            ),
        )
        assertEquals(
            "Versi Dua",
            deps.templates.templates.first().single { it.id == "builtin-ringkas" }.title,
        )

        deps.accounts.switchTo("acc-1")
        assertTrue(deps.templates.templates.first().none { it.id == "builtin-ringkas" })

        deps.accounts.switchTo("acc-2")
        deps.templates.delete("builtin-ringkas") // hapus override acc-2 -> tombstone acc-2
        assertTrue(deps.templates.templates.first().none { it.id == "builtin-ringkas" })

        deps.accounts.switchTo("acc-1")
        assertTrue(deps.templates.templates.first().none { it.id == "builtin-ringkas" })
    }

    // Issue #182: penghapusan data akun atomik — signOut yang batal sebelum
    // berjalan meninggalkan seluruh data akun utuh (tidak ada wipe setengah
    // jalan; transaksi penghapusan digugurkan utuh).
    @Test
    fun signOut_preCancelled_leavesAccountDataIntact() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.delete("builtin-belajar")
        deps.templates.save(
            PromptTemplate(
                id = "t-pengguna", title = "Milikku", category = "Umum",
                systemInstruction = null, userPrompt = "Halo", settings = RunSettings(),
            ),
        )
        val cancelledJob = Job().apply { cancel() }
        try {
            withContext(cancelledJob) { deps.accounts.signOut("acc-1") }
            fail("signOut pada coroutine yang sudah batal harus gagal")
        } catch (e: CancellationException) {
            // Diharapkan: pembatalan diteruskan apa adanya.
        }
        assertNotNull(db.accountDao().getById("acc-1"))
        val templates = deps.templates.templates.first()
        assertTrue(templates.none { it.id == "builtin-belajar" })
        assertTrue(templates.any { it.id == "t-pengguna" })
    }

    // Audit B.8.4 putaran 1 (D39): operasi multi-tulis chat/pustaka atomik
    // terhadap pembatalan — batal pra-jalan maupun di tengah tidak
    // meninggalkan keadaan setengah (sesi zombie, riwayat terpotong,
    // op sync yatim, sesi impor tanpa pesan lengkap).
    @Test
    fun deleteSession_preCancelled_leavesSessionMessagesAndQueueIntact() = runBlocking {
        seedActiveAccount()
        seedSessionWithMessages("acc-1", "s-1", driveFileId = "file-1")
        val deps = deps()
        val cancelledJob = Job().apply { cancel() }
        try {
            withContext(cancelledJob) { deps.chats.deleteSession("s-1") }
            fail("deleteSession pada coroutine yang sudah batal harus gagal")
        } catch (e: CancellationException) {
            // Diharapkan: pembatalan diteruskan apa adanya.
        }
        assertEquals(listOf("s-1"), deps.chats.sessions().first().map { it.id })
        assertEquals(2, db.messageDao().listForSession("s-1").size)
        assertTrue(db.syncDao().pendingForAccount("acc-1").none { it.kind == "delete" })
    }

    @Test
    fun deleteSession_cancelledMidFlight_leavesEverythingIntact() = runBlocking {
        seedActiveAccount()
        seedSessionWithMessages("acc-1", "s-1", driveFileId = "file-1")
        val deps = deps()
        val deleteJob = async { deps.chats.deleteSession("s-1") }
        deleteJob.cancel()
        withTimeout(5_000) { deleteJob.join() }

        assertTrue(deleteJob.isCancelled)
        assertEquals(listOf("s-1"), deps.chats.sessions().first().map { it.id })
        assertEquals(2, db.messageDao().listForSession("s-1").size)
        assertTrue(db.syncDao().pendingForAccount("acc-1").none { it.kind == "delete" })
    }

    @Test
    fun updateSession_preCancelled_leavesTitleAndQueueUnchanged() = runBlocking {
        seedActiveAccount()
        seedSessionWithMessages("acc-1", "s-1")
        val deps = deps()
        val current = deps.chats.sessions().first().single()
        val cancelledJob = Job().apply { cancel() }
        try {
            withContext(cancelledJob) { deps.chats.updateSession(current.copy(title = "Baru")) }
            fail("updateSession pada coroutine yang sudah batal harus gagal")
        } catch (e: CancellationException) {
            // Diharapkan: pembatalan diteruskan apa adanya.
        }
        assertEquals("Sesi Uji", deps.chats.sessions().first().single().title)
        assertTrue(db.syncDao().pendingForAccount("acc-1").isEmpty())
    }

    @Test
    fun regenerate_preCancelled_leavesHistoryIntact() = runBlocking {
        seedActiveAccount()
        seedSessionWithMessages("acc-1", "s-1")
        val deps = deps()
        val cancelledJob = Job().apply { cancel() }
        try {
            withContext(cancelledJob) { deps.chats.regenerate("s-1", "s-1-m1").toList() }
            fail("regenerate pada coroutine yang sudah batal harus gagal")
        } catch (e: CancellationException) {
            // Diharapkan: pembatalan diteruskan apa adanya.
        }
        assertEquals(2, db.messageDao().listForSession("s-1").size)
    }

    @Test
    fun editAndRerun_preCancelled_leavesMessagesIntact() = runBlocking {
        seedActiveAccount()
        seedSessionWithMessages("acc-1", "s-1")
        val deps = deps()
        val cancelledJob = Job().apply { cancel() }
        try {
            withContext(cancelledJob) { deps.chats.editAndRerun("s-1", "s-1-m0", "Baru") }
            fail("editAndRerun pada coroutine yang sudah batal harus gagal")
        } catch (e: CancellationException) {
            // Diharapkan: pembatalan diteruskan apa adanya.
        }
        val messages = db.messageDao().listForSession("s-1")
        assertEquals(2, messages.size)
        assertEquals("Halo", (messages.first { it.id == "s-1-m0" }.parts.first() as Part.Text).text)
    }

    @Test
    fun importJson_preCancelled_createsNothing() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val cancelledJob = Job().apply { cancel() }
        try {
            withContext(cancelledJob) {
                deps.library.importJson("""{"title":"Impor Uji","text":"Halo impor"}""")
            }
            fail("importJson pada coroutine yang sudah batal harus gagal")
        } catch (e: CancellationException) {
            // Diharapkan: pembatalan diteruskan apa adanya.
        }
        assertTrue(deps.chats.sessions().first().isEmpty())
    }

    @Test
    fun importJson_cancelledMidFlight_createsNothing() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val importJob = async {
            deps.library.importJson("""{"title":"Impor Uji","text":"Halo impor"}""")
        }
        importJob.cancel()
        withTimeout(5_000) { importJob.join() }

        assertTrue(importJob.isCancelled)
        assertTrue(deps.chats.sessions().first().isEmpty())
    }

    @Test
    fun sync_preCancelled_leavesLocalSessionsUnchanged() = runBlocking {
        seedActiveAccount()
        seedSessionWithMessages("acc-1", "s-1", driveFileId = "file-1")
        val deps = deps()
        val cancelledJob = Job().apply { cancel() }
        try {
            withContext(cancelledJob) { deps.library.sync() }
            fail("sync pada coroutine yang sudah batal harus gagal")
        } catch (e: CancellationException) {
            // Diharapkan: pembatalan diteruskan apa adanya.
        }
        assertEquals(listOf("s-1"), deps.chats.sessions().first().map { it.id })
        assertEquals(2, db.messageDao().listForSession("s-1").size)
    }

    // Audit B.8.4 putaran 1 (D39/C.5.3): permukaan chat terisolasi per akun
    // aktif di repository — pesan, generasi, draf, hitung token, dan
    // pembaruan sesi akun lain tidak terekspos maupun disentuh.
    @Test
    fun messages_otherAccountSession_hiddenUntilSwitch() = runBlocking {
        seedActiveAccount()
        insertAccount("acc-2", "dua@contoh.id", active = false)
        seedSessionWithMessages("acc-2", "s-2")
        val deps = deps()

        assertTrue(deps.chats.messages("s-2").first().isEmpty())

        deps.accounts.switchTo("acc-2")
        assertEquals(2, deps.chats.messages("s-2").first().size)
    }

    @Test
    fun send_otherAccountSession_throwsNotFoundAndAppendsNothing() = runBlocking {
        seedActiveAccount()
        insertAccount("acc-2", "dua@contoh.id", active = false)
        seedSessionWithMessages("acc-2", "s-2", messageTexts = emptyList())
        val deps = deps()
        try {
            deps.chats.send("s-2", "Halo", emptyList()).toList()
            fail("send ke sesi akun lain harus ditolak")
        } catch (e: IllegalStateException) {
            assertEquals("Sesi tidak ditemukan.", e.message)
        }
        assertTrue(db.messageDao().listForSession("s-2").isEmpty())
    }

    @Test
    fun draft_otherAccountSession_isolated() = runBlocking {
        seedActiveAccount()
        insertAccount("acc-2", "dua@contoh.id", active = false)
        seedSessionWithMessages("acc-2", "s-2", draft = "rahasia")
        val deps = deps()

        assertEquals("", deps.chats.loadDraft("s-2"))
        deps.chats.saveDraft("s-2", "baru")

        deps.accounts.switchTo("acc-2")
        assertEquals("rahasia", deps.chats.loadDraft("s-2"))
    }

    // Issue #204/D44: saveDraft berupa UPDATE kolom draft ter-scope — tidak
    // menimpa perubahan sesi lain (judul) dan tidak menghidupkan sesi yang
    // sudah dihapus pemiliknya; batal sebelum jalan tidak menulis apa pun.
    @Test
    fun saveDraft_afterTitleUpdate_preservesTitleAndSavesDraft() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val session = deps.chats.createSession("fake-fast")
        deps.chats.updateSession(session.copy(title = "Baru"))

        deps.chats.saveDraft(session.id, "draf saya")

        val stored = deps.chats.sessions().first().single()
        assertEquals("Baru", stored.title)
        assertEquals("draf saya", deps.chats.loadDraft(session.id))
    }

    @Test
    fun saveDraft_afterOwnerSignOut_doesNotResurrectSession() = runBlocking {
        seedActiveAccount()
        insertAccount("acc-2", "dua@contoh.id", active = false)
        seedSessionWithMessages("acc-1", "s-1", draft = "lama")
        val deps = deps()

        deps.accounts.switchTo("acc-2")
        deps.accounts.signOut("acc-1")
        deps.chats.saveDraft("s-1", "hantu")

        assertEquals(null, db.sessionDao().getById("s-1"))
        assertTrue(db.sessionDao().listForAccount("acc-1").isEmpty())
    }

    @Test
    fun saveDraft_preCancelled_throwsAndLeavesDraftUnchanged() = runBlocking {
        seedActiveAccount()
        seedSessionWithMessages("acc-1", "s-1", draft = "lama")
        val deps = deps()
        val cancelledJob = Job().apply { cancel() }
        try {
            withContext(cancelledJob) { deps.chats.saveDraft("s-1", "baru") }
            fail("saveDraft pada coroutine yang sudah batal harus gagal")
        } catch (e: CancellationException) {
            // Diharapkan: pembatalan diteruskan apa adanya.
        }
        assertEquals("lama", deps.chats.loadDraft("s-1"))
    }

    // Finalisasi generasi menulis kolomnya sendiri (D44) — draf yang disimpan
    // sebelum/during stream tidak tertimpa snapshot lama; judul otomatis
    // dari teks pengguna pertama tetap diterapkan.
    @Test
    fun saveDraft_survivesStreamFinalize() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val session = deps.chats.createSession("fake-fast")
        deps.chats.saveDraft(session.id, "draf saya")

        deps.chats.send(session.id, "halo dunia", emptyList()).toList()

        val stored = deps.chats.sessions().first().single()
        assertEquals("halo dunia", stored.title)
        assertEquals("draf saya", deps.chats.loadDraft(session.id))
    }

    @Test
    fun countTokens_otherAccountSession_estimatesDraftOnly() = runBlocking {
        seedActiveAccount()
        insertAccount("acc-2", "dua@contoh.id", active = false)
        seedSessionWithMessages(
            "acc-2",
            "s-2",
            messageTexts = listOf("user" to "x".repeat(40)),
        )
        val deps = deps()

        val result = deps.chats.countTokens("s-2", "abc")
        assertEquals(TokenCount(fake.estimateTokensLocal("abc")), result)
    }

    @Test
    fun updateSession_otherAccountSession_ignored() = runBlocking {
        seedActiveAccount()
        insertAccount("acc-2", "dua@contoh.id", active = false)
        seedSessionWithMessages("acc-2", "s-2")
        val deps = deps()

        deps.accounts.switchTo("acc-2")
        val owned = deps.chats.sessions().first().single()
        deps.accounts.switchTo("acc-1")
        deps.chats.updateSession(owned.copy(title = "Baru"))

        deps.accounts.switchTo("acc-2")
        assertEquals("Sesi Uji", deps.chats.sessions().first().single().title)
        assertTrue(db.syncDao().pendingForAccount("acc-2").isEmpty())
    }

    private suspend fun seedSessionWithMessages(
        accountId: String,
        sessionId: String,
        driveFileId: String? = null,
        draft: String = "",
        messageTexts: List<Pair<String, String>> = listOf("user" to "Halo", "model" to "Hai"),
    ) {
        db.sessionDao().upsert(
            ChatSessionEntity(
                id = sessionId, accountId = accountId, title = "Sesi Uji",
                model = "fake-fast", systemInstruction = null,
                settings = RunSettings(), tools = ToolsConfig(),
                updatedAtMillis = 1L, interactionId = null,
                driveFileId = driveFileId, draft = draft,
            ),
        )
        messageTexts.forEachIndexed { index, (role, text) ->
            db.messageDao().upsert(
                ChatMessageEntity(
                    id = "$sessionId-m$index", sessionId = sessionId, accountId = accountId,
                    role = role, parts = listOf(Part.Text(text)), usage = null,
                    citations = emptyList(), createdAtMillis = 10L + index, isStreaming = false,
                ),
            )
        }
    }

    private suspend fun seedSessionWithArtifact(accountId: String, sessionId: String) {
        db.sessionDao().upsert(
            ChatSessionEntity(
                id = sessionId, accountId = accountId, title = "Sesi Artefak",
                model = "fake-fast", systemInstruction = null,
                settings = RunSettings(), tools = ToolsConfig(),
                updatedAtMillis = 1L, interactionId = null,
            ),
        )
        db.artifactDao().insertAll(
            listOf(
                ArtifactEntity(
                    id = "art-$sessionId", accountId = accountId, sessionId = sessionId,
                    sourceMessageId = "m-1", path = "Contoh.kt", language = "kotlin",
                    content = "val x = 1",
                ),
            ),
        )
    }

    // Issue #165: observasi artefak ter-scope akun aktif dan mengikuti
    // pergantian akun (aliran yang sama kosong di akun lain, berisi lagi
    // setelah kembali) — sessionId lama tak lagi membuka artefak akun lain.
    @Test
    fun artifactsOf_scopedToActiveAccountAndFollowsSwitch() = runBlocking {
        seedActiveAccount()
        insertAccount("acc-2", "dua@contoh.id", active = false)
        seedSessionWithArtifact("acc-1", "sesi-a1")
        val deps = deps()
        val flow = deps.artifacts.artifactsOf("sesi-a1")

        assertEquals(1, flow.first().size)
        deps.accounts.switchTo("acc-2")
        assertTrue(flow.first().isEmpty())
        deps.accounts.switchTo("acc-1")
        assertEquals(1, flow.first().size)
    }

    @Test
    fun artifactsOf_withoutActiveAccount_empty() = runBlocking {
        val deps = deps()
        assertTrue(deps.artifacts.artifactsOf("sesi-apa-pun").first().isEmpty())
    }

    @Test
    fun artifactsOf_unknownSession_empty() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        assertTrue(deps.artifacts.artifactsOf("tidak-ada").first().isEmpty())
    }

    // Issue #165: ekspor sesi akun lain ditolak sebagai "tidak ditemukan"
    // (pesan identik dengan sesi tak dikenal — tanpa kebocoran keberadaan).
    @Test
    fun export_otherAccountSession_throwsNotFound() = runBlocking {
        seedActiveAccount()
        insertAccount("acc-2", "dua@contoh.id", active = false)
        seedSessionWithArtifact("acc-1", "sesi-a1")
        val deps = deps()
        deps.accounts.switchTo("acc-2")
        try {
            deps.artifacts.export("sesi-a1")
            fail("ekspor sesi akun lain harus ditolak")
        } catch (e: IllegalStateException) {
            assertEquals("Sesi tidak ditemukan.", e.message)
        }
    }

    @Test
    fun export_unknownSession_throwsNotFound() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        try {
            deps.artifacts.export("tidak-ada")
            fail("ekspor sesi tak dikenal harus ditolak")
        } catch (e: IllegalStateException) {
            assertEquals("Sesi tidak ditemukan.", e.message)
        }
    }

    @Test
    fun export_withoutActiveAccount_throws() = runBlocking {
        val deps = deps()
        try {
            deps.artifacts.export("sesi-apa-pun")
            fail("ekspor tanpa akun aktif harus ditolak")
        } catch (e: IllegalStateException) {
            assertEquals("Belum ada akun aktif.", e.message)
        }
    }

    // Issue #165: ekspor pemilik berhasil; ZIP final ada dan tak ada sisa
    // berkas sementara (penulisan atomik tmp -> rename).
    @Test
    fun export_ownerSession_succeedsWithoutTmpLeftovers() = runBlocking {
        seedActiveAccount()
        seedSessionWithArtifact("acc-1", "sesi-a1")
        val deps = deps()

        val uri = deps.artifacts.export("sesi-a1")
        assertTrue(uri.startsWith("content://"))
        val dir = File(context.cacheDir, "artifacts")
        assertTrue(File(dir, "artefak-sesi-a1.zip").isFile)
        assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    // Issue #44: ganti mode Interactions (atau model) me-reset interactionId tersimpan;
    // giliran pertama setelah reset memulai interaksi stateful baru (previous=null).
    @Test
    fun interactionsToggle_resetsInteractionIdOnModeOrModelSwitch() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val session = deps.chats.createSession("fake-fast")
        deps.chats.updateSession(session.copy(useInteractionsApi = true))
        deps.chats.send(session.id, "satu", emptyList()).toList()
        assertEquals("fake-interaction-1", db.sessionDao().getById(session.id)?.interactionId)

        deps.chats.updateSession(session.copy(useInteractionsApi = false))
        assertEquals(null, db.sessionDao().getById(session.id)?.interactionId)
        deps.chats.send(session.id, "dua", emptyList()).toList()
        assertEquals(false, fake.generateRequests.last().useInteractionsApi)
        assertEquals(null, fake.generateRequests.last().previousInteractionId)

        deps.chats.updateSession(session.copy(useInteractionsApi = true))
        deps.chats.send(session.id, "tiga", emptyList()).toList()
        val third = fake.generateRequests.last()
        assertEquals(true, third.useInteractionsApi)
        assertEquals(null, third.previousInteractionId)
        assertEquals("fake-interaction-1", db.sessionDao().getById(session.id)?.interactionId)

        deps.chats.updateSession(session.copy(model = "fake-smart", useInteractionsApi = true))
        assertEquals(null, db.sessionDao().getById(session.id)?.interactionId)
    }


    // Amandemen 0004/D47: simpan CAS templat baru (revisi 0) tersimpan di revisi 1.
    @Test
    fun templateSaveIfUnchanged_newTemplate_savesWithRevision1() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val baru = PromptTemplate(
            id = "t-cas-baru", title = "Baru", category = "Umum",
            systemInstruction = null, userPrompt = "Halo", settings = RunSettings(),
        )
        val result = deps.templates.saveIfUnchanged(baru)
        assertEquals(TemplateSaveResult.Saved(baru.copy(revision = 1L)), result)
        val observed = deps.templates.templates.first().single { it.id == "t-cas-baru" }
        assertEquals(1L, observed.revision)
        assertEquals("Baru", observed.title)
    }

    // Amandemen 0004/D47: revisi basi (observasi sebelum simpan intervening)
    // menghasilkan Conflict dan tidak menimpa perubahan yang lebih baru.
    @Test
    fun templateSaveIfUnchanged_staleRevision_conflictsWithoutOverwriting() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.save(
            PromptTemplate(
                id = "t-cas", title = "Versi Satu", category = "Umum",
                systemInstruction = null, userPrompt = "X", settings = RunSettings(),
            ),
        )
        val observed = deps.templates.templates.first().single { it.id == "t-cas" }
        assertEquals(1L, observed.revision)
        deps.templates.save(observed.copy(title = "Versi Dua intervening"))

        val result = deps.templates.saveIfUnchanged(observed.copy(title = "Timpahan basi"))
        assertEquals(TemplateSaveResult.Conflict, result)
        val after = deps.templates.templates.first().single { it.id == "t-cas" }
        assertEquals("Versi Dua intervening", after.title)
        assertEquals(2L, after.revision)
    }

    // Amandemen 0004/D47: perubahan intervening dengan konten IDENTIK tetap
    // menaikkan revisi — penjaga observasi konten UI tidak bisa
    // mendeteksinya (#245), CAS revisi bisa.
    @Test
    fun templateSaveIfUnchanged_identicalInterveningChange_stillConflictsByRevision() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.save(
            PromptTemplate(
                id = "t-cas-sama", title = "Sama", category = "Umum",
                systemInstruction = null, userPrompt = "X", settings = RunSettings(),
            ),
        )
        val observed = deps.templates.templates.first().single { it.id == "t-cas-sama" }
        deps.templates.save(observed)
        val result = deps.templates.saveIfUnchanged(observed.copy(title = "Sama"))
        assertEquals(TemplateSaveResult.Conflict, result)
        assertEquals(2L, deps.templates.templates.first().single { it.id == "t-cas-sama" }.revision)
    }

    // Amandemen 0004/D47: templat bawaan polos teramati di revisi 0; simpan
    // CAS pertamanya menjadi override revisi 1.
    @Test
    fun templateSaveIfUnchanged_plainBuiltin_savesOverrideWithRevision1() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val observed = deps.templates.templates.first().single { it.id == "builtin-ringkas" }
        assertEquals(0L, observed.revision)
        val result = deps.templates.saveIfUnchanged(observed.copy(title = "Ringkasan Saya"))
        assertEquals(TemplateSaveResult.Saved(observed.copy(title = "Ringkasan Saya", revision = 1L)), result)
        val after = deps.templates.templates.first().single { it.id == "builtin-ringkas" }
        assertEquals("Ringkasan Saya", after.title)
        assertEquals(1L, after.revision)
    }

    // Amandemen 0004/D47: id bawaan yang tertombstone (revisi efektif 1)
    // menolak CAS ber-revisi basi (0), tetapi dapat dibangkitkan oleh CAS
    // yang mengamati revisi tombstone itu.
    @Test
    fun templateSaveIfUnchanged_tombstonedBuiltin_conflictsUntilRevisionObserved() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.delete("builtin-formal")
        val basi = PromptTemplate(
            id = "builtin-formal", title = "Formal versi lama", category = "Menulis",
            systemInstruction = null, userPrompt = "Y", settings = RunSettings(), revision = 0L,
        )
        assertEquals(TemplateSaveResult.Conflict, deps.templates.saveIfUnchanged(basi))
        assertTrue(deps.templates.templates.first().none { it.id == "builtin-formal" })

        val bangkit = deps.templates.saveIfUnchanged(basi.copy(title = "Formal bangkit", revision = 1L))
        assertEquals(TemplateSaveResult.Saved(basi.copy(title = "Formal bangkit", revision = 2L)), bangkit)
        val after = deps.templates.templates.first().single { it.id == "builtin-formal" }
        assertEquals("Formal bangkit", after.title)
        assertEquals(2L, after.revision)
    }

    // Amandemen 0004/D47: dua simpan CAS bersamaan berdasar revisi yang sama —
    // tepat satu yang Saved, yang lain Conflict; tidak ada timpa diam-diam.
    @Test
    fun templateSaveIfUnchanged_concurrentSameRevision_exactlyOneSaved() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.save(
            PromptTemplate(
                id = "t-balapan", title = "Awal", category = "Umum",
                systemInstruction = null, userPrompt = "X", settings = RunSettings(),
            ),
        )
        val observed = deps.templates.templates.first().single { it.id == "t-balapan" }
        val first = async { deps.templates.saveIfUnchanged(observed.copy(title = "Pemenang A")) }
        val second = async { deps.templates.saveIfUnchanged(observed.copy(title = "Pemenang B")) }
        val results = listOf(first.await(), second.await())
        assertEquals(1, results.count { it is TemplateSaveResult.Saved })
        assertEquals(1, results.count { it == TemplateSaveResult.Conflict })
        val winner = results.filterIsInstance<TemplateSaveResult.Saved>().single().template
        val after = deps.templates.templates.first().single { it.id == "t-balapan" }
        assertEquals(winner.title, after.title)
        assertEquals(2L, after.revision)
    }

    // Amandemen 0004/D47: CAS berdasar observasi akun lain tidak bocor —
    // bagi akun aktif baru id itu absen (revisi efektif 0), harapan revisi 1
    // asal adalah Conflict; data akun asal tidak tersentuh.
    @Test
    fun templateSaveIfUnchanged_afterAccountSwitch_conflictsWithoutTouchingOrigin() = runBlocking {
        seedActiveAccount()
        insertAccount("acc-2", "dua@contoh.id", active = false)
        val deps = deps()
        deps.templates.save(
            PromptTemplate(
                id = "t-lintas-akun", title = "Milik akun satu", category = "Umum",
                systemInstruction = null, userPrompt = "X", settings = RunSettings(),
            ),
        )
        val observed = deps.templates.templates.first().single { it.id == "t-lintas-akun" }

        deps.accounts.switchTo("acc-2")
        assertEquals(TemplateSaveResult.Conflict, deps.templates.saveIfUnchanged(observed.copy(title = "Bocor?")))
        assertTrue(deps.templates.templates.first().none { it.id == "t-lintas-akun" })

        deps.accounts.switchTo("acc-1")
        val back = deps.templates.templates.first().single { it.id == "t-lintas-akun" }
        assertEquals("Milik akun satu", back.title)
        assertEquals(1L, back.revision)
    }

    // Amandemen 0004/D47: hapus CAS atas bawaan polos (revisi 0) menulis
    // tombstone revisi 1; pengulangan berdasar revisi 0 lalu Conflict.
    @Test
    fun templateDeleteIfUnchanged_plainBuiltin_tombstonesAtRevision1() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val observed = deps.templates.templates.first().single { it.id == "builtin-belajar" }
        assertEquals(0L, observed.revision)
        assertEquals(TemplateDeleteResult.Deleted, deps.templates.deleteIfUnchanged(observed))
        assertTrue(deps.templates.templates.first().none { it.id == "builtin-belajar" })
        assertEquals(TemplateDeleteResult.Conflict, deps.templates.deleteIfUnchanged(observed))
    }

    // Amandemen 0004/D47: hapus CAS dengan revisi basi Conflict dan templat
    // yang lebih baru tetap utuh.
    @Test
    fun templateDeleteIfUnchanged_staleRevision_conflictsAndKeepsTemplate() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.save(
            PromptTemplate(
                id = "t-hapus-cas", title = "Satu", category = "Umum",
                systemInstruction = null, userPrompt = "X", settings = RunSettings(),
            ),
        )
        val observed = deps.templates.templates.first().single { it.id == "t-hapus-cas" }
        deps.templates.save(observed.copy(title = "Dua intervening"))
        assertEquals(TemplateDeleteResult.Conflict, deps.templates.deleteIfUnchanged(observed))
        val after = deps.templates.templates.first().single { it.id == "t-hapus-cas" }
        assertEquals("Dua intervening", after.title)
        assertEquals(2L, after.revision)
    }

    // Amandemen 0004/D47: hapus CAS atas override bawaan menombstone di
    // revisi override+1; kebangkitan menuntut revisi tombstone itu.
    @Test
    fun templateDeleteIfUnchanged_builtinOverride_tombstonesAboveOverrideRevision() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.save(
            PromptTemplate(
                id = "builtin-koding", title = "Koding Saya", category = "Koding",
                systemInstruction = null, userPrompt = "Z", settings = RunSettings(),
            ),
        )
        val observed = deps.templates.templates.first().single { it.id == "builtin-koding" }
        assertEquals(1L, observed.revision)
        assertEquals(TemplateDeleteResult.Deleted, deps.templates.deleteIfUnchanged(observed))
        assertTrue(deps.templates.templates.first().none { it.id == "builtin-koding" })
        assertEquals(TemplateSaveResult.Conflict, deps.templates.saveIfUnchanged(observed.copy(title = "Coba bangkit")))
        val revived = deps.templates.saveIfUnchanged(observed.copy(title = "Koding pulih", revision = 2L))
        assertEquals(TemplateSaveResult.Saved(observed.copy(title = "Koding pulih", revision = 3L)), revived)
    }

    // D49/Issue #276: templat pengguna yang terhapus meninggalkan tombstone
    // berrevisi (rev 2); CAS berdasar revisi teramati MAUPUN 0 sama-sama
    // Conflict — revisi penghapusan tidak hilang bersama barisnya.
    @Test
    fun templateDeleteIfUnchanged_deletedUserTemplate_conflictsWithTombstoneRevision() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.save(
            PromptTemplate(
                id = "t-sudah-hilang", title = "Hilang", category = "Umum",
                systemInstruction = null, userPrompt = "X", settings = RunSettings(),
            ),
        )
        val observed = deps.templates.templates.first().single { it.id == "t-sudah-hilang" }
        deps.templates.delete("t-sudah-hilang")
        assertEquals(2L, db.templateDao().tombstoneRevisionOf("acc-1", "t-sudah-hilang") ?: -1L)
        assertEquals(TemplateDeleteResult.Conflict, deps.templates.deleteIfUnchanged(observed))
        assertEquals(TemplateDeleteResult.Conflict, deps.templates.deleteIfUnchanged(observed.copy(revision = 0L)))
    }

    // D49/Issue #276 (ABA jalur legacy): hapus lalu buat ulang id yang sama
    // lewat save() lama — revisi naik melewati tombstone (bukan kembali ke
    // 1), sehingga snapshot basi sebelum penghapusan tetap Conflict untuk
    // simpan maupun hapus CAS.
    @Test
    fun templateCas_abaLegacyRecreate_staleSnapshotConflicts() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.save(
            PromptTemplate(
                id = "t-aba", title = "Asli", category = "Umum",
                systemInstruction = null, userPrompt = "X", settings = RunSettings(),
            ),
        )
        val observed = deps.templates.templates.first().single { it.id == "t-aba" }
        assertEquals(1L, observed.revision)
        deps.templates.delete("t-aba")
        deps.templates.save(observed.copy(title = "Pengganti"))
        val recreated = deps.templates.templates.first().single { it.id == "t-aba" }
        assertEquals(3L, recreated.revision)
        assertEquals(TemplateSaveResult.Conflict, deps.templates.saveIfUnchanged(observed.copy(title = "Timpa basi")))
        assertEquals(TemplateDeleteResult.Conflict, deps.templates.deleteIfUnchanged(observed))
        val after = deps.templates.templates.first().single { it.id == "t-aba" }
        assertEquals("Pengganti", after.title)
        assertEquals(3L, after.revision)
    }

    // D49/Issue #276 (ABA jalur CAS): hapus kondisional lalu buat ulang —
    // pembuatan ulang menuntut revisi tombstone; snapshot pra-hapus tidak
    // bisa menimpa maupun menghapus penggantinya.
    @Test
    fun templateCas_abaConditionalRecreate_requiresTombstoneRevision() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.save(
            PromptTemplate(
                id = "t-aba-cam", title = "Asli", category = "Umum",
                systemInstruction = null, userPrompt = "X", settings = RunSettings(),
            ),
        )
        val observed = deps.templates.templates.first().single { it.id == "t-aba-cam" }
        assertEquals(TemplateDeleteResult.Deleted, deps.templates.deleteIfUnchanged(observed))
        assertEquals(
            TemplateSaveResult.Conflict,
            deps.templates.saveIfUnchanged(observed.copy(title = "Pengganti")),
        )
        assertEquals(
            TemplateSaveResult.Conflict,
            deps.templates.saveIfUnchanged(observed.copy(title = "Pengganti", revision = 0L)),
        )
        val saved = deps.templates.saveIfUnchanged(observed.copy(title = "Pengganti", revision = 2L))
        assertEquals(TemplateSaveResult.Saved(observed.copy(title = "Pengganti", revision = 3L)), saved)
        assertEquals(
            TemplateSaveResult.Conflict,
            deps.templates.saveIfUnchanged(observed.copy(title = "Basi")),
        )
        assertEquals(TemplateDeleteResult.Conflict, deps.templates.deleteIfUnchanged(observed))
    }

    // D49/Issue #276: id yang tidak pernah ada adalah Conflict (tidak ada
    // penghapusan yang terjadi) dan tidak menulis tombstone.
    @Test
    fun templateDeleteIfUnchanged_missingId_conflictsWithoutTombstone() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val hantu = PromptTemplate(
            id = "t-tidak-pernah-ada", title = "Hantu", category = "Umum",
            systemInstruction = null, userPrompt = "X", settings = RunSettings(),
        )
        assertEquals(TemplateDeleteResult.Conflict, deps.templates.deleteIfUnchanged(hantu))
        assertTrue(deps.templates.templates.first().none { it.id == "t-tidak-pernah-ada" })
        assertEquals(null, db.templateDao().tombstoneRevisionOf("acc-1", "t-tidak-pernah-ada"))
    }

    // Amandemen 0004/D47: tanpa akun aktif, simpan CAS gagal seperti save()
    // dan hapus CAS melaporkan Conflict (tidak ada yang terhapus).
    @Test
    fun templateCas_noActiveAccount_saveThrowsDeleteConflicts() = runBlocking {
        val deps = deps()
        val contoh = PromptTemplate(
            id = "t-tanpa-akun", title = "X", category = "Umum",
            systemInstruction = null, userPrompt = "X", settings = RunSettings(),
        )
        try {
            deps.templates.saveIfUnchanged(contoh)
            fail("saveIfUnchanged tanpa akun aktif harus gagal seperti save()")
        } catch (e: IllegalStateException) {
            // Diharapkan, konsisten dengan save().
        }
        assertEquals(TemplateDeleteResult.Conflict, deps.templates.deleteIfUnchanged(contoh))
    }

    // Amandemen 0004/D47: batal sebelum simpan CAS tidak menulis apa pun.
    @Test
    fun templateSaveIfUnchanged_preCancelled_throwsAndWritesNothing() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        deps.templates.save(
            PromptTemplate(
                id = "t-batal-cas", title = "Utuh", category = "Umum",
                systemInstruction = null, userPrompt = "X", settings = RunSettings(),
            ),
        )
        val observed = deps.templates.templates.first().single { it.id == "t-batal-cas" }
        val cancelledJob = Job().apply { cancel() }
        try {
            withContext(cancelledJob) { deps.templates.saveIfUnchanged(observed.copy(title = "Harus batal")) }
            fail("saveIfUnchanged pada coroutine yang sudah batal harus gagal")
        } catch (e: CancellationException) {
            // Diharapkan: pembatalan diteruskan apa adanya.
        }
        val after = deps.templates.templates.first().single { it.id == "t-batal-cas" }
        assertEquals("Utuh", after.title)
        assertEquals(1L, after.revision)
    }

    // Amandemen 0004/D47: revisi tersimpan di DB berkas bertahan melintasi
    // penutupan/pembukaan ulang (simulasi kematian proses, #245), dan CAS
    // tetap bekerja terhadap nilai yang dipulihkan itu.
    @Test
    fun templateRevision_survivesDatabaseReopen() = runBlocking {
        val dbFile = java.io.File(context.cacheDir, "template-restart-test.db")
        dbFile.delete()
        java.io.File(dbFile.absolutePath + "-journal").delete()
        java.io.File(dbFile.absolutePath + "-wal").delete()
        var fileDb = Room.databaseBuilder(context, AiStudioDatabase::class.java, dbFile.absolutePath)
            .allowMainThreadQueries()
            .build()
        fileDb.accountDao().upsert(
            AccountEntity(
                id = "acc-1",
                displayName = "satu",
                email = "satu@contoh.id",
                avatarUrl = null,
                driveLinked = true,
                driveScopeMode = "FULL_DRIVE",
                isActive = true,
                createdAtMillis = System.currentTimeMillis(),
            ),
        )
        val deps1 = PlatformFactory.createUiDependencies(context, fake, fileDb, secure)
        deps1.templates.save(
            PromptTemplate(
                id = "t-restart", title = "Sebelum mati", category = "Umum",
                systemInstruction = null, userPrompt = "X", settings = RunSettings(),
            ),
        )
        val before = deps1.templates.templates.first().single { it.id == "t-restart" }
        assertEquals(1L, before.revision)
        fileDb.close()

        fileDb = Room.databaseBuilder(context, AiStudioDatabase::class.java, dbFile.absolutePath)
            .allowMainThreadQueries()
            .build()
        val deps2 = PlatformFactory.createUiDependencies(context, fake, fileDb, secure)
        val after = deps2.templates.templates.first().single { it.id == "t-restart" }
        assertEquals(before, after)
        val saved = deps2.templates.saveIfUnchanged(after.copy(title = "Sesudah bangkit"))
        assertEquals(TemplateSaveResult.Saved(after.copy(title = "Sesudah bangkit", revision = 2L)), saved)
        fileDb.close()
    }


    // Amandemen 0006/D50: token submisi terpersist pada pesan pengguna dan
    // ter-echo di riwayat; pesan model tetap null.
    @Test
    fun chatSendWithToken_persistsTokenOnUserMessage() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val session = deps.chats.createSession("fake-fast")
        deps.chats.send(session.id, "Halo token", emptyList(), "tok-1").toList()
        val history = deps.chats.messages(session.id).first()
        val userMessages = history.filter { it.role == "user" }
        assertEquals(1, userMessages.size)
        assertEquals("tok-1", userMessages.single().clientSubmissionId)
        assertTrue(history.filter { it.role == "model" }.all { it.clientSubmissionId == null })
    }

    // Amandemen 0006/D50: dua kirim identik ber-token berbeda tetap dua
    // pesan pengguna terpisah dengan token masing-masing (korelasi eksak
    // menggantikan heuristik konten #282).
    @Test
    fun chatSendWithToken_overlappingIdenticalSends_keepDistinctTokens() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val session = deps.chats.createSession("fake-fast")
        deps.chats.send(session.id, "Sama persis", emptyList(), "tok-a").toList()
        deps.chats.send(session.id, "Sama persis", emptyList(), "tok-b").toList()
        val tokens = deps.chats.messages(session.id).first()
            .filter { it.role == "user" }
            .map { it.clientSubmissionId }
        assertEquals(listOf("tok-a", "tok-b"), tokens)
    }

    // Amandemen 0006/D50: kirim ulang token yang sama idempoten — tanpa
    // pesan pengguna duplikat, generasi tetap berjalan.
    @Test
    fun chatSendWithToken_retrySameToken_noDuplicateUserMessage() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val session = deps.chats.createSession("fake-fast")
        deps.chats.send(session.id, "Sekali saja", emptyList(), "tok-retry").toList()
        deps.chats.send(session.id, "Sekali saja", emptyList(), "tok-retry").toList()
        val history = deps.chats.messages(session.id).first()
        assertEquals(1, history.count { it.role == "user" && it.clientSubmissionId == "tok-retry" })
        assertEquals(2, history.count { it.role == "model" })
    }

    // Amandemen 0006/D50: pembatalan generasi tidak menghapus token —
    // pesan pengguna terlanjur terpersist sebelum streaming dimulai.
    @Test
    fun chatSendWithToken_cancelledGeneration_tokenSurvivesInHistory() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val session = deps.chats.createSession("fake-slow")
        val sendJob = async { deps.chats.send(session.id, "Halo lambat", emptyList(), "tok-batal").toList() }
        withTimeout(5_000) {
            while (db.messageDao().listForSession(session.id).none { it.isStreaming }) delay(10)
        }
        deps.chats.stop(session.id)
        runCatching { withTimeout(5_000) { sendJob.await() } }
        assertTrue(sendJob.isCancelled)
        val history = deps.chats.messages(session.id).first()
        assertEquals("tok-batal", history.single { it.role == "user" }.clientSubmissionId)
    }

    // Amandemen 0006/D50: token terisolasi per sesi.
    @Test
    fun chatSendWithToken_scopedToSession() = runBlocking {
        seedActiveAccount()
        val deps = deps()
        val first = deps.chats.createSession("fake-fast")
        val second = deps.chats.createSession("fake-fast")
        deps.chats.send(first.id, "Milik sesi satu", emptyList(), "tok-sesi-1").toList()
        assertTrue(deps.chats.messages(first.id).first().any { it.clientSubmissionId == "tok-sesi-1" })
        assertTrue(deps.chats.messages(second.id).first().none { it.clientSubmissionId == "tok-sesi-1" })
    }

    private fun app.aistudio.mobile.platform.data.db.ChatSessionEntity.toDomain() =
        app.aistudio.mobile.contract.ChatSession(
            id = id,
            title = title,
            model = model,
            systemInstruction = systemInstruction,
            settings = settings,
            tools = tools,
            updatedAtMillis = updatedAtMillis,
            driveFileId = driveFileId,
        )
}

/**
 * Provider MediaStore palsu deterministik untuk tes Issue #130: mencatat
 * insert/update/delete dan menyuntikkan kegagalan buka-stream (FNFE →
 * openOutputStream null), tulis (/dev/full → ENOSPC), dan update=0.
 */
private class FakeMediaProviderForTest : ContentProvider() {
    var failOpen: Boolean = false
    var failWrite: Boolean = false
    var updateResult: Int = 1

    val insertedValues = mutableListOf<ContentValues>()
    val updateValues = mutableListOf<ContentValues>()
    val deletedUris = mutableListOf<Uri>()
    private var nextId = 1

    override fun onCreate(): Boolean = true

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        // Salin: pemanggil memakai ulang ContentValues yang sama untuk update.
        insertedValues.add(ContentValues(values ?: ContentValues()))
        return ContentUris.withAppendedId(uri, nextId++.toLong())
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int {
        updateValues.add(ContentValues(values ?: ContentValues()))
        return updateResult
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        deletedUris.add(uri)
        return 1
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor = MatrixCursor(arrayOf(MediaStore.MediaColumns._ID))

    override fun getType(uri: Uri): String? = null

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (failOpen) throw java.io.FileNotFoundException("stream dipaksa null oleh tes")
        return if (failWrite) {
            ParcelFileDescriptor.open(File("/dev/full"), ParcelFileDescriptor.MODE_WRITE_ONLY)
        } else {
            val tmp = File.createTempFile("media-fake", ".bin")
            ParcelFileDescriptor.open(
                tmp,
                ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_WRITE_ONLY,
            )
        }
    }
}
