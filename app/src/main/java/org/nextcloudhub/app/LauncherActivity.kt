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

        val explicitUrl = intent.getStringExtra(HubSettings.EXTRA_START_URL)
        val targetUrl = if (explicitUrl != null && explicitUrl.startsWith("$origin/")) {
            explicitUrl
        } else {
            settings.startUrl()
        } ?: UrlRules.buildStartUrl(origin, StartModule.DASHBOARD.path)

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
}
