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

/** Sinkron Drive berkala lewat WorkManager (C.5.6). Bekerja hanya dengan jaringan. */
class SyncWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return try {
            val core = RustCoreFactory.create(applicationContext)
            val deps = PlatformFactory.createUiDependencies(applicationContext, core)
            deps.library.sync()
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.retry()
        }
    }
}

object SyncScheduler {
    private const val UNIQUE_WORK_NAME = "drive-library-sync"

    fun enqueuePeriodicSync(context: Context) {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.DAYS)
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
