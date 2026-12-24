package org.nextcloudhub.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/**
 * Pure OkHttp WebSocket client implementing the official Nextcloud notify_push handshake:
 *   frame 1 = login name, frame 2 = app password, server replies "authenticated",
 *   then sends "notify_notification" whenever notifications change.
 * No Android framework types are referenced here.
 */
class RealtimePushClient(
    private val endpoint: String,
    private val loginName: String,
    private val appPassword: String,
    private val scope: CoroutineScope,
    private val onAuthenticated: () -> Unit = {},
    private val onNotification: () -> Unit = {},
    private val onConnectionChange: (connected: Boolean) -> Unit = {}
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .pingInterval(30, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var stopped = false

    private var reconnectJob: Job? = null
    private var attempt = 0

    fun start() {
        stopped = false
        connect()
    }

    /** Called by ConnectivityManager when the network returns: reconnect without waiting. */
    fun reconnectNow() {
        if (stopped) return
        synchronized(this) {
            if (stopped) return
            reconnectJob?.cancel()
            reconnectJob = null
            attempt = 0
        }
        connect()
    }

    fun stop() {
        stopped = true
        synchronized(this) {
            reconnectJob?.cancel()
            reconnectJob = null
        }
        val socket = webSocket
        webSocket = null
        socket?.close(1000, "client_stopped")
        onConnectionChange(false)
    }

    private fun connect() {
        if (stopped) return
        synchronized(this) {
            if (stopped) return
            val request = Request.Builder().url(endpoint).build()
            webSocket = client.newWebSocket(request, Listener())
        }
    }

    private fun scheduleReconnect() {
        if (stopped) return
        synchronized(this) {
            if (stopped || reconnectJob?.isActive == true) return
            val delayMillis = RealtimePushParser.reconnectDelayMillis(attempt)
            attempt = (attempt + 1).coerceAtMost(5)
            reconnectJob = scope.launch {
                delay(delayMillis)
                if (!stopped) connect()
            }
        }
    }

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (stopped || this@RealtimePushClient.webSocket !== webSocket) return
            synchronized(this@RealtimePushClient) { attempt = 0 }
            webSocket.send(loginName)
            webSocket.send(appPassword)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (stopped || this@RealtimePushClient.webSocket !== webSocket) return
            when (RealtimePushParser.classifyPushMessage(text)) {
                PushMessage.AUTHENTICATED -> {
                    synchronized(this@RealtimePushClient) { attempt = 0 }
                    onConnectionChange(true)
                    onAuthenticated()
                }
                PushMessage.NOTIFICATION -> {
                    scope.launch(Dispatchers.IO) { onNotification() }
                }
                PushMessage.ERROR, PushMessage.UNKNOWN -> Unit
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (this@RealtimePushClient.webSocket !== webSocket) return
            this@RealtimePushClient.webSocket = null
            onConnectionChange(false)
            scheduleReconnect()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (this@RealtimePushClient.webSocket !== webSocket) return
            this@RealtimePushClient.webSocket = null
            onConnectionChange(false)
            scheduleReconnect()
        }
    }
}
