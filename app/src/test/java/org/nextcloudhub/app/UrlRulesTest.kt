package org.nextcloudhub.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UrlRulesTest {
    @Test
    fun normalizesValidHttpsOrigins() {
        assertEquals("https://cloud.example.com", UrlRules.normalizeOrigin("https://cloud.example.com"))
        assertEquals("https://cloud.example.com", UrlRules.normalizeOrigin("https://cloud.example.com/"))
        assertEquals("https://cloud.example.com", UrlRules.normalizeOrigin("  cloud.example.com  "))
        assertEquals("https://cloud.example.com", UrlRules.normalizeOrigin("https://CLOUD.EXAMPLE.COM"))
        assertEquals("https://cloud.example.com:8443", UrlRules.normalizeOrigin("https://cloud.example.com:8443"))
        assertEquals("https://cloud.example.com", UrlRules.normalizeOrigin("https://cloud.example.com:443"))
    }

    @Test
    fun rejectsNonHttpsAndNonOrigins() {
        assertNull(UrlRules.normalizeOrigin(""))
        assertNull(UrlRules.normalizeOrigin("http://cloud.example.com"))
        assertNull(UrlRules.normalizeOrigin("https://cloud.example.com/apps/files"))
        assertNull(UrlRules.normalizeOrigin("https://user:pass@cloud.example.com"))
        assertNull(UrlRules.normalizeOrigin("https://cloud.example.com?x=1"))
        assertNull(UrlRules.normalizeOrigin("https://cloud.example.com#frag"))
        assertNull(UrlRules.normalizeOrigin("ftp://cloud.example.com"))
        assertEquals(true, UrlRules.isPlainHttp("http://cloud.example.com"))
        assertEquals(false, UrlRules.isPlainHttp("https://cloud.example.com"))
    }

    @Test
    fun buildsDerivedEndpoints() {
        val origin = "https://cloud.example.com"
        assertEquals("$origin/status.php", UrlRules.statusUrl(origin))
        assertEquals("$origin/.well-known/assetlinks.json", UrlRules.assetLinksUrl(origin))
        assertEquals("$origin/remote.php/dav", UrlRules.davEndpoint(origin))
        assertEquals("davx5://cloud.example.com/remote.php/dav", UrlRules.davDeepLink(origin))
        assertEquals("davx5://cloud.example.com:8443/remote.php/dav",
            UrlRules.davDeepLink("https://cloud.example.com:8443"))
    }

    @Test
    fun resolvesModuleAndCustomPaths() {
        val origin = "https://cloud.example.com"
        assertEquals("$origin/apps/dashboard/", UrlRules.buildStartUrl(origin, StartModule.DASHBOARD.path))
        assertEquals("$origin/apps/spreed/", UrlRules.buildStartUrl(origin, StartModule.TALK.path))
        assertEquals("$origin/apps/custom/", UrlRules.buildStartUrl(origin, "apps/custom/"))
        assertEquals("/apps/notes/", UrlRules.normalizeCustomPath("/apps/notes/"))
        assertNull(UrlRules.normalizeCustomPath("apps/notes/"))
        assertNull(UrlRules.normalizeCustomPath("/apps/with space"))
    }
}
