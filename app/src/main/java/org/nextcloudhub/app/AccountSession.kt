package org.nextcloudhub.app

import android.content.Context
import androidx.core.app.NotificationManagerCompat

/** Connects, persists and schedules a Nextcloud account. */
object AccountSession {
    fun connect(context: Context, credentials: AccountCredentials): Boolean {
        val appContext = context.applicationContext
        val origin = UrlRules.normalizeOrigin(credentials.origin) ?: return false
        if (credentials.loginName.isBlank() || credentials.appPassword.isBlank()) return false
        val stored = AccountCredentials(
            origin = origin,
            loginName = credentials.loginName.trim(),
            appPassword = credentials.appPassword,
            server = credentials.server
        )
        if (!SecureCredentialStore.save(appContext, stored)) return false
        NotificationPoller.resetTracking(appContext)
        NotificationPoller.createChannels(appContext)
        NotificationScheduler.schedule(appContext)
        NotificationScheduler.scheduleOneShot(appContext)
        return true
    }

    fun disconnect(context: Context) {
        val appContext = context.applicationContext
        SecureCredentialStore.clear(appContext)
        NotificationPoller.clearAll(appContext)
        NotificationScheduler.cancelAll(appContext)
    }

    fun current(context: Context): AccountCredentials? = SecureCredentialStore.load(context)

    fun cancelAllNotifications(context: Context) {
        runCatching { NotificationManagerCompat.from(context.applicationContext).cancelAll() }
    }
}
