package org.nextcloudhub.app

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/** Background notification sync executed by WorkManager (periodic fallback and one-shot). */
class NotificationSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        if (SecureCredentialStore.load(context) == null) {
            return Result.success()
        }
        return when (NotificationPoller.sync(context)) {
            is SyncResult.Success -> Result.success()
            is SyncResult.NotConnected -> Result.success()
            is SyncResult.Error -> Result.retry()
        }
    }
}
