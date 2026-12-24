package org.nextcloudhub.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.browser.trusted.TrustedWebActivityDisplayMode
import androidx.browser.trusted.TrustedWebActivityIntentBuilder
import androidx.core.content.ContextCompat
import com.google.androidbrowserhelper.trusted.TwaLauncher

/** Entry point: launches the configured origin as a TWA, or opens setup when unconfigured. */
class LauncherActivity : AppCompatActivity() {
    private var twaLauncher: TwaLauncher? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = HubSettings.from(this)
        val origin = UrlRules.normalizeOrigin(settings.serverUrl)
        if (origin == null) {
            startActivity(Intent(this, SetupActivity::class.java))
            finish()
            return
        }

        val targetUrl = HubLauncher.resolveTargetUrl(this, intent.getStringExtra(HubSettings.EXTRA_START_URL))
            ?: UrlRules.buildStartUrl(origin, StartModule.DASHBOARD.path)

        if (settings.displayEngine == DisplayEngine.NATIVE_WEBVIEW) {
            startActivity(
                Intent(this, HubWebViewActivity::class.java)
                    .putExtra(HubSettings.EXTRA_START_URL, targetUrl)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
            finish()
            return
        }

        val colorParams = CustomTabColorSchemeParams.Builder()
            .setToolbarColor(ContextCompat.getColor(this, R.color.colorPrimary))
            .build()

        val builder = TrustedWebActivityIntentBuilder(Uri.parse(targetUrl))
            .setDisplayMode(TrustedWebActivityDisplayMode.DefaultMode())
            .setColorScheme(CustomTabsIntent.COLOR_SCHEME_SYSTEM)
            .setDefaultColorSchemeParams(colorParams)

        val preferredPkg = settings.twaBrowser.packageName?.takeIf { pkg ->
            runCatching { packageManager.getPackageInfo(pkg, 0) }.isSuccess
        }

        TwaLauncher(this, preferredPkg).also { twaLauncher = it }
            .launch(builder, null, null, { finish() })
    }

    override fun onDestroy() {
        twaLauncher?.destroy()
        twaLauncher = null
        super.onDestroy()
    }

    companion object {
        fun intent(context: android.content.Context, targetUrl: String): android.content.Intent =
            android.content.Intent(context, LauncherActivity::class.java)
                .putExtra(HubSettings.EXTRA_START_URL, targetUrl)
                .addFlags(
                    android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                        android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
    }
}
