package org.nextcloudhub.app

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate

enum class StartModule(
    val id: String,
    val path: String,
    @StringRes val labelRes: Int
) {
    DASHBOARD("dashboard", "/apps/dashboard/", R.string.module_dashboard),
    MAIL("mail", "/apps/mail/", R.string.module_mail),
    CALENDAR("calendar", "/apps/calendar/", R.string.module_calendar),
    FILES("files", "/apps/files/", R.string.module_files),
    TALK("talk", "/apps/spreed/", R.string.module_talk),
    NOTES("notes", "/apps/notes/", R.string.module_notes),
    CUSTOM("custom", "/apps/dashboard/", R.string.module_custom);

    companion object {
        fun from(id: String?): StartModule = entries.firstOrNull { it.id == id } ?: DASHBOARD
    }
}

enum class ThemeMode(val value: String, val nightMode: Int) {
    SYSTEM("system", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
    LIGHT("light", AppCompatDelegate.MODE_NIGHT_NO),
    DARK("dark", AppCompatDelegate.MODE_NIGHT_YES);

    companion object {
        fun from(value: String?): ThemeMode = entries.firstOrNull { it.value == value } ?: SYSTEM
    }
}

enum class TwaBrowser(val value: String, val packageName: String?) {
    CHROME("chrome", "com.android.chrome"),
    EDGE("edge", "com.microsoft.emmx"),
    SYSTEM("system", null);

    companion object {
        fun from(value: String?): TwaBrowser = entries.firstOrNull { it.value == value } ?: CHROME
    }
}

enum class DisplayEngine(val value: String) {
    NATIVE_WEBVIEW("native_webview"),
    TWA("twa");

    companion object {
        fun from(value: String?): DisplayEngine =
            entries.firstOrNull { it.value == value } ?: NATIVE_WEBVIEW
    }
}

enum class SyncInterval(val value: String, val minutes: Long) {
    REALTIME("realtime", 0),
    FAST("fast", 1),
    STANDARD("standard", 15),
    OFF("off", 0);

    companion object {
        fun from(value: String?): SyncInterval =
            entries.firstOrNull { it.value == value } ?: REALTIME
    }
}

/** Persistent, server-agnostic application configuration. */
class HubSettings private constructor(private val prefs: SharedPreferences) {
    var serverUrl: String
        get() = prefs.getString(KEY_SERVER_URL, "").orEmpty()
        set(value) { prefs.edit().putString(KEY_SERVER_URL, value.trim()).apply() }

    var startModule: StartModule
        get() = StartModule.from(prefs.getString(KEY_MODULE, StartModule.DASHBOARD.id))
        set(value) { prefs.edit().putString(KEY_MODULE, value.id).apply() }

    var customPath: String
        get() = prefs.getString(KEY_CUSTOM_PATH, "").orEmpty()
        set(value) { prefs.edit().putString(KEY_CUSTOM_PATH, value.trim()).apply() }

    var themeMode: ThemeMode
        get() = ThemeMode.from(prefs.getString(KEY_THEME, ThemeMode.SYSTEM.value))
        set(value) { prefs.edit().putString(KEY_THEME, value.value).apply() }

    var twaBrowser: TwaBrowser
        get() = TwaBrowser.from(prefs.getString(KEY_BROWSER, TwaBrowser.CHROME.value))
        set(value) { prefs.edit().putString(KEY_BROWSER, value.value).apply() }

    var displayEngine: DisplayEngine
        get() = DisplayEngine.from(prefs.getString(KEY_DISPLAY_ENGINE, DisplayEngine.NATIVE_WEBVIEW.value))
        set(value) { prefs.edit().putString(KEY_DISPLAY_ENGINE, value.value).apply() }

    var syncInterval: SyncInterval
        get() = SyncInterval.from(prefs.getString(KEY_SYNC_INTERVAL, SyncInterval.REALTIME.value))
        set(value) { prefs.edit().putString(KEY_SYNC_INTERVAL, value.value).apply() }

    val isConfigured: Boolean
        get() = UrlRules.normalizeOrigin(serverUrl) != null

    fun resolvedModulePath(): String =
        if (startModule == StartModule.CUSTOM) {
            UrlRules.normalizeCustomPath(customPath) ?: StartModule.DASHBOARD.path
        } else {
            startModule.path
        }

    fun startUrl(): String? {
        val origin = UrlRules.normalizeOrigin(serverUrl) ?: return null
        return UrlRules.buildStartUrl(origin, resolvedModulePath())
    }

    fun startUrlFor(module: StartModule): String? {
        val origin = UrlRules.normalizeOrigin(serverUrl) ?: return null
        val path = if (module == StartModule.CUSTOM) resolvedModulePath() else module.path
        return UrlRules.buildStartUrl(origin, path)
    }

    companion object {
        private const val PREFS_NAME = "hub_settings"
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_MODULE = "start_module"
        private const val KEY_CUSTOM_PATH = "custom_path"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_BROWSER = "twa_browser"
        private const val KEY_DISPLAY_ENGINE = "display_engine"
        private const val KEY_SYNC_INTERVAL = "sync_interval"

        const val EXTRA_START_URL = "org.nextcloudhub.app.extra.START_URL"
        const val ACTION_SETTINGS = "org.nextcloudhub.app.action.SETTINGS"
        const val ACTION_MARK_AS_READ = "org.nextcloudhub.app.action.MARK_AS_READ"
        const val ACTION_FAST_SYNC = "org.nextcloudhub.app.action.FAST_SYNC"
        const val EXTRA_NOTIFICATION_ID = "org.nextcloudhub.app.extra.NOTIFICATION_ID"
        const val EXTRA_NATIVE_NOTIFICATION_ID = "org.nextcloudhub.app.extra.NATIVE_NOTIFICATION_ID"
        const val EXTRA_NOTIFICATION_TAG = "org.nextcloudhub.app.extra.NOTIFICATION_TAG"

        fun from(context: Context): HubSettings = HubSettings(
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        )
    }
}
