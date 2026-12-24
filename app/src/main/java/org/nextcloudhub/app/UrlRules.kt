package org.nextcloudhub.app

import java.net.URI
import java.util.Locale

/**
 * Pure origin and path rules shared by configuration, shortcuts, diagnostics and tests.
 * No Android framework types are referenced here.
 */
object UrlRules {
    const val DEFAULT_ORIGIN_PLACEHOLDER = "https://cloud.example.com"
    const val RELATION_HANDLE_ALL_URLS = "delegate_permission/common.handle_all_urls"

    /** Normalizes user input to an HTTPS origin without path, query or fragment. */
    fun normalizeOrigin(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        val candidate = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (host.isEmpty() || host.any { it.isWhitespace() }) return null
        if (uri.userInfo != null || uri.query != null || uri.fragment != null) return null
        val path = uri.path.orEmpty().trim('/')
        if (path.isNotEmpty()) return null
        val port = uri.port
        return buildString {
            append("https://").append(host)
            if (port != -1 && port != 443) append(':').append(port)
        }
    }

    fun isPlainHttp(input: String): Boolean =
        input.trim().startsWith("http://", ignoreCase = true)

    fun statusUrl(origin: String): String = "$origin/status.php"

    fun assetLinksUrl(origin: String): String = "$origin/.well-known/assetlinks.json"

    fun davEndpoint(origin: String): String = "$origin/remote.php/dav"

    fun davDeepLink(origin: String): String =
        "davx5://${origin.removePrefix("https://")}/remote.php/dav"

    /** Normalizes a custom in-app path; must be absolute and free of whitespace. */
    fun normalizeCustomPath(input: String): String? {
        val trimmed = input.trim()
        if (!trimmed.startsWith("/") || trimmed.any { it.isWhitespace() }) return null
        return trimmed
    }

    fun buildStartUrl(origin: String, modulePath: String): String {
        val cleanPath = if (modulePath.startsWith("/")) modulePath else "/$modulePath"
        return origin + cleanPath
    }

    fun notificationsUrl(origin: String): String =
        "$origin/ocs/v2.php/apps/notifications/api/v2/notifications?format=json"

    fun notificationReadUrl(origin: String, notificationId: String): String =
        "$origin/ocs/v2.php/apps/notifications/api/v2/notifications/$notificationId"

    fun loginFlowStartUrl(origin: String): String = "$origin/index.php/login/v2"
}
