package org.nextcloudhub.app

import java.util.Locale

/** Pure WebView compatibility helpers (user-agent shaping) shared with unit tests. */
object WebViewSupport {
    /**
     * Produces a modern mobile Chrome user-agent without the `; wv` WebView marker and
     * without the legacy `Version/4.0` token, so Nextcloud apps, Collabora and WebAuthn
     * behave like they do in mobile Chrome.
     */
    fun chromeMobileUserAgent(
        defaultUserAgent: String,
        androidRelease: String,
        deviceModel: String
    ): String {
        val chromeVersion = Regex("Chrome/([0-9][0-9.]*)")
            .find(defaultUserAgent)
            ?.groupValues
            ?.getOrNull(1)
            ?: "131.0.0.0"
        val webkitVersion = Regex("AppleWebKit/([0-9][0-9.]*)")
            .find(defaultUserAgent)
            ?.groupValues
            ?.getOrNull(1)
            ?: "537.36"
        val model = deviceModel.trim().ifEmpty { "Android" }
        val release = androidRelease.trim().ifEmpty { "14" }
        return "Mozilla/5.0 (Linux; Android $release; $model) " +
            "AppleWebKit/$webkitVersion (KHTML, like Gecko) " +
            "Chrome/$chromeVersion Mobile Safari/537.36"
    }

    fun isHttpUrl(url: String): Boolean {
        val lower = url.trim().lowercase(Locale.ROOT)
        return lower.startsWith("https://") || lower.startsWith("http://")
    }
}
