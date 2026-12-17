package app.aistudio.mobile.platform.data

import app.aistudio.mobile.contract.AuthContext
import app.aistudio.mobile.platform.data.db.AiStudioDatabase
import app.aistudio.mobile.platform.secure.SecureStore

/** Satu-satunya tempat AuthContext rakitan dari penyimpanan terenkripsi per akun. */
class AuthProvider(
    private val db: AiStudioDatabase,
    private val secureStore: SecureStore,
) {
    suspend fun activeAccountId(): String? = db.accountDao().getActive()?.id

    suspend fun authFor(accountId: String): AuthContext = AuthContext(
        apiKey = secureStore.get(accountId, SecureStore.FIELD_API_KEY),
        driveAccessToken = secureStore.get(accountId, SecureStore.FIELD_DRIVE_TOKEN),
    )

    suspend fun activeAuth(): AuthContext? =
        activeAccountId()?.let { authFor(it) }
}
