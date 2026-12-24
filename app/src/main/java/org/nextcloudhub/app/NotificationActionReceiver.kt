package org.nextcloudhub.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Handles notification actions (currently: mark as read via OCS DELETE). */
class NotificationActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_MARK_READ = "org.nextcloudhub.app.action.MARK_AS_READ"
        const val EXTRA_NOTIFICATION_ID = "org.nextcloudhub.app.extra.NOTIFICATION_ID"
        const val EXTRA_NOTIFICATION_INT_ID = "org.nextcloudhub.app.extra.NOTIFICATION_INT_ID"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_MARK_READ) return
        val notificationId = intent.getStringExtra(EXTRA_NOTIFICATION_ID) ?: return
        val intId = intent.getIntExtra(
            EXTRA_NOTIFICATION_INT_ID,
            NotificationPoller.stableId(notificationId)
        )
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                NotificationPoller.markAsRead(appContext, notificationId)
                NotificationPoller.forgetPosted(appContext, notificationId)
                NotificationManagerCompat.from(appContext)
                    .cancel(NotificationPoller.TAG, intId)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
