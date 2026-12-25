package org.nextcloudhub.app

import android.Manifest
import android.app.ActivityManager
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import org.nextcloudhub.app.databinding.ActivityHubWebViewBinding
import java.io.File
import java.io.FileOutputStream
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * Default display engine: a full-screen, edge-to-edge native WebView owned by this app.
 * Task icon, label, notifications and deep links all belong to org.nextcloudhub.app.
 */
class HubWebViewActivity : AppCompatActivity() {
    private lateinit var binding: ActivityHubWebViewBinding
    private lateinit var settings: HubSettings
    private lateinit var openDocumentsLauncher: ActivityResultLauncher<Array<String>>
    private lateinit var permissionLauncher: ActivityResultLauncher<Array<String>>
    private lateinit var geolocationLauncher: ActivityResultLauncher<Array<String>>

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingPermissionRequest: PermissionRequest? = null
    private var pendingGeoOrigin: String? = null
    private var pendingGeoCallback: GeolocationPermissions.Callback? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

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
        window.statusBarColor = ContextCompat.getColor(this, R.color.colorSurface)
        window.navigationBarColor = ContextCompat.getColor(this, R.color.colorSurface)

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            view.updatePadding(
                left = bars.left,
                top = bars.top,
                right = bars.right,
                bottom = bars.bottom
            )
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
            registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
                val request = pendingPermissionRequest ?: return@registerForActivityResult
                pendingPermissionRequest = null
                val grantedWebResources = request.resources.filter { resource ->
                    val required = androidPermissionFor(resource)
                    required == null || ContextCompat.checkSelfPermission(
                        this, required
                    ) == PackageManager.PERMISSION_GRANTED
                }
                if (grantedWebResources.isEmpty()) {
                    request.deny()
                } else {
                    request.grant(grantedWebResources.toTypedArray())
                }
            }
        geolocationLauncher =
            registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
                val origin = pendingGeoOrigin
                val callback = pendingGeoCallback
                pendingGeoOrigin = null
                pendingGeoCallback = null
                if (origin != null && callback != null) {
                    val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                        grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
                    callback.invoke(origin, granted, granted)
                }
            }

        configureWebView()
        binding.buttonRetry.setOnClickListener {
            binding.errorState.isVisible = false
            binding.webView.reload()
        }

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
        if (customView != null) {
            exitFullscreen()
            return
        }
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
        exitFullscreen()
        pendingPermissionRequest?.deny()
        pendingPermissionRequest = null
        pendingGeoCallback = null
        pendingGeoOrigin = null
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        ioExecutor.shutdownNow()
        binding.webView.destroy()
        super.onDestroy()
    }

    private fun navigateTo(url: String) {
        binding.errorState.isVisible = false
        binding.webView.loadUrl(url)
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
                binding.errorState.isVisible = true
            }
        }

        webView.addJavascriptInterface(BlobDownloadBridge(), "HubDownloads")

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                binding.progressBar.progress = newProgress
                binding.progressBar.isVisible = newProgress < 100
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) {
                    callback?.onCustomViewHidden()
                    return
                }
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                binding.rootContainer.addView(
                    view,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
            }

            override fun onHideCustomView() {
                exitFullscreen()
            }

            override fun onShowFileChooser(
                view: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                params: FileChooserParams?
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback
                val cleanedTypes = params?.acceptTypes
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    ?.takeIf { it.isNotEmpty() }
                    ?.toTypedArray()
                    ?: arrayOf("*/*")
                return runCatching {
                    openDocumentsLauncher.launch(cleanedTypes)
                    true
                }.getOrElse {
                    filePathCallback = null
                    false
                }
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    val configuredOrigin = UrlRules.normalizeOrigin(settings.serverUrl)
                    val requestOrigin = UrlRules.normalizeOrigin(request.origin.toString())
                    val isHttps = request.origin.scheme.equals("https", ignoreCase = true)
                    if (!isHttps && (configuredOrigin == null || requestOrigin != configuredOrigin)) {
                        request.deny()
                        return@runOnUiThread
                    }
                    val requiredPermissions = request.resources
                        .mapNotNull { androidPermissionFor(it) }
                        .distinct()
                    val missing = requiredPermissions.filter { perm ->
                        ContextCompat.checkSelfPermission(this@HubWebViewActivity, perm) !=
                            PackageManager.PERMISSION_GRANTED
                    }
                    if (missing.isEmpty()) {
                        request.grant(request.resources)
                    } else {
                        pendingPermissionRequest?.deny()
                        pendingPermissionRequest = request
                        permissionLauncher.launch(missing.toTypedArray())
                    }
                }
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest) {
                if (pendingPermissionRequest === request) {
                    pendingPermissionRequest = null
                }
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback
            ) {
                if (origin.isNullOrBlank()) {
                    callback.invoke(origin, false, false)
                    return
                }
                val hasLocation = ContextCompat.checkSelfPermission(
                    this@HubWebViewActivity, Manifest.permission.ACCESS_FINE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(
                        this@HubWebViewActivity, Manifest.permission.ACCESS_COARSE_LOCATION
                    ) == PackageManager.PERMISSION_GRANTED
                if (hasLocation) {
                    callback.invoke(origin, true, true)
                } else {
                    pendingGeoOrigin = origin
                    pendingGeoCallback = callback
                    geolocationLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        )
                    )
                }
            }
        }

        webView.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            handleDownload(url, userAgent, contentDisposition, mimeType)
        })
    }

    private fun androidPermissionFor(webResource: String): String? = when (webResource) {
        PermissionRequest.RESOURCE_AUDIO_CAPTURE -> Manifest.permission.RECORD_AUDIO
        PermissionRequest.RESOURCE_VIDEO_CAPTURE -> Manifest.permission.CAMERA
        else -> null
    }

    private fun exitFullscreen() {
        customView?.let { view -> binding.rootContainer.removeView(view) }
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
    }

    private fun handleDownload(
        url: String,
        userAgent: String,
        contentDisposition: String?,
        mimeType: String?
    ) {
        val filename = resolveDownloadFilename(url, contentDisposition, mimeType)
        val safeMime = mimeType?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
            ?: "application/octet-stream"
        val lower = url.lowercase()

        if (lower.startsWith("data:")) {
            saveDataUrlToDownloads(url, filename, safeMime)
            return
        }
        if (lower.startsWith("blob:")) {
            val escapedUrl = url.replace("\\", "\\\\").replace("'", "\\'")
            val escapedName = filename.replace("\\", "\\\\").replace("'", "\\'")
            val escapedMime = safeMime.replace("\\", "\\\\").replace("'", "\\'")
            val js = """
                (function() {
                    fetch('$escapedUrl')
                        .then(function(r) { return r.blob(); })
                        .then(function(b) {
                            var reader = new FileReader();
                            reader.onloadend = function() {
                                HubDownloads.saveDataUrl(reader.result || '', '$escapedName', b.type || '$escapedMime');
                            };
                            reader.readAsDataURL(b);
                        })
                        .catch(function() { HubDownloads.onDownloadFailed(); });
                })();
            """.trimIndent()
            binding.webView.evaluateJavascript(js, null)
            return
        }

        val request = DownloadManager.Request(Uri.parse(url)).apply {
            setMimeType(safeMime)
            setTitle(filename)
            setDescription(filename)
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setAllowedOverMetered(true)
            setAllowedOverRoaming(true)
            addRequestHeader("User-Agent", userAgent)
            CookieManager.getInstance().getCookie(url)?.takeIf { it.isNotBlank() }?.let { cookies ->
                addRequestHeader("Cookie", cookies)
            }
            binding.webView.url?.takeIf { it.isNotBlank() }?.let { referer ->
                addRequestHeader("Referer", referer)
            }
        }
        val manager = getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
        runCatching {
            if (manager == null) throw ActivityNotFoundException()
            manager.enqueue(request)
            Toast.makeText(
                this,
                getString(R.string.download_started, filename),
                Toast.LENGTH_SHORT
            ).show()
        }.getOrElse {
            Toast.makeText(this, R.string.download_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun resolveDownloadFilename(
        url: String,
        contentDisposition: String?,
        mimeType: String?
    ): String {
        val fromDisposition = parseContentDispositionFilename(contentDisposition)
        val raw = fromDisposition
            ?: URLUtil.guessFileName(url, contentDisposition, mimeType)
        val sanitized = raw.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        return sanitized.ifEmpty { "download_${System.currentTimeMillis()}" }
    }

    private fun parseContentDispositionFilename(disposition: String?): String? {
        if (disposition.isNullOrBlank()) return null
        val rfc5987 = Regex("filename\\*\\s*=\\s*(?:UTF-8|utf-8)''([^;\\r\\n]+)")
            .find(disposition)?.groupValues?.getOrNull(1)?.trim()
        if (!rfc5987.isNullOrBlank()) {
            return runCatching { URLDecoder.decode(rfc5987, "UTF-8") }.getOrNull()
        }
        val plain = Regex("filename\\s*=\\s*\"?([^\";\\r\\n]+)\"?")
            .find(disposition)?.groupValues?.getOrNull(1)?.trim()
        return plain?.takeIf { it.isNotBlank() }
    }

    private fun saveDataUrlToDownloads(dataUrl: String, filename: String, mimeType: String) {
        ioExecutor.execute {
            val comma = dataUrl.indexOf(',')
            if (comma < 0) {
                runOnUiThread {
                    Toast.makeText(this, R.string.download_failed, Toast.LENGTH_SHORT).show()
                }
                return@execute
            }
            val bytes = runCatching {
                Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT)
            }.getOrNull()
            if (bytes == null) {
                runOnUiThread {
                    Toast.makeText(this, R.string.download_failed, Toast.LENGTH_SHORT).show()
                }
                return@execute
            }
            val saved = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, filename)
                        put(MediaStore.Downloads.MIME_TYPE, mimeType)
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: return@runCatching false
                    contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: return@runCatching false
                    true
                } else {
                    val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    dir.mkdirs()
                    FileOutputStream(File(dir, filename)).use { it.write(bytes) }
                    true
                }
            }.getOrDefault(false)
            runOnUiThread {
                val msg = if (saved) getString(R.string.download_saved, filename)
                else getString(R.string.download_failed)
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    private inner class BlobDownloadBridge {
        @JavascriptInterface
        fun saveDataUrl(dataUrl: String, filename: String, mimeType: String) {
            saveDataUrlToDownloads(
                dataUrl = dataUrl,
                filename = filename.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank {
                    "download_${System.currentTimeMillis()}"
                },
                mimeType = mimeType.ifBlank { "application/octet-stream" }
            )
        }

        @JavascriptInterface
        fun onDownloadFailed() {
            runOnUiThread {
                Toast.makeText(this@HubWebViewActivity, R.string.download_failed, Toast.LENGTH_SHORT).show()
            }
        }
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
