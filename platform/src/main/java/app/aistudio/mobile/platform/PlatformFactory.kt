package app.aistudio.mobile.platform

import android.content.Context
import androidx.room.Room
import app.aistudio.mobile.contract.ArtifactRepository
import app.aistudio.mobile.contract.AccountRepository
import app.aistudio.mobile.contract.ChatRepository
import app.aistudio.mobile.contract.CoreGateway
import app.aistudio.mobile.contract.DiagnosticsRepository
import app.aistudio.mobile.contract.LibraryRepository
import app.aistudio.mobile.contract.LiveRepository
import app.aistudio.mobile.contract.MarkdownService
import app.aistudio.mobile.contract.MediaRepository
import app.aistudio.mobile.contract.ModelRepository
import app.aistudio.mobile.contract.PreferencesRepository
import app.aistudio.mobile.contract.TemplateRepository
import app.aistudio.mobile.contract.UiDependencies
import app.aistudio.mobile.platform.artifact.ArtifactRepositoryImpl
import app.aistudio.mobile.platform.auth.AccountRepositoryImpl
import app.aistudio.mobile.platform.auth.WebClientIdResolver
import app.aistudio.mobile.platform.chat.ChatRepositoryImpl
import app.aistudio.mobile.platform.data.AuthProvider
import app.aistudio.mobile.platform.data.ModelRepositoryImpl
import app.aistudio.mobile.platform.data.PreferencesRepositoryImpl
import app.aistudio.mobile.platform.data.TemplateRepositoryImpl
import app.aistudio.mobile.platform.data.db.AiStudioDatabase
import app.aistudio.mobile.platform.data.db.Migrations
import app.aistudio.mobile.platform.diagnostics.DiagnosticsRepositoryImpl
import app.aistudio.mobile.platform.library.LibraryRepositoryImpl
import app.aistudio.mobile.platform.live.LiveRepositoryImpl
import app.aistudio.mobile.platform.markdown.MarkdownServiceImpl
import app.aistudio.mobile.platform.media.MediaRepositoryImpl
import app.aistudio.mobile.platform.secure.SecureStore

/**
 * Perakit titik masuk tetap Treaty B.5: `PlatformFactory.createUiDependencies(context, core)`.
 * MainActivity (:app) memakai factory ini; UI tidak pernah melihat Hilt.
 */
object PlatformFactory {

    fun createUiDependencies(context: Context, core: CoreGateway): UiDependencies {
        val appContext = context.applicationContext
        val db = Room.databaseBuilder(appContext, AiStudioDatabase::class.java, "aistudio.db")
            .addMigrations(*Migrations.ALL)
            .build()
        return createUiDependencies(context, core, db, SecureStore(appContext))
    }

    fun createUiDependencies(
        context: Context,
        core: CoreGateway,
        db: AiStudioDatabase,
    ): UiDependencies = createUiDependencies(context, core, db, SecureStore(context.applicationContext))

    internal fun createUiDependencies(
        context: Context,
        core: CoreGateway,
        db: AiStudioDatabase,
        secureStore: SecureStore,
    ): UiDependencies {
        val appContext = context.applicationContext
        val authProvider = AuthProvider(db, secureStore)
        val accounts = AccountRepositoryImpl(appContext, db, secureStore, core)
        val library = LibraryRepositoryImpl(
            db = db,
            core = core,
            authProvider = authProvider,
            driveTokenRefresher = { accountId -> accounts.refreshDriveToken(accountId) },
        )
        val chats = ChatRepositoryImpl(db, core, authProvider)
        val live = LiveRepositoryImpl(appContext, core, authProvider)
        // C.5.1: berganti/keluar akun membatalkan stream chat aktif dan
        // menutup sesi Live akun lama sebelum state akun lain disentuh —
        // isolasi total, bukan hanya pemisahan baris Room per accountId.
        accounts.onAccountStateReset = {
            chats.cancelAllActiveStreams()
            live.closeSession()
        }
        return PlatformUiDependencies(
            accounts = accounts,
            preferences = PreferencesRepositoryImpl(appContext),
            chats = chats,
            models = ModelRepositoryImpl(db, core, authProvider),
            library = library,
            templates = TemplateRepositoryImpl(db, authProvider),
            live = live,
            media = MediaRepositoryImpl(appContext, core, authProvider),
            artifacts = ArtifactRepositoryImpl(appContext, db, authProvider),
            diagnostics = DiagnosticsRepositoryImpl(
                context = appContext,
                db = db,
                secureStore = secureStore,
                authProvider = authProvider,
                core = core,
                webClientIdProvider = { WebClientIdResolver.resolve(secureStore) },
            ),
            markdown = MarkdownServiceImpl(core),
        )
    }

    /**
     * Fallback onboarding untuk GOOGLE_WEB_CLIENT_ID (C.2.3): disimpan terenkripsi
     * dan dibaca sebelum BuildConfig. Dipanggil layar onboarding UI bila perlu;
     * jalur normal adalah local.properties -> BuildConfig aplikasi.
     */
    fun setOnboardingWebClientId(context: Context, webClientId: String?) {
        val trimmed = webClientId?.trim()?.takeIf { it.isNotEmpty() }
        SecureStore(context.applicationContext)
            .putOnboarding(SecureStore.FIELD_WEB_CLIENT_ID, trimmed)
    }
}

private class PlatformUiDependencies(
    override val accounts: AccountRepository,
    override val preferences: PreferencesRepository,
    override val chats: ChatRepository,
    override val models: ModelRepository,
    override val library: LibraryRepository,
    override val templates: TemplateRepository,
    override val live: LiveRepository,
    override val media: MediaRepository,
    override val artifacts: ArtifactRepository,
    override val diagnostics: DiagnosticsRepository,
    override val markdown: MarkdownService,
) : UiDependencies
