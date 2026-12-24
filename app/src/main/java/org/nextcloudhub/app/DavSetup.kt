package org.nextcloudhub.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat

enum class DavConfigureResult { DEEP_LINK, FALLBACK, NOT_INSTALLED, INVALID_ORIGIN }

/** Detection and one-tap setup handoff for the DAVx5 CalDAV/CardDAV client. */
object DavSetup {
    const val PACKAGE_NAME = "at.bitfire.davdroid"
    const val FDROID_URL = "https://f-droid.org/packages/at.bitfire.davdroid/"

    fun isInstalled(context: Context): Boolean = runCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(PACKAGE_NAME, 0)
        true
    }.getOrDefault(false)

    fun copyEndpoint(context: Context, origin: String): String? {
        val normalized = UrlRules.normalizeOrigin(origin) ?: return null
        val endpoint = UrlRules.davEndpoint(normalized)
        val clipboard = ContextCompat.getSystemService(context, ClipboardManager::class.java)
            ?: return null
        clipboard.setPrimaryClip(ClipData.newPlainText("CalDAV / CardDAV URL", endpoint))
        return endpoint
    }

    fun configure(context: Context, originInput: String): DavConfigureResult {
        val origin = UrlRules.normalizeOrigin(originInput) ?: return DavConfigureResult.INVALID_ORIGIN
        if (!isInstalled(context)) return DavConfigureResult.NOT_INSTALLED

        val deepLink = Intent(Intent.ACTION_VIEW, Uri.parse(UrlRules.davDeepLink(origin)))
            .setPackage(PACKAGE_NAME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (deepLink.resolveActivity(context.packageManager) != null) {
            context.startActivity(deepLink)
            return DavConfigureResult.DEEP_LINK
        }

        copyEndpoint(context, origin)
        val mainIntent = context.packageManager.getLaunchIntentForPackage(PACKAGE_NAME)
        if (mainIntent != null) {
            mainIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(mainIntent)
        }
        return DavConfigureResult.FALLBACK
    }

    fun openFdroid(context: Context) {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(FDROID_URL))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
