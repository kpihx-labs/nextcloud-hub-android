package org.nextcloudhub.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restores notification scheduling after device reboot or app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON" -> {
                val appContext = context.applicationContext
                if (SecureCredentialStore.load(appContext) != null) {
                    NotificationScheduler.schedule(appContext)
                    NotificationScheduler.scheduleOneShot(appContext)
                    if (HubSettings.from(appContext).syncInterval == SyncInterval.REALTIME) {
                        RealtimePushService.start(appContext)
                    }
                }
            }
        }
    }
}
