package org.nextcloudhub.app

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat

/** Publishes dynamic long-press launcher shortcuts for the configured server origin. */
object Shortcuts {
    fun update(context: Context) {
        val origin = UrlRules.normalizeOrigin(HubSettings.from(context).serverUrl) ?: return
        val shortcuts = listOf(
            moduleShortcut(context, origin, StartModule.DASHBOARD, R.drawable.ic_shortcut_dashboard),
            moduleShortcut(context, origin, StartModule.MAIL, R.drawable.ic_shortcut_mail),
            moduleShortcut(context, origin, StartModule.CALENDAR, R.drawable.ic_shortcut_calendar),
            moduleShortcut(context, origin, StartModule.FILES, R.drawable.ic_shortcut_files),
            settingsShortcut(context)
        )
        ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
    }

    private fun moduleShortcut(
        context: Context,
        origin: String,
        module: StartModule,
        iconRes: Int
    ): ShortcutInfoCompat {
        val url = UrlRules.buildStartUrl(origin, module.path)
        val intent = Intent(context, LauncherActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(HubSettings.EXTRA_START_URL, url)
        }
        return ShortcutInfoCompat.Builder(context, module.id)
            .setShortLabel(context.getString(module.labelRes))
            .setLongLabel(context.getString(module.labelRes))
            .setIcon(IconCompat.createWithResource(context, iconRes))
            .setIntent(intent)
            .build()
    }

    private fun settingsShortcut(context: Context): ShortcutInfoCompat {
        val intent = Intent(context, SetupActivity::class.java).apply {
            action = HubSettings.ACTION_SETTINGS
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return ShortcutInfoCompat.Builder(context, "settings")
            .setShortLabel(context.getString(R.string.shortcut_settings))
            .setLongLabel(context.getString(R.string.shortcut_settings))
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_settings))
            .setIntent(intent)
            .build()
    }
}
