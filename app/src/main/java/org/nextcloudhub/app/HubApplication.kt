package org.nextcloudhub.app

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate

class HubApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AppCompatDelegate.setDefaultNightMode(HubSettings.from(this).themeMode.nightMode)
        NotificationPoller.createChannels(this)
        NotificationScheduler.schedule(this)
        Shortcuts.update(this)
    }
}
