package org.nextcloudhub.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HubLauncherTest {
    private val origin = "https://cloud.example.com"

    @Test
    fun acceptsOnlyHttpsSameOriginTargets() {
        assertTrue(HubLauncher.isSameOrigin("$origin/apps/mail/#/box/5/message/3298", origin))
        assertTrue(HubLauncher.isSameOrigin(origin, origin))
        assertTrue(HubLauncher.isSameOrigin("https://CLOUD.EXAMPLE.COM:8443/apps/files/", "https://cloud.example.com:8443"))
        assertFalse(HubLauncher.isSameOrigin("http://cloud.example.com/apps/files/", origin))
        assertFalse(HubLauncher.isSameOrigin("https://other.example.org/apps/files/", origin))
        assertFalse(HubLauncher.isSameOrigin("https://cloud.example.com:8443/apps/files/", origin))
        assertFalse(HubLauncher.isSameOrigin("not a url", origin))
    }

    @Test
    fun defaultsToEmbeddedWebViewAndRealtimeSync() {
        assertEquals(DisplayEngine.NATIVE_WEBVIEW, DisplayEngine.from(null))
        assertEquals(DisplayEngine.NATIVE_WEBVIEW, DisplayEngine.from("unknown"))
        assertEquals(DisplayEngine.TWA, DisplayEngine.from("twa"))
        assertEquals(SyncInterval.REALTIME, SyncInterval.from(null))
        assertEquals(SyncInterval.REALTIME, SyncInterval.from("realtime"))
        assertEquals(SyncInterval.FAST, SyncInterval.from("fast"))
        assertEquals(SyncInterval.STANDARD, SyncInterval.from("standard"))
        assertEquals(SyncInterval.OFF, SyncInterval.from("off"))
        assertEquals(1L, SyncInterval.FAST.minutes)
        assertEquals(15L, SyncInterval.STANDARD.minutes)
        assertEquals(0L, SyncInterval.OFF.minutes)
    }
}
