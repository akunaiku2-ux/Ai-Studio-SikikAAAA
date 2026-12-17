package app.aistudio.mobile.platform.diagnostics

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.CoreGateway
import app.aistudio.mobile.contract.DiagnosticsRepository
import app.aistudio.mobile.platform.chat.ErrorMapping
import app.aistudio.mobile.platform.data.AuthProvider
import app.aistudio.mobile.platform.data.db.AiStudioDatabase
import app.aistudio.mobile.platform.secure.SecureStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Pemeriksaan mandiri untuk layar diagnostik; nilai rahasia tidak pernah ditampilkan. */
class DiagnosticsRepositoryImpl(
    context: Context,
    private val db: AiStudioDatabase,
    private val secureStore: SecureStore,
    private val authProvider: AuthProvider,
    private val core: CoreGateway,
    private val webClientIdProvider: () -> String,
) : DiagnosticsRepository {

    private val appContext: Context = context.applicationContext

    override suspend fun runDiagnostics(): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        val results = mutableListOf<Pair<String, String>>()
        val versionLabel = runCatching {
            val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
            "${info.versionName ?: "?"} (${info.longVersionCode})"
        }.getOrDefault("tidak diketahui")
        results += "Versi aplikasi" to "$versionLabel · Android ${Build.VERSION.SDK_INT}"

        val account = db.accountDao().getActive()
        results += "Akun aktif" to (account?.email ?: "Belum ada akun aktif")

        if (account != null) {
            results += "API Key" to if (secureStore.has(account.id, SecureStore.FIELD_API_KEY)) {
                "Terkonfigurasi (terenkripsi per akun)"
            } else {
                "Belum diatur"
            }
            results += "Drive" to if (account.driveLinked) {
                "Terhubung (scope ${account.driveScopeMode ?: "drive"})"
            } else {
                "Belum terhubung"
            }
            results += "Daftar model" to checkModels(account.id)
        } else {
            results += "API Key" to "Dilewati (belum ada akun)"
            results += "Drive" to "Dilewati (belum ada akun)"
            results += "Daftar model" to "Dilewati (belum ada akun)"
        }

        results += "Google Web Client ID" to if (webClientIdProvider().isBlank()) {
            "Belum dikonfigurasi (lihat README_SETUP_GCP.md)"
        } else {
            "Terkonfigurasi"
        }
        results += "Izin mikrofon" to permissionText(Manifest.permission.RECORD_AUDIO)
        results += "Izin kamera" to permissionText(Manifest.permission.CAMERA)

        val nativeLib = File(appContext.applicationInfo.nativeLibraryDir, "libaistudio_core.so")
        results += "Library native Rust" to if (nativeLib.exists()) {
            "Ditemukan"
        } else {
            "Tidak ditemukan — .so belum terpasang di APK ini (stub Rust / build-rust.sh)"
        }

        val dbFile = appContext.getDatabasePath("aistudio.db")
        results += "Basis data" to if (dbFile.exists()) {
            "Ada (${dbFile.length() / 1024} KB, terisolasi per akun)"
        } else {
            "Belum dibuat"
        }
        results
    }

    private suspend fun checkModels(accountId: String): String {
        if (!secureStore.has(accountId, SecureStore.FIELD_API_KEY)) return "Dilewati (API Key belum diatur)"
        return try {
            val models = core.listModels(authProvider.authFor(accountId))
            if (models.isEmpty()) "Koneksi OK, tetapi daftar model kosong" else "OK — ${models.size} model tersedia"
        } catch (e: CancellationException) {
            throw e
        } catch (e: CoreError) {
            "Gagal: " + ErrorMapping.indonesian(e)
        } catch (e: Exception) {
            "Gagal: " + ErrorMapping.indonesian(e)
        }
    }

    private fun permissionText(permission: String): String =
        if (ContextCompat.checkSelfPermission(appContext, permission) == PackageManager.PERMISSION_GRANTED) {
            "Diberikan"
        } else {
            "Belum diberikan"
        }
}
