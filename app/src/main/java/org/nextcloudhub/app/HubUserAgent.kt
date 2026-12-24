package org.nextcloudhub.app

import android.os.Build

/** Shared modern mobile browser User-Agent without WebView's "; wv" marker. */
object HubUserAgent {
    fun mobileChrome(): String {
        val release = Build.VERSION.RELEASE.filter { it.isDigit() || it == '.' }
            .ifEmpty { "15" }
        val model = Build.MODEL.replace("[;)]".toRegex(), " ").trim()
        return "Mozilla/5.0 (Linux; Android $release; $model) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Mobile Safari/537.36"
    }
}
