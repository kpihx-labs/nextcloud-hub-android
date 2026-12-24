package org.nextcloudhub.app

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.net.URLEncoder

sealed interface SyncResult {
    data class Success(val fetched: Int, val posted: Int) : SyncResult
    data object NotConnected : SyncResult
    data class Error(val detail: String) : SyncResult
}

/**
 * Native Nextcloud notification engine: fetches OCS notifications, maps them to
 * app-owned Android notification channels and posts them from this package.
 */
object NotificationPoller {
    const val TAG = "org.nextcloudhub.app.notification"
    private const val PREFS_NAME = "hub_notifications"
    private const val KEY_LAST_SEEN = "last_seen_notification_id"
    private const val KEY_POSTED_IDS = "posted_notification_ids"

    fun createChannels(context: Context) {
        val manager = NotificationManagerCompat.from(context)
        val channels = listOf(
            NotificationCompatChannel(
                id = NotificationChannels.MAIL,
                name = context.getString(R.string.channel_mail),
                description = context.getString(R.string.channel_mail_desc),
                importance = NotificationManagerCompat.IMPORTANCE_HIGH
            ),
            NotificationCompatChannel(
                id = NotificationChannels.CALENDAR,
                name = context.getString(R.string.channel_calendar),
                description = context.getString(R.string.channel_calendar_desc),
                importance = NotificationManagerCompat.IMPORTANCE_HIGH
            ),
            NotificationCompatChannel(
                id = NotificationChannels.TALK,
                name = context.getString(R.string.channel_talk),
                description = context.getString(R.string.channel_talk_desc),
                importance = NotificationManagerCompat.IMPORTANCE_HIGH
            ),
            NotificationCompatChannel(
                id = NotificationChannels.GENERAL,
                name = context.getString(R.string.channel_general),
                description = context.getString(R.string.channel_general_desc),
                importance = NotificationManagerCompat.IMPORTANCE_DEFAULT
            )
        ).map { channel ->
            androidx.core.app.NotificationChannelCompat.Builder(channel.id, channel.importance)
                .setName(channel.name)
                .setDescription(channel.description)
                .build()
        }
        manager.createNotificationChannelsCompat(channels)
    }

    @Synchronized
    fun sync(context: Context): SyncResult {
        val appContext = context.applicationContext
        val credentials = SecureCredentialStore.load(appContext)
            ?: return SyncResult.NotConnected
        val origin = UrlRules.normalizeOrigin(credentials.origin)
            ?: return SyncResult.Error("invalid_origin")
        createChannels(appContext)

        val response = try {
            Http.get(
                UrlRules.notificationsUrl(origin),
                AccountAuthManager.ocsHeaders(credentials.loginName, credentials.appPassword)
            )
        } catch (e: Exception) {
            return SyncResult.Error(e.message ?: e.javaClass.simpleName)
        }
        if (response.code !in 200..299) {
            return SyncResult.Error("HTTP ${response.code}")
        }

        val notifications = NotificationParser.parseOcsList(response.body)
        val prefs = prefs(appContext)
        val lastSeen = prefs.getLong(KEY_LAST_SEEN, -1L)
        val maxId = notifications.maxOfOrNull { it.sortId() } ?: 0L

        // First successful sync establishes a baseline so old notifications are not replayed.
        if (lastSeen < 0L) {
            prefs.edit().putLong(KEY_LAST_SEEN, maxId).apply()
            return SyncResult.Success(fetched = notifications.size, posted = 0)
        }

        val wasPosted = mutableSetOf<String>()
        var posted = 0
        val unseen = notifications
            .filter { it.sortId() > lastSeen }
            .sortedBy { it.sortId() }
        for (notification in unseen) {
            if (postNotification(appContext, origin, notification)) {
                posted++
                wasPosted.add(notification.id)
            }
        }

        if (maxId > lastSeen) {
            prefs.edit().putLong(KEY_LAST_SEEN, maxId).apply()
        }

        // Dismiss notifications that no longer exist on the server (read elsewhere / deleted).
        val fetchedIds = notifications.map { it.id }.toSet()
        val tracked = (prefs.getStringSet(KEY_POSTED_IDS, emptySet()) ?: emptySet())
            .toMutableSet()
        tracked.addAll(wasPosted)
        val stale = tracked.filter { it !in fetchedIds }
        if (stale.isNotEmpty()) {
            val manager = NotificationManagerCompat.from(appContext)
            stale.forEach { id ->
                manager.cancel(TAG, stableId(id))
                tracked.remove(id)
            }
        }
        prefs.edit().putStringSet(KEY_POSTED_IDS, tracked.toSet()).apply()

        return SyncResult.Success(fetched = notifications.size, posted = posted)
    }

    fun postNotification(context: Context, origin: String, notification: OcsNotification): Boolean {
        if (!canPostNotifications(context)) return false
        val channelId = NotificationParser.channelFor(notification.app)
        val deepLink = NotificationParser.resolveDeepLink(origin, notification.app, notification.link)
        val notificationId = stableId(notification.id)

        val contentIntent = Intent(context, HubWebViewActivity::class.java).apply {
            putExtra(HubSettings.EXTRA_START_URL, deepLink)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val markReadIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_MARK_READ
            putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_ID, notification.id)
            putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_INT_ID, notificationId)
        }
        val markReadPendingIntent = PendingIntent.getBroadcast(
            context,
            notificationId + 1,
            markReadIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = notification.subject.ifBlank { notification.app.ifBlank { "Nextcloud Hub" } }
        val body = notification.message.ifBlank { notification.subject }

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification_small)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(contentPendingIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setColor(ContextCompat.getColor(context, R.color.colorPrimary))
            .setPriority(
                if (channelId == NotificationChannels.GENERAL) NotificationCompat.PRIORITY_DEFAULT
                else NotificationCompat.PRIORITY_HIGH
            )
            .setCategory(
                when (channelId) {
                    NotificationChannels.MAIL -> NotificationCompat.CATEGORY_EMAIL
                    NotificationChannels.CALENDAR -> NotificationCompat.CATEGORY_EVENT
                    NotificationChannels.TALK -> NotificationCompat.CATEGORY_MESSAGE
                    else -> NotificationCompat.CATEGORY_STATUS
                }
            )
            .setWhen(notification.timestampMillis ?: System.currentTimeMillis())
            .setShowWhen(true)
            .setGroup("nc_alerts")
            .addAction(
                R.drawable.ic_notification_small,
                context.getString(R.string.action_mark_as_read),
                markReadPendingIntent
            )

        return runCatching {
            NotificationManagerCompat.from(context).notify(TAG, notificationId, builder.build())
            true
        }.getOrDefault(false)
    }

    fun postTestNotification(context: Context): Boolean {
        val appContext = context.applicationContext
        createChannels(appContext)
        if (!canPostNotifications(appContext)) return false
        val target = HubSettings.from(appContext).startUrl()
        val contentIntent = if (target != null) {
            Intent(appContext, HubWebViewActivity::class.java).apply {
                putExtra(HubSettings.EXTRA_START_URL, target)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            }
        } else {
            Intent(appContext, SetupActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            stableId("test"),
            contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val message = appContext.getString(R.string.test_notification_body)
        val notification = NotificationCompat.Builder(appContext, NotificationChannels.GENERAL)
            .setSmallIcon(R.drawable.ic_notification_small)
            .setContentTitle(appContext.getString(R.string.test_notification_title))
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setColor(ContextCompat.getColor(appContext, R.color.colorPrimary))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        return runCatching {
            NotificationManagerCompat.from(appContext).notify(TAG, stableId("test"), notification)
            true
        }.getOrDefault(false)
    }

    fun markAsRead(context: Context, notificationId: String): Boolean {
        val appContext = context.applicationContext
        val credentials = SecureCredentialStore.load(appContext) ?: return false
        val origin = UrlRules.normalizeOrigin(credentials.origin) ?: return false
        val encoded = runCatching { URLEncoder.encode(notificationId, "UTF-8") }
            .getOrDefault(notificationId)
        val url = UrlRules.notificationReadUrl(origin, encoded)
        return try {
            val response = Http.delete(
                url,
                AccountAuthManager.ocsHeaders(credentials.loginName, credentials.appPassword)
            )
            response.code in 200..299
        } catch (_: Exception) {
            false
        }
    }

    fun forgetPosted(context: Context, notificationId: String) {
        val prefs = prefs(context.applicationContext)
        val tracked = (prefs.getStringSet(KEY_POSTED_IDS, emptySet()) ?: emptySet())
            .toMutableSet()
        if (tracked.remove(notificationId)) {
            prefs.edit().putStringSet(KEY_POSTED_IDS, tracked.toSet()).apply()
        }
    }

    fun resetTracking(context: Context) {
        prefs(context.applicationContext).edit()
            .remove(KEY_LAST_SEEN)
            .remove(KEY_POSTED_IDS)
            .apply()
    }

    fun clearAll(context: Context) {
        val appContext = context.applicationContext
        runCatching { NotificationManagerCompat.from(appContext).cancelAll() }
        resetTracking(appContext)
    }

    fun stableId(notificationId: String): Int =
        (notificationId.toLongOrNull()?.let { it and 0x7FFFFFFF }
            ?: (notificationId.hashCode().toLong() and 0x7FFFFFFF)).toInt()

    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private data class NotificationCompatChannel(
        val id: String,
        val name: String,
        val description: String,
        val importance: Int
    )
}
