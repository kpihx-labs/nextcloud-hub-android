package org.nextcloudhub.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.nextcloudhub.app.databinding.ActivityLoginFlowBinding

/** Hosts Nextcloud Login Flow v2 authorization in-app while polling for the app password. */
class LoginFlowActivity : AppCompatActivity() {
    private lateinit var binding: ActivityLoginFlowBinding
    private var completed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityLoginFlowBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }

        val loginUrl = intent.getStringExtra(EXTRA_LOGIN_URL)
        val pollEndpoint = intent.getStringExtra(EXTRA_POLL_ENDPOINT)
        val pollToken = intent.getStringExtra(EXTRA_POLL_TOKEN)
        if (loginUrl == null || pollEndpoint == null || pollToken == null) {
            finishWithFlush()
            return
        }

        binding.loginWebView.settings.javaScriptEnabled = true
        binding.loginWebView.settings.domStorageEnabled = true
        binding.loginWebView.settings.userAgentString = HubUserAgent.mobileChrome()
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(binding.loginWebView, true)
        }
        binding.loginWebView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean = request.url.scheme?.lowercase() !in setOf("https", "http")

            override fun onPageFinished(view: WebView?, url: String?) {
                binding.loginProgress.isVisible = false
                if (WebViewSession.shouldInjectRememberMe(url)) {
                    view?.evaluateJavascript(WebViewSession.REMEMBER_ME_JS, null)
                }
                CookieManager.getInstance().flush()
            }
        }
        binding.loginWebView.loadUrl(loginUrl)

        binding.buttonOpenBrowser.setOnClickListener {
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(loginUrl)))
            }.getOrElse {
                Toast.makeText(this, R.string.login_flow_browser_error, Toast.LENGTH_SHORT).show()
            }
        }

        startPolling(pollEndpoint, pollToken)
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onStop() {
        CookieManager.getInstance().flush()
        super.onStop()
    }

    override fun onDestroy() {
        CookieManager.getInstance().flush()
        binding.loginWebView.destroy()
        super.onDestroy()
    }

    /** Persists the WebView session cookie store before leaving this screen. */
    private fun finishWithFlush() {
        CookieManager.getInstance().flush()
        finish()
    }

    private fun startPolling(endpoint: String, token: String) {
        lifecycleScope.launch {
            repeat(MAX_POLL_ATTEMPTS) {
                if (completed || !isActive) return@launch
                delay(POLL_INTERVAL_MS)
                val outcome = withContext(Dispatchers.IO) {
                    AccountAuthManager.pollLoginFlow(endpoint, token)
                }
                when (outcome) {
                    LoginFlowPollOutcome.Pending -> Unit
                    is LoginFlowPollOutcome.Success -> {
                        completed = true
                        val granted = outcome.credentials
                        val origin = UrlRules.normalizeOrigin(granted.server) ?: granted.server
                        val connected = AccountSession.connect(
                            this@LoginFlowActivity,
                            AccountCredentials(
                                origin = origin,
                                loginName = granted.loginName,
                                appPassword = granted.appPassword,
                                server = origin
                            )
                        )
                        if (!connected) {
                            Toast.makeText(
                                this@LoginFlowActivity,
                                getString(R.string.login_flow_failed, "credential_storage"),
                                Toast.LENGTH_LONG
                            ).show()
                            setResult(RESULT_CANCELED)
                            finishWithFlush()
                            return@launch
                        }
                        Shortcuts.update(this@LoginFlowActivity)
                        setResult(RESULT_OK)
                        finishWithFlush()
                        return@launch
                    }
                    is LoginFlowPollOutcome.Failure -> {
                        completed = true
                        Toast.makeText(
                            this@LoginFlowActivity,
                            getString(R.string.login_flow_failed, outcome.detail),
                            Toast.LENGTH_LONG
                        ).show()
                        setResult(RESULT_CANCELED)
                        finishWithFlush()
                        return@launch
                    }
                }
            }
            if (!completed) {
                Toast.makeText(this@LoginFlowActivity, R.string.login_flow_timeout, Toast.LENGTH_LONG)
                    .show()
                setResult(RESULT_CANCELED)
                finishWithFlush()
            }
        }
    }

    companion object {
        const val EXTRA_LOGIN_URL = "org.nextcloudhub.app.extra.LOGIN_URL"
        const val EXTRA_POLL_ENDPOINT = "org.nextcloudhub.app.extra.POLL_ENDPOINT"
        const val EXTRA_POLL_TOKEN = "org.nextcloudhub.app.extra.POLL_TOKEN"

        private const val POLL_INTERVAL_MS = 1_500L
        private const val MAX_POLL_ATTEMPTS = 120

        fun intent(
            context: Context,
            loginUrl: String,
            pollEndpoint: String,
            pollToken: String
        ): Intent = Intent(context, LoginFlowActivity::class.java)
            .putExtra(EXTRA_LOGIN_URL, loginUrl)
            .putExtra(EXTRA_POLL_ENDPOINT, pollEndpoint)
            .putExtra(EXTRA_POLL_TOKEN, pollToken)
    }
}
