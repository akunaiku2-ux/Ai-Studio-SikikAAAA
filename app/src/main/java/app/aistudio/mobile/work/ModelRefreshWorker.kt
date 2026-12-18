package app.aistudio.mobile.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.aistudio.mobile.platform.PlatformFactory
import app.aistudio.mobile.rustbridge.RustCoreFactory
import java.util.concurrent.TimeUnit

/**
 * Refresh berkala cache model akun aktif (C.5.5) lewat WorkManager.
 * Tanpa akun aktif refresh() kembali segera; hanya berjalan dengan jaringan.
 */
class ModelRefreshWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return try {
            val core = RustCoreFactory.create(applicationContext)
            val deps = PlatformFactory.createUiDependencies(applicationContext, core)
            deps.models.refresh()
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.retry()
        }
    }
}

object ModelRefreshScheduler {
    private const val UNIQUE_WORK_NAME = "model-catalog-refresh"

    fun enqueuePeriodicModelRefresh(context: Context) {
        val request = PeriodicWorkRequestBuilder<ModelRefreshWorker>(1, TimeUnit.DAYS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(UNIQUE_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}
