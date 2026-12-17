package app.aistudio.mobile.platform.auth

import android.content.Intent
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Jembatan hasil AuthorizationClient (Drive) ke coroutine.
 * AuthorizationClient mengembalikan PendingIntent yang harus diluncurkan Activity;
 * MainActivity meneruskan onActivityResult ke [handleResult]. Tanpa jembatan ini
 * token Drive tidak mungkin diminta dari lapisan repository tanpa Activity khusus.
 */
object DriveAuthBridge {
    const val REQUEST_CODE = 4211

    private var pending: kotlin.coroutines.Continuation<Intent?>? = null

    suspend fun awaitResult(): Intent? = suspendCancellableCoroutine { continuation ->
        synchronized(this) {
            pending?.resume(null)
            pending = continuation
        }
        continuation.invokeOnCancellation {
            synchronized(this) {
                if (pending === continuation) pending = null
            }
        }
    }

    /** Dipanggil MainActivity dari onActivityResult. Mengembalikan true bila kode cocok. */
    fun handleResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQUEST_CODE) return false
        val continuation = synchronized(this) {
            val current = pending
            pending = null
            current
        } ?: return true
        continuation.resume(if (resultCode == android.app.Activity.RESULT_OK) data else null)
        return true
    }
}
