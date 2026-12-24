package org.nextcloudhub.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.google.android.material.chip.Chip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.nextcloudhub.app.databinding.ActivitySetupBinding

/** First-launch setup wizard and permanently accessible settings surface. */
class SetupActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySetupBinding
    private lateinit var settings: HubSettings
    private lateinit var notificationPermissionLauncher: ActivityResultLauncher<String>
    private lateinit var loginFlowLauncher: ActivityResultLauncher<Intent>

    private var fingerprint: String? = null
    private var lastValidatedOrigin: String? = null
    private var busy = false

    private val pushStatusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            refreshPushStatus()
        }
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            pushStatusReceiver,
            IntentFilter(RealtimePushService.ACTION_PUSH_STATUS),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStop() {
        runCatching { unregisterReceiver(pushStatusReceiver) }
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivitySetupBinding.inflate(layoutInflater)
        setContentView(binding.root)

        settings = HubSettings.from(this)
        notificationPermissionLauncher =
            registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                refreshPermissionStatus()
                if (granted) toast(R.string.permission_toast)
            }
        loginFlowLauncher =
            registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                if (result.resultCode == RESULT_OK) {
                    onAccountConnected()
                }
                refreshAccountStatus()
            }

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }

        setupServerSection()
        setupAccountSection()
        setupModuleSection()
        setupDiagnosticsSection()
        setupDavSection()
        setupAppearanceSection()

        fingerprint = CertificateFingerprint.current(this)
        binding.textFingerprint.text = fingerprint ?: "—"
        binding.textSnippet.text = fingerprint?.let {
            AssetLinks.buildSnippet(packageName, it)
        } ?: "—"

        refreshPermissionStatus()
        refreshBatteryStatus()
        refreshDavStatus()
        refreshAccountStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionStatus()
        refreshBatteryStatus()
        refreshSyncHint()
        refreshPushStatus()
    }

    private fun setupServerSection() {
        binding.editServerUrl.setText(settings.serverUrl)
        binding.editServerUrl.setSelection(binding.editServerUrl.text?.length ?: 0)

        binding.editServerUrl.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                lastValidatedOrigin = null
                binding.textValidationResult.isVisible = false
                binding.statusBanner.setBackgroundColor(color(R.color.status_neutral_container))
                binding.textStatus.setTextColor(color(R.color.status_on_neutral_container))
                binding.textStatus.setText(R.string.verify_hint)
                refreshDavStatus()
            }
        })

        binding.buttonValidate.setOnClickListener { validateServer(launchAfter = false) }
        binding.buttonSave.setOnClickListener {
            val origin = UrlRules.normalizeOrigin(binding.editServerUrl.text?.toString().orEmpty())
            if (origin == null) {
                showValidationResult(
                    if (UrlRules.isPlainHttp(binding.editServerUrl.text?.toString().orEmpty()))
                        getString(R.string.status_https_required)
                    else getString(R.string.status_invalid_url),
                    ok = false
                )
                return@setOnClickListener
            }
            if (lastValidatedOrigin == origin) {
                persistAndLaunch(origin)
            } else {
                validateServer(launchAfter = true)
            }
        }
    }

    private fun validateServer(launchAfter: Boolean) {
        if (busy) return
        val input = binding.editServerUrl.text?.toString().orEmpty()
        setBusy(true)
        binding.textValidationResult.isVisible = true
        binding.textValidationResult.text = getString(R.string.validating)
        binding.textValidationResult.setTextColor(color(R.color.status_neutral))

        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                ServerVerifier.checkStatus(input, OkHttpFetcher(followRedirects = true))
            }
            setBusy(false)
            lastValidatedOrigin = (outcome as? StatusOutcome.Success)?.let {
                UrlRules.normalizeOrigin(input)
            }
            renderStatusOutcome(outcome)
            refreshDavStatus()
            if (launchAfter && outcome is StatusOutcome.Success) {
                lastValidatedOrigin?.let { persistAndLaunch(it) }
            }
        }
    }

    private fun renderStatusOutcome(outcome: StatusOutcome) {
        when (outcome) {
            is StatusOutcome.Success -> showValidationResult(
                getString(R.string.status_ok, outcome.versionString),
                ok = true
            )
            StatusOutcome.HttpsRequired -> showValidationResult(
                getString(R.string.status_https_required), ok = false
            )
            StatusOutcome.InvalidUrl -> showValidationResult(
                getString(R.string.status_invalid_url), ok = false
            )
            StatusOutcome.NoVersion -> showValidationResult(
                getString(R.string.status_no_version), ok = false
            )
            is StatusOutcome.HttpError -> showValidationResult(
                getString(R.string.status_unreachable, "HTTP ${outcome.code}"), ok = false
            )
            is StatusOutcome.NetworkError -> showValidationResult(
                getString(R.string.status_unreachable, outcome.detail), ok = false
            )
        }
    }

    private fun showValidationResult(message: String, ok: Boolean) {
        binding.textValidationResult.isVisible = true
        binding.textValidationResult.text = message
        binding.textValidationResult.setTextColor(
            color(if (ok) R.color.status_ok else R.color.status_warn)
        )
    }

    private fun persistAndLaunch(origin: String) {
        settings.serverUrl = origin
        val selectedChip = binding.chipGroupModules.checkedChipId
            .let { binding.chipGroupModules.findViewById<Chip>(it) }
        settings.startModule = StartModule.from(selectedChip?.tag as? String)
        if (settings.startModule == StartModule.CUSTOM) {
            val path = binding.editCustomPath.text?.toString().orEmpty()
            settings.customPath = if (UrlRules.normalizeCustomPath(path) != null) path else ""
        }
        Shortcuts.update(this)
        NotificationScheduler.schedule(this)
        HubLauncher.open(this, settings.startUrl())
        finish()
    }

    private fun setupModuleSection() {
        val chipIdForModule = mapOf(
            StartModule.DASHBOARD to R.id.chipDashboard,
            StartModule.MAIL to R.id.chipMail,
            StartModule.CALENDAR to R.id.chipCalendar,
            StartModule.FILES to R.id.chipFiles,
            StartModule.TALK to R.id.chipTalk,
            StartModule.NOTES to R.id.chipNotes,
            StartModule.CUSTOM to R.id.chipCustom
        )
        binding.chipGroupModules.check(chipIdForModule.getValue(settings.startModule))
        binding.editCustomPath.setText(settings.customPath)
        updateCustomPathVisibility()

        binding.chipGroupModules.setOnCheckedStateChangeListener { _, _ ->
            updateCustomPathVisibility()
        }
    }

    private fun updateCustomPathVisibility() {
        val checkedId = binding.chipGroupModules.checkedChipId
        val chip = binding.chipGroupModules.findViewById<Chip>(checkedId)
        val isCustom = StartModule.from(chip?.tag as? String) == StartModule.CUSTOM
        binding.layoutCustomPath.isVisible = isCustom
        binding.textCustomPathHelper.isVisible = isCustom
    }

    private fun setupDiagnosticsSection() {
        binding.buttonCopyFingerprint.setOnClickListener { copy(fingerprint.orEmpty()) }
        binding.buttonCopySnippet.setOnClickListener {
            copy(binding.textSnippet.text?.toString().orEmpty())
        }
        binding.buttonVerify.setOnClickListener { verifyAssetLinks() }
        binding.buttonTogglePrereqs.setOnClickListener {
            binding.textPrereqs.isVisible = !binding.textPrereqs.isVisible
        }

        binding.buttonRequestNotifications.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        binding.buttonBatterySettings.setOnClickListener { openBatterySettings() }
    }

    private fun verifyAssetLinks() {
        if (busy) return
        val fp = fingerprint
        if (fp == null) {
            setStatusBanner(getString(R.string.status_no_version), neutral = true)
            return
        }
        val input = binding.editServerUrl.text?.toString()?.takeIf { it.isNotBlank() }
            ?: settings.serverUrl
        setBusy(true)
        setStatusBanner(getString(R.string.verifying), neutral = true)

        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                ServerVerifier.verifyAssetLinks(input, packageName, fp, OkHttpFetcher(false))
            }
            setBusy(false)
            when (outcome) {
                is AssetLinksCheckOutcome.Verified -> setStatusBanner(
                    getString(R.string.verify_match_detail, outcome.origin),
                    ok = true
                )
                is AssetLinksCheckOutcome.Mismatch -> setStatusBanner(
                    when (outcome.reason) {
                        "fingerprint_mismatch" -> getString(R.string.verify_error_fingerprint)
                        else -> getString(R.string.verify_error_missing)
                    },
                    ok = false
                )
                is AssetLinksCheckOutcome.HttpError -> setStatusBanner(
                    getString(R.string.verify_error_http, outcome.code), ok = false
                )
                is AssetLinksCheckOutcome.NetworkError -> setStatusBanner(
                    getString(R.string.verify_error_network, outcome.detail), ok = false
                )
                AssetLinksCheckOutcome.NeedsServerUrl -> setStatusBanner(
                    getString(R.string.status_invalid_url), ok = false
                )
            }
        }
    }

    private fun setStatusBanner(message: String, ok: Boolean = false, neutral: Boolean = false) {
        val (bg, fg) = when {
            ok -> R.color.status_ok_container to R.color.status_on_ok_container
            neutral -> R.color.status_neutral_container to R.color.status_on_neutral_container
            else -> R.color.status_warn_container to R.color.status_on_warn_container
        }
        binding.statusBanner.setBackgroundColor(color(bg))
        binding.textStatus.setTextColor(color(fg))
        binding.textStatus.text = when {
            ok -> "${getString(R.string.verified_twa)}\n$message"
            neutral -> message
            else -> "${getString(R.string.fallback_cct)}\n$message"
        }
    }

    private fun refreshPermissionStatus() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            binding.textNotificationStatus.setText(R.string.permission_not_required)
            binding.buttonRequestNotifications.isVisible = false
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        binding.textNotificationStatus.setText(
            if (granted) R.string.permission_granted else R.string.permission_denied
        )
        binding.buttonRequestNotifications.isVisible = !granted
    }

    private fun refreshBatteryStatus() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        val exempt = powerManager?.isIgnoringBatteryOptimizations(packageName) == true
        binding.textBatteryStatus.setText(
            if (exempt) R.string.battery_whitelisted else R.string.battery_optimized
        )
        binding.buttonBatterySettings.isVisible = !exempt
    }

    private fun openBatterySettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                toast(R.string.battery_settings_unavailable)
            }
        }
    }

    private fun setupDavSection() {
        binding.buttonDavConfigure.setOnClickListener {
            val origin = currentOriginForUi()
            when (DavSetup.configure(this, origin.orEmpty())) {
                DavConfigureResult.DEEP_LINK -> Unit
                DavConfigureResult.FALLBACK -> toast(R.string.davx5_fallback_toast)
                DavConfigureResult.INVALID_ORIGIN ->
                    toast(R.string.status_invalid_url)
                DavConfigureResult.NOT_INSTALLED -> refreshDavStatus()
            }
        }
        binding.buttonCopyDav.setOnClickListener {
            val origin = currentOriginForUi()
            if (origin == null) {
                toast(R.string.status_invalid_url)
            } else {
                DavSetup.copyEndpoint(this, origin)
                toast(R.string.copied)
            }
        }
        binding.buttonFdroid.setOnClickListener { DavSetup.openFdroid(this) }
    }

    private fun refreshDavStatus() {
        val installed = DavSetup.isInstalled(this)
        binding.textDavStatus.setText(
            if (installed) R.string.davx5_installed else R.string.davx5_missing
        )
        binding.davInstalledActions.isVisible = installed
        binding.davMissingActions.isVisible = !installed
        binding.textDavEndpoint.text = currentOriginForUi()?.let {
            UrlRules.davEndpoint(it)
        } ?: "—"
    }

    private fun currentOriginForUi(): String? =
        UrlRules.normalizeOrigin(binding.editServerUrl.text?.toString().orEmpty())
            ?: UrlRules.normalizeOrigin(settings.serverUrl)

    private fun setupAppearanceSection() {
        val engineButtons = mapOf(
            DisplayEngine.NATIVE_WEBVIEW to R.id.buttonEngineNative,
            DisplayEngine.TWA to R.id.buttonEngineTwa
        )
        binding.toggleDisplayEngine.check(engineButtons.getValue(settings.displayEngine))
        binding.toggleDisplayEngine.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            settings.displayEngine =
                DisplayEngine.entries.firstOrNull { engineButtons[it] == checkedId }
                    ?: DisplayEngine.NATIVE_WEBVIEW
            refreshDisplayEngineUi()
            Shortcuts.update(this)
        }
        refreshDisplayEngineUi()

        val themeButton = mapOf(
            ThemeMode.SYSTEM to R.id.buttonThemeSystem,
            ThemeMode.LIGHT to R.id.buttonThemeLight,
            ThemeMode.DARK to R.id.buttonThemeDark
        )
        binding.toggleTheme.check(themeButton.getValue(settings.themeMode))
        binding.toggleTheme.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val mode = ThemeMode.entries.firstOrNull { themeButton[it] == checkedId }
                ?: ThemeMode.SYSTEM
            settings.themeMode = mode
            AppCompatDelegate.setDefaultNightMode(mode.nightMode)
        }

        val browserButton = mapOf(
            TwaBrowser.CHROME to R.id.buttonBrowserChrome,
            TwaBrowser.EDGE to R.id.buttonBrowserEdge,
            TwaBrowser.SYSTEM to R.id.buttonBrowserSystem
        )
        binding.toggleBrowser.check(browserButton.getValue(settings.twaBrowser))
        binding.toggleBrowser.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            settings.twaBrowser = TwaBrowser.entries.firstOrNull { browserButton[it] == checkedId }
                ?: TwaBrowser.CHROME
        }
    }

    private fun refreshDisplayEngineUi() {
        val isTwa = settings.displayEngine == DisplayEngine.TWA
        binding.textEngineHint.setText(
            if (isTwa) R.string.engine_twa_hint else R.string.engine_native_hint
        )
        binding.layoutBrowserSelector.isVisible = isTwa
    }

    private fun copy(text: String) {
        if (text.isBlank() || text == "—") return
        val clipboard = ContextCompat.getSystemService(this, ClipboardManager::class.java)
            ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("Nextcloud Hub", text))
        toast(R.string.copied)
    }

    private fun setupAccountSection() {
        binding.buttonConnectLoginFlow.setOnClickListener { connectViaLoginFlow() }
        binding.buttonConnectAppPassword.setOnClickListener { connectViaAppPassword() }
        binding.buttonDisconnect.setOnClickListener {
            AccountSession.disconnect(this)
            binding.editAppPassword.setText("")
            refreshAccountStatus()
            toast(R.string.account_disconnected_toast)
        }
        binding.buttonTestNotification.setOnClickListener {
            if (SecureCredentialStore.load(this) == null) {
                toast(R.string.sync_needs_account)
                return@setOnClickListener
            }
            if (!NotificationPoller.canPostNotifications(this)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                toast(R.string.notification_permission_needed)
                return@setOnClickListener
            }
            if (NotificationPoller.postTestNotification(this)) {
                toast(R.string.test_notification_toast)
            }
        }
        binding.buttonSyncNow.setOnClickListener { checkNow() }

        val syncButtons = mapOf(
            SyncInterval.REALTIME to R.id.buttonSyncRealtime,
            SyncInterval.FAST to R.id.buttonSyncFast,
            SyncInterval.STANDARD to R.id.buttonSyncStandard,
            SyncInterval.OFF to R.id.buttonSyncOff
        )
        binding.toggleSync.check(syncButtons.getValue(settings.syncInterval))
        binding.toggleSync.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            settings.syncInterval = SyncInterval.entries.firstOrNull { syncButtons[it] == checkedId }
                ?: SyncInterval.REALTIME
            refreshSyncHint()
            refreshPushStatus()
            NotificationScheduler.schedule(this)
        }
        refreshSyncHint()
        refreshPushStatus()
    }

    private fun connectViaLoginFlow() {
        if (busy) return
        val origin = currentOriginForUi()
        if (origin == null) {
            showAccountResult(getString(R.string.status_invalid_url), ok = false)
            return
        }
        setBusy(true)
        binding.textAccountResult.isVisible = true
        binding.textAccountResult.text = getString(R.string.connecting_login_flow)
        binding.textAccountResult.setTextColor(color(R.color.status_neutral))

        lifecycleScope.launch {
            when (val outcome = withContext(Dispatchers.IO) {
                AccountAuthManager.startLoginFlow(origin)
            }) {
                is LoginFlowStartOutcome.Success -> {
                    setBusy(false)
                    loginFlowLauncher.launch(
                        LoginFlowActivity.intent(
                            this@SetupActivity,
                            outcome.start.loginUrl,
                            outcome.start.pollEndpoint,
                            outcome.start.token
                        )
                    )
                }
                is LoginFlowStartOutcome.Failure -> {
                    setBusy(false)
                    showAccountResult(
                        getString(R.string.account_network_error, outcome.detail), ok = false
                    )
                }
            }
        }
    }

    private fun connectViaAppPassword() {
        if (busy) return
        val origin = currentOriginForUi()
        val loginName = binding.editLoginName.text?.toString()?.trim().orEmpty()
        val appPassword = binding.editAppPassword.text?.toString().orEmpty()
        if (origin == null || loginName.isEmpty() || appPassword.isEmpty()) {
            showAccountResult(getString(R.string.account_missing_fields), ok = false)
            return
        }
        setBusy(true)
        binding.textAccountResult.isVisible = true
        binding.textAccountResult.text = getString(R.string.validating_credentials)
        binding.textAccountResult.setTextColor(color(R.color.status_neutral))

        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                AccountAuthManager.validateCredentials(origin, loginName, appPassword)
            }
            setBusy(false)
            when (outcome) {
                CredentialCheckOutcome.Valid -> {
                    val connected = AccountSession.connect(
                        this@SetupActivity,
                        AccountCredentials(
                            origin = origin,
                            loginName = loginName,
                            appPassword = appPassword,
                            server = origin
                        )
                    )
                    if (connected) {
                        binding.editAppPassword.setText("")
                        onAccountConnected()
                    } else {
                        showAccountResult(
                            getString(R.string.account_network_error, "credential_storage"),
                            ok = false
                        )
                    }
                }
                CredentialCheckOutcome.Unauthorized -> showAccountResult(
                    getString(R.string.account_invalid_credentials), ok = false
                )
                CredentialCheckOutcome.InvalidOrigin -> showAccountResult(
                    getString(R.string.status_invalid_url), ok = false
                )
                is CredentialCheckOutcome.HttpError -> showAccountResult(
                    getString(R.string.account_http_error, outcome.code), ok = false
                )
                is CredentialCheckOutcome.NetworkError -> showAccountResult(
                    getString(R.string.account_network_error, outcome.detail), ok = false
                )
            }
        }
    }

    private fun onAccountConnected() {
        Shortcuts.update(this)
        refreshAccountStatus()
        showAccountResult(getString(R.string.account_connected_toast), ok = true)
        toast(R.string.account_connected_toast)
        // Establish the baseline without replaying pre-existing notifications.
        lifecycleScope.launch(Dispatchers.IO) {
            NotificationPoller.sync(this@SetupActivity)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !NotificationPoller.canPostNotifications(this)
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun checkNow() {
        if (SecureCredentialStore.load(this) == null) {
            toast(R.string.sync_needs_account)
            return
        }
        if (!NotificationPoller.canPostNotifications(this)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            showAccountResult(getString(R.string.notification_permission_needed), ok = false)
            return
        }
        toast(R.string.sync_checking)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                NotificationPoller.sync(this@SetupActivity)
            }
            when (result) {
                is SyncResult.Success -> showAccountResult(
                    getString(R.string.sync_result, result.posted), ok = true
                )
                SyncResult.NotConnected -> showAccountResult(
                    getString(R.string.sync_needs_account), ok = false
                )
                is SyncResult.Error -> showAccountResult(
                    getString(R.string.account_network_error, result.detail), ok = false
                )
            }
        }
    }

    private fun refreshAccountStatus() {
        val account = SecureCredentialStore.load(this)
        binding.textAccountStatus.text = if (account == null) {
            getString(R.string.account_not_connected)
        } else {
            getString(R.string.account_connected_as, account.loginName, account.server)
        }
        val connected = account != null
        binding.buttonDisconnect.isVisible = connected
        binding.buttonTestNotification.isVisible = connected
        binding.buttonConnectLoginFlow.isVisible = !connected
        refreshPushStatus()
    }

    private fun refreshSyncHint() {
        val hintRes = when (settings.syncInterval) {
            SyncInterval.REALTIME -> R.string.sync_realtime_hint
            SyncInterval.FAST -> R.string.sync_fast_hint
            SyncInterval.STANDARD, SyncInterval.OFF -> null
        }
        binding.textSyncHint.setText(hintRes ?: R.string.sync_title)
        binding.textSyncHint.isVisible = hintRes != null
    }

    private fun refreshPushStatus() {
        val connected = SecureCredentialStore.load(this) != null
        binding.textPushStatus.isVisible = connected
        if (!connected) return
        val active = settings.syncInterval == SyncInterval.REALTIME &&
            RealtimePushService.isPushActive
        val statusRes = when {
            active -> R.string.push_active
            settings.syncInterval == SyncInterval.OFF -> R.string.push_off
            else -> R.string.push_periodic
        }
        binding.textPushStatus.setText(statusRes)
        binding.textPushStatus.setTextColor(
            color(if (active) R.color.status_ok else R.color.status_neutral)
        )
    }

    private fun showAccountResult(message: String, ok: Boolean) {
        binding.textAccountResult.isVisible = true
        binding.textAccountResult.text = message
        binding.textAccountResult.setTextColor(color(if (ok) R.color.status_ok else R.color.status_warn))
    }

    private fun setBusy(value: Boolean) {
        busy = value
        binding.buttonValidate.isEnabled = !value
        binding.buttonSave.isEnabled = !value
        binding.buttonVerify.isEnabled = !value
        binding.buttonConnectLoginFlow.isEnabled = !value
        binding.buttonConnectAppPassword.isEnabled = !value
        binding.buttonSyncNow.isEnabled = !value
    }

    private fun color(resId: Int): Int = ContextCompat.getColor(this, resId)

    private fun toast(messageRes: Int) {
        Toast.makeText(this, messageRes, Toast.LENGTH_SHORT).show()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
