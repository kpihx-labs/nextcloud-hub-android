package org.nextcloudhub.app

import android.Manifest
import android.app.ActivityManager
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import org.nextcloudhub.app.databinding.ActivityHubWebViewBinding

/**
 * Default display engine: a full-screen, edge-to-edge native WebView owned by this app.
 * Task icon, label, notifications and deep links all belong to org.nextcloudhub.app.
 */
class HubWebViewActivity : AppCompatActivity() {
    private lateinit var binding: ActivityHubWebViewBinding
    private lateinit var settings: HubSettings
    private lateinit var openDocumentsLauncher: ActivityResultLauncher<Array<String>>
    private lateinit var permissionLauncher: ActivityResultLauncher<Array<String>>

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingPermissionRequest: PermissionRequest? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityHubWebViewBinding.inflate(layoutInflater)
        setContentView(binding.root)

        settings = HubSettings.from(this)
        CookieManager.getInstance().setAcceptCookie(true)
        val taskIcon = BitmapFactory.decodeResource(resources, R.mipmap.ic_launcher)
        setTaskDescription(
            ActivityManager.TaskDescription(
                getString(R.string.app_name),
                taskIcon,
                ContextCompat.getColor(this, R.color.colorPrimary)
            )
        )
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT

        ViewCompat.setOnApplyWindowInsetsListener(binding.buttonMenu) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = bars.top + 8
                rightMargin = bars.right + 8
            }
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.progressBar) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(top = bars.top)
            insets
        }

        openDocumentsLauncher =
            registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
                filePathCallback?.onReceiveValue(
                    if (uris.isEmpty()) null else uris.toTypedArray()
                )
                filePathCallback = null
            }
        permissionLauncher =
            registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
                val request = pendingPermissionRequest ?: return@registerForActivityResult
                val granted = grants.filterValues { it }.keys.toList()
                if (granted.isEmpty()) {
                    request.deny()
                } else {
                    request.grant(granted.toTypedArray())
                }
                pendingPermissionRequest = null
            }

        configureWebView()
        binding.swipeRefresh.setOnRefreshListener { binding.webView.reload() }
        binding.buttonRetry.setOnClickListener {
            binding.errorState.isVisible = false
            binding.webView.reload()
        }
        binding.buttonMenu.setOnClickListener { showMenu() }

        val target = HubLauncher.resolveTargetUrl(this, intent?.getStringExtra(EXTRA_START_URL))
        if (target == null) {
            startActivity(Intent(this, SetupActivity::class.java))
            finish()
            return
        }
        binding.webView.loadUrl(target)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_START_URL)?.let { target -> navigateTo(target) }
    }

    override fun onBackPressed() {
        if (binding.webView.canGoBack()) {
            binding.webView.goBack()
        } else {
            super.onBackPressed()
        }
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
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        binding.webView.destroy()
        super.onDestroy()
    }

    private fun navigateTo(url: String) {
        binding.errorState.isVisible = false
        binding.webView.loadUrl(url)
    }

    private fun showMenu() {
        val popup = android.widget.PopupMenu(this, binding.buttonMenu)
        popup.inflate(R.menu.menu_hub)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.actionDashboard -> openModule(StartModule.DASHBOARD.path)
                R.id.actionMail -> openModule(StartModule.MAIL.path)
                R.id.actionCalendar -> openModule(StartModule.CALENDAR.path)
                R.id.actionFiles -> openModule(StartModule.FILES.path)
                R.id.actionRefresh -> binding.webView.reload()
                R.id.actionSettings -> startActivity(
                    Intent(this, SetupActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                )
            }
            true
        }
        popup.show()
    }

    private fun openModule(path: String) {
        val origin = UrlRules.normalizeOrigin(settings.serverUrl) ?: return
        navigateTo(UrlRules.buildStartUrl(origin, path))
    }

    private fun configureWebView() {
        val webView = binding.webView
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            mediaPlaybackRequiresUserGesture = false
            javaScriptCanOpenWindowsAutomatically = true
            setSupportZoom(true)
            builtInZoomControls = false
            displayZoomControls = false
            loadWithOverviewMode = false
            useWideViewPort = true
            setGeolocationEnabled(true)
            userAgentString = HubUserAgent.mobileChrome()
        }
        WebView.setWebContentsDebuggingEnabled(false)

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                val uri = request.url
                when (uri.scheme?.lowercase()) {
                    "nextcloudhub" -> {
                        startActivity(
                            Intent(this@HubWebViewActivity, SetupActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        )
                        return true
                    }
                    "mailto", "tel", "geo" -> {
                        return runCatching {
                            startActivity(Intent(Intent.ACTION_VIEW, uri))
                            true
                        }.getOrDefault(false)
                    }
                }
                return false
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                binding.progressBar.isVisible = true
                binding.errorState.isVisible = false
            }

            override fun onPageFinished(view: WebView, url: String?) {
                binding.progressBar.isVisible = false
                binding.swipeRefresh.isRefreshing = false
                if (WebViewSession.shouldInjectRememberMe(url)) {
                    view.evaluateJavascript(WebViewSession.REMEMBER_ME_JS, null)
                }
                CookieManager.getInstance().flush()
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: android.webkit.WebResourceError
            ) {
                if (!request.isForMainFrame) return
                binding.progressBar.isVisible = false
                binding.swipeRefresh.isRefreshing = false
                binding.errorState.isVisible = true
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                binding.progressBar.progress = newProgress
                binding.progressBar.isVisible = newProgress < 100
            }

            override fun onShowFileChooser(
                view: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                params: FileChooserParams?
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback
                val mimeTypes = params?.acceptTypes?.takeIf { it.isNotEmpty() }
                    ?: arrayOf("*/*")
                return runCatching {
                    openDocumentsLauncher.launch(mimeTypes)
                    true
                }.getOrDefault(false)
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                val origin = UrlRules.normalizeOrigin(settings.serverUrl)
                val requestOrigin = UrlRules.normalizeOrigin(request.origin.toString())
                if (origin != null && requestOrigin == origin) {
                    val androidPermissions = request.resources.mapNotNull { resource ->
                        when (resource) {
                            PermissionRequest.RESOURCE_AUDIO_CAPTURE -> Manifest.permission.RECORD_AUDIO
                            PermissionRequest.RESOURCE_VIDEO_CAPTURE -> Manifest.permission.CAMERA
                            else -> null
                        }
                    }.toTypedArray()
                    if (androidPermissions.isEmpty()) {
                        request.grant(request.resources)
                    } else {
                        val missing = androidPermissions.filter {
                            ContextCompat.checkSelfPermission(this@HubWebViewActivity, it) !=
                                PackageManager.PERMISSION_GRANTED
                        }
                        if (missing.isEmpty()) {
                            request.grant(request.resources)
                        } else {
                            pendingPermissionRequest = request
                            permissionLauncher.launch(missing.toTypedArray())
                        }
                    }
                } else {
                    request.deny()
                }
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback
            ) {
                val configured = UrlRules.normalizeOrigin(settings.serverUrl)
                val allowed = origin != null && configured != null &&
                    runCatching { java.net.URI(origin).host }
                        .getOrNull()
                        .equals(java.net.URI(configured).host, ignoreCase = true)
                callback.invoke(origin, allowed, false)
            }
        }

        webView.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            val filename = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setMimeType(mimeType)
                setTitle(filename)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setAllowedOverMetered(true)
                setAllowedOverRoaming(true)
                addRequestHeader("User-Agent", userAgent)
            }
            val manager = getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            runCatching {
                if (manager == null) throw ActivityNotFoundException()
                manager.enqueue(request)
                Toast.makeText(this, R.string.download_started, Toast.LENGTH_SHORT).show()
            }.getOrElse {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
        })
    }

    companion object {
        const val EXTRA_START_URL = HubSettings.EXTRA_START_URL

        fun intent(context: Context, targetUrl: String): Intent =
            Intent(context, HubWebViewActivity::class.java)
                .putExtra(EXTRA_START_URL, targetUrl)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
    }
}
