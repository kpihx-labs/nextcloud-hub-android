package org.nextcloudhub.app

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat

/** Publishes dynamic long-press launcher shortcuts for the configured server origin. */
object Shortcuts {
    fun update(context: Context) {
        val origin = UrlRules.normalizeOrigin(HubSettings.from(context).serverUrl)
        // Android / OneUI launchers display at most 4 shortcuts; keep Settings always in the top 4.
        val shortcuts = if (origin != null) {
            listOf(
                moduleShortcut(context, origin, StartModule.MAIL, R.drawable.ic_shortcut_mail, rank = 0),
                moduleShortcut(context, origin, StartModule.CALENDAR, R.drawable.ic_shortcut_calendar, rank = 1),
                moduleShortcut(context, origin, StartModule.FILES, R.drawable.ic_shortcut_files, rank = 2),
                settingsShortcut(context, rank = 3)
            )
        } else {
            listOf(settingsShortcut(context, rank = 0))
        }
        ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
    }

    private fun moduleShortcut(
        context: Context,
        origin: String,
        module: StartModule,
        iconRes: Int,
        rank: Int
    ): ShortcutInfoCompat {
        val url = UrlRules.buildStartUrl(origin, module.path)
        val intent = HubLauncher.shortcutIntent(context, url).apply {
            action = Intent.ACTION_VIEW
        }
        return ShortcutInfoCompat.Builder(context, module.id)
            .setShortLabel(context.getString(module.labelRes))
            .setLongLabel(context.getString(module.labelRes))
            .setIcon(IconCompat.createWithResource(context, iconRes))
            .setRank(rank)
            .setIntent(intent)
            .build()
    }

    private fun settingsShortcut(context: Context, rank: Int): ShortcutInfoCompat {
        val intent = Intent(context, SetupActivity::class.java).apply {
            action = HubSettings.ACTION_SETTINGS
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return ShortcutInfoCompat.Builder(context, "settings")
            .setShortLabel(context.getString(R.string.shortcut_settings))
            .setLongLabel(context.getString(R.string.shortcut_settings))
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_settings))
            .setRank(rank)
            .setIntent(intent)
            .build()
    }
}
