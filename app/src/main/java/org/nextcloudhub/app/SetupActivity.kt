package org.nextcloudhub.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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

    private var fingerprint: String? = null
    private var lastValidatedOrigin: String? = null
    private var busy = false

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

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }

        setupServerSection()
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
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionStatus()
        refreshBatteryStatus()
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
        startActivity(
            Intent(this, LauncherActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )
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

    private fun copy(text: String) {
        if (text.isBlank() || text == "—") return
        val clipboard = ContextCompat.getSystemService(this, ClipboardManager::class.java)
            ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("Nextcloud Hub", text))
        toast(R.string.copied)
    }

    private fun setBusy(value: Boolean) {
        busy = value
        binding.buttonValidate.isEnabled = !value
        binding.buttonSave.isEnabled = !value
        binding.buttonVerify.isEnabled = !value
    }

    private fun color(resId: Int): Int = ContextCompat.getColor(this, resId)

    private fun toast(messageRes: Int) {
        Toast.makeText(this, messageRes, Toast.LENGTH_SHORT).show()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
