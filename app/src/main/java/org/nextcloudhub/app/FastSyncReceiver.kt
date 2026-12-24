package org.nextcloudhub.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Runs a fast foreground-ish sync triggered by AlarmManager and reschedules the next tick. */
class FastSyncReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_FAST_SYNC = "org.nextcloudhub.app.action.FAST_SYNC"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_FAST_SYNC) return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (SecureCredentialStore.load(appContext) != null) {
                    NotificationPoller.sync(appContext)
                    if (HubSettings.from(appContext).syncInterval == SyncInterval.FAST) {
                        NotificationScheduler.scheduleFastAlarm(appContext)
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
