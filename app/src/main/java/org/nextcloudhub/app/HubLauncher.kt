package org.nextcloudhub.app

import android.content.Context
import android.content.Intent
import java.net.URI

/** Central routing for launcher, shortcuts and notification deep links. */
object HubLauncher {
    fun isSameOrigin(url: String, origin: String): Boolean {
        val candidate = runCatching { URI(url) }.getOrNull() ?: return false
        val base = runCatching { URI(origin) }.getOrNull() ?: return false
        val schemeOk = candidate.scheme?.equals("https", ignoreCase = true) == true
        val hostOk = candidate.host?.equals(base.host, ignoreCase = true) == true
        val portOk = candidate.port == base.port ||
            (candidate.port == -1 && base.port == 443)
        return schemeOk && hostOk && portOk
    }

    fun resolveTargetUrl(context: Context, explicitUrl: String? = null): String? {
        val settings = HubSettings.from(context)
        val origin = UrlRules.normalizeOrigin(settings.serverUrl) ?: return null
        val safeExplicit = explicitUrl?.takeIf { isSameOrigin(it, origin) }
        return safeExplicit
            ?: settings.startUrl()
            ?: UrlRules.buildStartUrl(origin, StartModule.DASHBOARD.path)
    }

    /** Notification taps always open this app's native WebView — never a browser. */
    fun notificationIntent(context: Context, targetUrl: String): Intent =
        HubWebViewActivity.intent(context, targetUrl)

    /** Launcher and shortcuts follow the user's Display Engine preference. */
    fun intent(context: Context, explicitUrl: String? = null): Intent? {
        val settings = HubSettings.from(context)
        val url = resolveTargetUrl(context, explicitUrl) ?: return null
        return if (settings.displayEngine == DisplayEngine.TWA) {
            LauncherActivity.intent(context, url)
        } else {
            HubWebViewActivity.intent(context, url)
        }
    }

    fun open(context: Context, explicitUrl: String? = null) {
        val intent = intent(context, explicitUrl) ?: Intent(context, SetupActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        context.startActivity(intent)
    }

    fun shortcutIntent(context: Context, explicitUrl: String?): Intent =
        intent(context, explicitUrl)
            ?: Intent(context, SetupActivity::class.java).apply {
                action = HubSettings.ACTION_SETTINGS
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
}
