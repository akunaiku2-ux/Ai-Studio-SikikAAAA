package app.aistudio.mobile.platform.auth

import android.app.Activity
import android.content.Context
import android.util.Base64
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.room.withTransaction
import app.aistudio.mobile.contract.Account
import app.aistudio.mobile.contract.AccountRepository
import app.aistudio.mobile.contract.AuthContext
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.CoreGateway
import app.aistudio.mobile.contract.DriveScopeMode
import app.aistudio.mobile.platform.chat.ErrorMapping
import app.aistudio.mobile.platform.data.db.AccountEntity
import app.aistudio.mobile.platform.data.db.AiStudioDatabase
import app.aistudio.mobile.platform.secure.SecureStore
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Akun multi-akun terisolasi per accountId: API Key, token Drive, Room, dan draf
 * tidak pernah dibagi antar akun (semua query Room difilter accountId).
 * Login memakai Credential Manager (One-Tap) tanpa email/password (C.5.1).
 */
class AccountRepositoryImpl(
    context: Context,
    private val db: AiStudioDatabase,
    private val secureStore: SecureStore,
    private val core: CoreGateway,
) : AccountRepository {

    private val appContext: Context = context.applicationContext

    /**
     * Dipasang PlatformFactory (C.5.1 "switchTo mereset seluruh state yang
     * bergantung akun dengan bersih"): membatalkan stream chat aktif dan
     * menutup sesi Live sebelum akun aktif berganti/keluar, agar pekerjaan
     * akun lama tidak terus berjalan (atau menulis) di bawah akun baru.
     * Default no-op untuk perakitan parsial (mis. tes SecureStore saja).
     */
    internal var onAccountStateReset: suspend () -> Unit = {}

    override val accounts: Flow<List<Account>> =
        db.accountDao().observeAll().map { list -> list.map { it.toDomain() } }

    override val active: Flow<Account?> =
        db.accountDao().observeActive().map { it?.toDomain() }

    override suspend fun signIn(hostActivity: Activity): Result<Account> {
        val webClientId = WebClientIdResolver.resolve(secureStore)
        if (webClientId.isBlank()) {
            return Result.failure(IllegalStateException(WebClientIdResolver.NOT_CONFIGURED_MESSAGE))
        }
        return try {
            val manager = CredentialManager.create(appContext)
            val option = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(webClientId)
                .build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(option)
                .build()
            val response = manager.getCredential(hostActivity, request)
            val credential = response.credential
            if (credential !is CustomCredential ||
                credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                return Result.failure(IllegalStateException("Respons login bukan kredensial Google yang dikenal."))
            }
            val googleCredential = GoogleIdTokenCredential.createFrom(credential.data)
            val claims = parseIdTokenClaims(googleCredential.idToken)
            val email = claims.optString("email")
            val subject = claims.optString("sub").ifBlank { email }
            if (subject.isBlank()) {
                return Result.failure(IllegalStateException("Token login Google tidak berisi identitas pengguna."))
            }
            val accountId = "google:$subject"
            val existing = db.accountDao().getById(accountId)
            val entity = AccountEntity(
                id = accountId,
                displayName = claims.optString("name").ifBlank { email },
                email = email,
                avatarUrl = claims.optString("picture").takeIf { it.isNotBlank() },
                driveLinked = existing?.driveLinked ?: false,
                driveScopeMode = existing?.driveScopeMode,
                isActive = true,
                createdAtMillis = existing?.createdAtMillis ?: System.currentTimeMillis(),
            )
            activateAccount(entity)
            Result.success(entity.toDomain())
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialCancellationException) {
            Result.failure(IllegalStateException("Login dibatalkan."))
        } catch (e: GetCredentialProviderConfigurationException) {
            Result.failure(IllegalStateException(WebClientIdResolver.NOT_CONFIGURED_MESSAGE))
        } catch (e: GetCredentialException) {
            Result.failure(IllegalStateException("Login Google belum tersedia di perangkat ini. (${e.message ?: "error"})"))
        } catch (e: Exception) {
            Result.failure(IllegalStateException(e.message ?: "Login Google gagal."))
        }
    }

    override suspend fun switchTo(accountId: String) {
        val entity = db.accountDao().getById(accountId) ?: return
        activateAccount(entity.copy(isActive = true))
    }

    /**
     * Jadikan [entity] akun aktif. Bila akun aktif sebelumnya adalah akun
     * yang berbeda, state berjalan akun lama direset dulu (C.5.1, D25) —
     * dipakai bersama oleh switchTo dan signIn agar kedua jalur peralihan
     * akun berperilaku identik; masuk ulang ke akun yang sama tidak
     * mengganggu stream/sesi yang sedang berjalan atas nama akun itu.
     */
    private suspend fun activateAccount(entity: AccountEntity) {
        if (db.accountDao().getActive()?.id != entity.id) onAccountStateReset()
        // Atomik (Issue #182/D38): pindah flag aktif + tulis baris akun dalam
        // satu transaksi — batal di tengah tidak meninggalkan keadaan tanpa
        // akun aktif yang tak disengaja.
        db.withTransaction {
            db.accountDao().clearActive()
            db.accountDao().upsert(entity)
            currentCoroutineContext().ensureActive()
        }
    }

    override suspend fun signOut(accountId: String) {
        val wasActive = db.accountDao().getById(accountId)?.isActive == true
        // Batalkan & tunggu stream/sesi Live selesai SEBELUM menghapus data,
        // supaya penyimpanan parsial saat pembatalan tidak menghidupkan
        // kembali baris milik akun yang sedang dihapus.
        onAccountStateReset()
        secureStore.clearAccount(accountId)
        // Atomik (Issue #182/D38): seluruh penghapusan data akun dalam satu
        // transaksi — batal/gagal/proses mati di tengah menggugurkan semua
        // (rollback), tidak ada sisa setengah akun yang tertinggal yatim
        // (termasuk pasangan templat+tombstone akun ini). Reset state berjalan
        // dan pembersihan SecureStore tetap di luar transaksi: keduanya bukan
        // penulisan Room dan urutannya disyaratkan di atas.
        db.withTransaction {
            db.sessionDao().deleteForAccount(accountId)
            db.messageDao().deleteForAccount(accountId)
            db.artifactDao().deleteForAccount(accountId)
            db.templateDao().deleteForAccount(accountId)
            db.templateDao().deleteTombstonesForAccount(accountId)
            db.syncDao().deleteForAccount(accountId)
            db.modelDao().deleteForAccount(accountId)
            db.accountDao().deleteById(accountId)
            currentCoroutineContext().ensureActive()
        }
        if (wasActive) {
            val nextId = db.accountDao().firstId()
            if (nextId != null) switchTo(nextId)
        }
    }

    override suspend fun setApiKey(accountId: String, apiKey: String): Result<Unit> {
        val trimmed = apiKey.trim()
        if (trimmed.isBlank()) {
            return Result.failure(IllegalArgumentException("API Key tidak boleh kosong."))
        }
        return try {
            val models = withContext(Dispatchers.IO) {
                core.listModels(AuthContext(apiKey = trimmed))
            }
            if (models.isEmpty()) {
                Result.failure(IllegalStateException("API Key valid tetapi tidak ada model yang tersedia untuk kunci ini."))
            } else {
                secureStore.put(accountId, SecureStore.FIELD_API_KEY, trimmed)
                // Isolasi cepat: cache model akun lain tidak disentuh; model akun ini disegarkan Library/ModelRepository.
                Result.success(Unit)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: CoreError) {
            Result.failure(IllegalStateException(ErrorMapping.indonesian(e)))
        } catch (e: Exception) {
            Result.failure(IllegalStateException(ErrorMapping.indonesian(e)))
        }
    }

    override suspend fun linkDrive(hostActivity: Activity, mode: DriveScopeMode): Result<Unit> {
        val accountId = db.accountDao().getActive()?.id
            ?: return Result.failure(IllegalStateException("Tidak ada akun aktif. Masuk dulu sebelum menghubungkan Drive."))
        return try {
            val token = authorizeDrive(hostActivity, mode)
                ?: return Result.failure(IllegalStateException("Izin Drive dibatalkan atau ditolak."))
            secureStore.put(accountId, SecureStore.FIELD_DRIVE_TOKEN, token)
            val entity = db.accountDao().getById(accountId)
            if (entity != null) {
                db.accountDao().upsert(
                    entity.copy(driveLinked = true, driveScopeMode = mode.name),
                )
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            Result.failure(IllegalStateException(driveErrorMessage(e)))
        } catch (e: Exception) {
            Result.failure(IllegalStateException(ErrorMapping.indonesian(e)))
        }
    }

    /**
     * Penyegaran token Drive tanpa UI untuk alur 401 -> refresh -> coba ulang sekali (C.5.4).
     * AuthorizationClient dapat memakai izin yang sudah diberikan; bila Play services
     * menuntut interaksi pengguna (PendingIntent) fungsi ini gagal anggun (null) dan
     * pemanggil menampilkan pesan "sambungkan ulang Drive" — lihat BLOCKERS.md.
     */
    suspend fun refreshDriveToken(accountId: String): String? {
        val entity = db.accountDao().getById(accountId) ?: return null
        val mode = runCatching { DriveScopeMode.valueOf(entity.driveScopeMode ?: DriveScopeMode.FULL_DRIVE.name) }
            .getOrDefault(DriveScopeMode.FULL_DRIVE)
        return try {
            val result = authorizeDrive(hostActivity = null, mode = mode)
            if (result != null) {
                secureStore.put(accountId, SecureStore.FIELD_DRIVE_TOKEN, result)
            }
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    fun webClientId(): String = WebClientIdResolver.resolve(secureStore)

    private suspend fun authorizeDrive(hostActivity: Activity?, mode: DriveScopeMode): String? {
        val scopeUrl = when (mode) {
            DriveScopeMode.FULL_DRIVE -> "https://www.googleapis.com/auth/drive"
            DriveScopeMode.DRIVE_FILE_ONLY -> "https://www.googleapis.com/auth/drive.file"
        }
        val client = Identity.getAuthorizationClient(appContext)
        val request = com.google.android.gms.auth.api.identity.AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(scopeUrl)))
            .build()
        val result = client.authorize(request).awaitPlayServices()
        val pendingIntent = result.pendingIntent
        val finalResult: AuthorizationResult = if (pendingIntent != null) {
            val activity = hostActivity
                ?: return null // butuh UI; pemanggil menyuruh pengguna menghubungkan ulang
            activity.startIntentSenderForResult(
                pendingIntent.intentSender,
                DriveAuthBridge.REQUEST_CODE,
                null,
                0,
                0,
                0,
            )
            val data = DriveAuthBridge.awaitResult() ?: return null
            client.getAuthorizationResultFromIntent(data)
        } else {
            result
        }
        return finalResult.accessToken?.takeIf { it.isNotBlank() }
    }

    private fun driveErrorMessage(e: ApiException): String = when (e.statusCode) {
        10 -> WebClientIdResolver.NOT_CONFIGURED_MESSAGE
        4 -> "Sesi Google sudah berakhir. Masuk kembali lalu coba hubungkan Drive lagi."
        12501 -> "Izin Drive dibatalkan."
        else -> "Drive belum dapat dihubungkan (${e.statusCode}). Periksa koneksi dan konfigurasi OAuth (README_SETUP_GCP.md)."
    }

    private fun AccountEntity.toDomain(): Account = Account(
        id = id,
        displayName = displayName,
        email = email,
        avatarUrl = avatarUrl,
        hasApiKey = secureStore.has(id, SecureStore.FIELD_API_KEY),
        driveLinked = driveLinked,
        isActive = isActive,
    )

    private fun parseIdTokenClaims(idToken: String): JSONObject {
        val parts = idToken.split(".")
        require(parts.size >= 2) { "Format ID token tidak dikenal." }
        var payload = parts[1].replace('-', '+').replace('_', '/')
        while (payload.length % 4 != 0) payload += "="
        val json = String(Base64.decode(payload, Base64.NO_WRAP), Charsets.UTF_8)
        return JSONObject(json)
    }
}

internal suspend fun <T> Task<T>.awaitPlayServices(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { task ->
        if (!continuation.isActive) return@addOnCompleteListener
        if (task.isSuccessful) {
            @Suppress("UNCHECKED_CAST")
            continuation.resume(task.result as T)
        } else {
            val error = task.exception ?: IllegalStateException("Play Services task gagal tanpa exception.")
            continuation.resumeWithException(error)
        }
    }
}
