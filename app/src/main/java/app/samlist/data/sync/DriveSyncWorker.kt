package app.samlist.data.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.samlist.SamlistApplication
import app.samlist.data.remote.DriveApiException
import app.samlist.util.quietly
import app.samlist.widget.SamlistWidgetProvider
import java.util.concurrent.TimeUnit

class DriveSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? SamlistApplication ?: return Result.failure()
        if (!app.driveSyncGateway.isConnected) {
            // No cloud: only lists shared by link (a guest's joined lists) need refreshing
            quietly { app.noteRepository.syncAllShareLinks() }
            SamlistWidgetProvider.requestRefresh(applicationContext)
            return Result.success()
        }

        val result = app.driveSyncGateway.syncAll()
        if (result.isSuccess) {
            // Share links: device-synced records + relay snapshots (previously only on manual sync)
            quietly {
                app.noteRepository.syncShareLinkRecords()
                app.noteRepository.syncAllShareLinks()
            }
        }
        return result.fold(
            onSuccess = {
                SamlistWidgetProvider.requestRefresh(applicationContext)
                Result.success()
            },
            onFailure = { err ->
                val isAuthOrPermError = err is DriveApiException && (err.statusCode == 401 || err.isPermissionDenied)
                val isMissingToken = err is IllegalStateException
                if (isAuthOrPermError || isMissingToken || runAttemptCount >= 4) {
                    Result.failure()
                } else {
                    Result.retry()
                }
            }
        )
    }
}

object DriveSyncScheduler {
    private const val PERIODIC_WORK_NAME = "samlist_drive_periodic_sync"
    private const val IMMEDIATE_WORK_NAME = "samlist_drive_immediate_sync"

    private val connectedConstraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    fun schedulePeriodicSync(context: Context) {
        val request = PeriodicWorkRequestBuilder<DriveSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(connectedConstraints)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun triggerImmediateSync(context: Context) {
        val request = OneTimeWorkRequestBuilder<DriveSyncWorker>()
            .setConstraints(connectedConstraints)
            .build()

        // APPEND_OR_REPLACE queues a follow-up sync instead of cancelling an in-flight upload mid-POST
        WorkManager.getInstance(context).enqueueUniqueWork(
            IMMEDIATE_WORK_NAME,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request
        )
    }

    fun cancelAll(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK_NAME)
        WorkManager.getInstance(context).cancelUniqueWork(IMMEDIATE_WORK_NAME)
    }
}
