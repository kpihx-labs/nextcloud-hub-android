package org.nextcloudhub.app

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.ConnectivityManager.NetworkCallback
import android.net.Network
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Silent foreground service holding the official notify_push WebSocket connection
 * for sub-second native notification delivery. Falls back gracefully to periodic
 * WorkManager polling when the server does not advertise notify_push.
 */
class RealtimePushService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var client: RealtimePushClient? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate() {
        super.onCreate()
        createConnectionChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutdown()
            return START_NOT_STICKY
        }
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        val promoted = ForegroundServiceGuard.runStartForeground(
            promote = {
                ServiceCompat.startForeground(
                    this,
                    FOREGROUND_NOTIFICATION_ID,
                    foregroundNotification(),
                    fgsType
                )
            },
            onRejected = {
                NotificationScheduler.scheduleFastAlarm(this)
                setPushActive(false)
                stopSelf()
            }
        )
        if (!promoted) {
            return START_NOT_STICKY
        }
        serviceScope.launch {
            val credentials = SecureCredentialStore.load(this@RealtimePushService)
            if (credentials == null ||
                HubSettings.from(this@RealtimePushService).syncInterval != SyncInterval.REALTIME
            ) {
                shutdown()
                return@launch
            }
            val endpoint = RealtimePushParser.discoverWebsocketEndpoint(
                originInput = credentials.origin,
                loginName = credentials.loginName,
                appPassword = credentials.appPassword
            )
            if (endpoint == null) {
                // Server does not advertise notify_push; periodic WorkManager polling remains active.
                shutdown()
                return@launch
            }
            registerNetworkCallback()
            client = RealtimePushClient(
                endpoint = endpoint,
                loginName = credentials.loginName,
                appPassword = credentials.appPassword,
                scope = serviceScope,
                onAuthenticated = {
                    setPushActive(true)
                    syncNotifications()
                },
                onNotification = { syncNotifications() },
                onConnectionChange = { connected ->
                    if (!connected) setPushActive(false)
                }
            ).also { it.start() }
        }
        return START_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        NotificationScheduler.scheduleFastAlarm(this)
        shutdown()
    }

    override fun onDestroy() {
        client?.stop()
        client = null
        unregisterNetworkCallback()
        setPushActive(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun syncNotifications() {
        serviceScope.launch(Dispatchers.IO) {
            NotificationPoller.sync(this@RealtimePushService)
        }
    }

    private fun shutdown() {
        client?.stop()
        client = null
        unregisterNetworkCallback()
        setPushActive(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createConnectionChannel() {
        val channel = NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_MIN)
            .setName(getString(R.string.channel_connection))
            .setDescription(getString(R.string.channel_connection_desc))
            .setShowBadge(false)
            .build()
        NotificationManagerCompat.from(this).createNotificationChannelsCompat(listOf(channel))
    }

    private fun foregroundNotification(): Notification {
        val intent = Intent(this, SetupActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = getString(R.string.push_foreground_title)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_small)
            .setContentTitle(title)
            .setContentText(title)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setOngoing(true)
            .setSilent(true)
            .setGroup("nc_connection_status")
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun registerNetworkCallback() {
        unregisterNetworkCallback()
        val connectivity = getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                client?.reconnectNow()
            }
        }
        runCatching { connectivity.registerDefaultNetworkCallback(callback) }
        networkCallback = callback
    }

    private fun unregisterNetworkCallback() {
        val callback = networkCallback ?: return
        networkCallback = null
        val connectivity = getSystemService(ConnectivityManager::class.java) ?: return
        runCatching { connectivity.unregisterNetworkCallback(callback) }
    }

    private fun setPushActive(active: Boolean) {
        if (isPushActive == active) return
        isPushActive = active
        sendBroadcast(
            Intent(ACTION_PUSH_STATUS)
                .setPackage(packageName)
                .putExtra(EXTRA_PUSH_ACTIVE, active)
        )
    }

    companion object {
        const val CHANNEL_ID = "nc_connection"
        const val FOREGROUND_NOTIFICATION_ID = 42042
        const val ACTION_START = "org.nextcloudhub.app.action.PUSH_START"
        const val ACTION_STOP = "org.nextcloudhub.app.action.PUSH_STOP"
        const val ACTION_PUSH_STATUS = "org.nextcloudhub.app.action.PUSH_STATUS"
        const val EXTRA_PUSH_ACTIVE = "org.nextcloudhub.app.extra.PUSH_ACTIVE"

        @Volatile
        var isPushActive: Boolean = false
            private set

        fun start(context: Context) {
            val appContext = context.applicationContext
            runCatching {
                ContextCompat.startForegroundService(
                    appContext,
                    Intent(appContext, RealtimePushService::class.java).setAction(ACTION_START)
                )
            }
        }

        fun stop(context: Context) {
            val appContext = context.applicationContext
            runCatching {
                appContext.stopService(Intent(appContext, RealtimePushService::class.java))
            }
        }
    }
}
