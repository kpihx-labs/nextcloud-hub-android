package org.nextcloudhub.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URI
import java.util.Locale

enum class PushMessage {
    AUTHENTICATED,
    NOTIFICATION,
    ERROR,
    UNKNOWN
}

/**
 * Pure, server-agnostic parser and protocol helpers for official Nextcloud notify_push.
 * No Android framework types are referenced here; HTTP discovery uses the injectable
 * [Http] transport so it can be exercised in offline JVM unit tests.
 */
object RealtimePushParser {
    private val json = Json { ignoreUnknownKeys = true }
    private const val MAX_BACKOFF_ATTEMPT = 5
    private const val BASE_BACKOFF_MS = 2_000L
    private const val MAX_BACKOFF_MS = 60_000L

    fun capabilitiesUrl(origin: String): String =
        "$origin/ocs/v2.php/cloud/capabilities?format=json"

    /** Discovers the notify_push wss endpoint advertised by the Nextcloud server. */
    fun discoverWebsocketEndpoint(
        originInput: String,
        loginName: String,
        appPassword: String
    ): String? {
        val origin = UrlRules.normalizeOrigin(originInput) ?: return null
        if (loginName.isBlank() || appPassword.isBlank()) return null
        return try {
            val response = Http.get(
                capabilitiesUrl(origin),
                AccountAuthManager.ocsHeaders(loginName, appPassword)
            )
            if (response.code !in 200..299) null else parseCapabilitiesWebsocket(response.body)
        } catch (_: Exception) {
            null
        }
    }

    /** Parses `ocs.data.capabilities.notify_push.endpoints.websocket` from capabilities JSON. */
    fun parseCapabilitiesWebsocket(body: String): String? = runCatching {
        val root = json.parseToJsonElement(body) as? JsonObject ?: return null
        val capabilities = root.obj("ocs")?.obj("data")?.obj("capabilities") ?: return null
        val websocket = capabilities.obj("notify_push")
            ?.obj("endpoints")
            ?.string("websocket")
            ?: return null
        normalizeWebsocketEndpoint(websocket)
    }.getOrNull()

    /** Accepts only wss:// endpoints and appends /push/ws for root-origin advertisements. */
    fun normalizeWebsocketEndpoint(input: String): String? = runCatching {
        val trimmed = input.trim()
        val uri = URI(trimmed)
        if (!uri.scheme.equals("wss", ignoreCase = true)) return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (host.isEmpty() || uri.userInfo != null || uri.query != null || uri.fragment != null) {
            return null
        }
        val port = uri.port
        if (port < -1 || port > 65535) return null
        val rawPath = uri.path.orEmpty().trim('/')
        val path = if (rawPath.isEmpty()) "/push/ws" else "/$rawPath"
        buildString {
            append("wss://").append(host)
            if (port != -1 && port != 443) append(':').append(port)
            append(path)
        }
    }.getOrNull()

    /** Classifies a notify_push WebSocket text frame. */
    fun classifyPushMessage(message: String): PushMessage {
        val trimmed = message.trim()
        return when {
            trimmed.contains("notify_notification", ignoreCase = true) -> PushMessage.NOTIFICATION
            trimmed.equals("authenticated", ignoreCase = true) -> PushMessage.AUTHENTICATED
            trimmed.startsWith("err:", ignoreCase = true) -> PushMessage.ERROR
            else -> PushMessage.UNKNOWN
        }
    }

    fun isSyncTrigger(message: String): Boolean =
        classifyPushMessage(message) == PushMessage.NOTIFICATION

    /** Exponential backoff: 2s, 4s, 8s, 16s, 32s, capped at 60s. */
    fun reconnectDelayMillis(attempt: Int): Long {
        val capped = attempt.coerceAtLeast(0).coerceAtMost(MAX_BACKOFF_ATTEMPT)
        return minOf(MAX_BACKOFF_MS, BASE_BACKOFF_MS shl capped)
    }

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.string(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return primitive.contentOrNull
    }
}

/** Session-persistence helpers shared by the login and Hub WebViews. */
object WebViewSession {
    const val REMEMBER_ME_JS = "(function(){" +
        "var b=document.querySelectorAll('input#remember_login,input[name=\"remember_login\"]');" +
        "for(var i=0;i<b.length;i++){if(!b[i].checked){" +
        "b[i].checked=true;b[i].setAttribute('checked','checked');" +
        "b[i].dispatchEvent(new Event('change',{bubbles:true}));}}" +
        "})();"

    /** True on Nextcloud login screens, excluding the Login Flow v2 grant page. */
    fun shouldInjectRememberMe(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.lowercase(Locale.ROOT)
        return lower.contains("/login") && !lower.contains("/login/v2/grant")
    }
}

/**
 * Pure guard around Foreground Service promotion so OS quota/start rejections
 * degrade cleanly to periodic fallback instead of crashing in a restart loop.
 */
object ForegroundServiceGuard {
    fun runStartForeground(
        promote: () -> Unit,
        onRejected: () -> Unit
    ): Boolean = try {
        promote()
        true
    } catch (_: Throwable) {
        onRejected()
        false
    }
}
