package org.nextcloudhub.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** Schedules periodic WorkManager sync plus optional fast AlarmManager sync. */
object NotificationScheduler {
    private const val UNIQUE_PERIODIC = "nc_periodic_notifications"
    private const val UNIQUE_ONESHOT = "nc_oneshot_notifications"
    private const val ALARM_REQUEST_CODE = 4201
    const val FAST_INTERVAL_MILLIS = 60_000L

    fun schedule(context: Context) {
        val appContext = context.applicationContext
        if (SecureCredentialStore.load(appContext) == null) {
            cancelAll(appContext)
            return
        }
        val settings = HubSettings.from(appContext)
        when (settings.syncInterval) {
            SyncInterval.REALTIME -> {
                cancelFastAlarm(appContext)
                RealtimePushService.start(appContext)
            }
            SyncInterval.FAST -> {
                scheduleFastAlarm(appContext)
                RealtimePushService.stop(appContext)
            }
            SyncInterval.STANDARD, SyncInterval.OFF -> {
                cancelFastAlarm(appContext)
                RealtimePushService.stop(appContext)
            }
        }
        // 15-minute WorkManager safety net stays active alongside instant push.
        if (settings.syncInterval == SyncInterval.OFF) {
            WorkManager.getInstance(appContext).cancelUniqueWork(UNIQUE_PERIODIC)
        } else {
            val periodic = PeriodicWorkRequestBuilder<NotificationSyncWorker>(15, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(appContext).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC,
                ExistingPeriodicWorkPolicy.UPDATE,
                periodic
            )
        }
    }

    fun scheduleOneShot(context: Context) {
        val appContext = context.applicationContext
        if (SecureCredentialStore.load(appContext) == null) return
        val request = OneTimeWorkRequestBuilder<NotificationSyncWorker>().build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(
            UNIQUE_ONESHOT,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun scheduleFastAlarm(context: Context) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return
        val pendingIntent = fastAlarmPendingIntent(appContext)
        val triggerAt = System.currentTimeMillis() + FAST_INTERVAL_MILLIS
        runCatching {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAt,
                pendingIntent
            )
        }
    }

    fun cancelFastAlarm(context: Context) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return
        alarmManager.cancel(fastAlarmPendingIntent(appContext))
    }

    fun cancelAll(context: Context) {
        val appContext = context.applicationContext
        WorkManager.getInstance(appContext).cancelUniqueWork(UNIQUE_PERIODIC)
        WorkManager.getInstance(appContext).cancelUniqueWork(UNIQUE_ONESHOT)
        cancelFastAlarm(appContext)
        RealtimePushService.stop(appContext)
    }

    private fun fastAlarmPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, FastSyncReceiver::class.java).apply {
            action = FastSyncReceiver.ACTION_FAST_SYNC
        }
        return PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
