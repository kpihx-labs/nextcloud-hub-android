package org.nextcloudhub.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ServerVerifierTest {
    private val packageName = "org.nextcloudhub.app"
    private val fingerprint = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:" +
        "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"

    @Test
    fun parsesNextcloudStatus() {
        val body = """{"installed":true,"version":"31.0.2.1","versionstring":"31.0.2","edition":""}"""
        val camelBody = """{"installed":true,"version":"31.0.2.1","versionString":"31.0.2","edition":""}"""
        assertEquals("31.0.2", ServerVerifier.parseVersionString(body))
        assertEquals("31.0.2", ServerVerifier.parseVersionString(camelBody))
        assertEquals(null, ServerVerifier.parseVersionString("{}"))
        assertEquals(null, ServerVerifier.parseVersionString("not json"))
    }

    @Test
    fun checkStatusSuccessAndFailures() {
        val okFetcher = HttpFetcher { url ->
            assertEquals("https://cloud.example.com/status.php", url)
            HttpResponse(200, """{"versionString":"31.0.2"}""")
        }
        assertEquals(
            StatusOutcome.Success("31.0.2"),
            ServerVerifier.checkStatus("https://cloud.example.com", okFetcher)
        )
        assertEquals(
            StatusOutcome.HttpsRequired,
            ServerVerifier.checkStatus("http://cloud.example.com", okFetcher)
        )
        assertEquals(
            StatusOutcome.InvalidUrl,
            ServerVerifier.checkStatus("not a url", okFetcher)
        )
        assertEquals(
            StatusOutcome.NoVersion,
            ServerVerifier.checkStatus("https://cloud.example.com", HttpFetcher { HttpResponse(200, "{}") })
        )
        assertEquals(
            StatusOutcome.HttpError(503),
            ServerVerifier.checkStatus("https://cloud.example.com", HttpFetcher { HttpResponse(503, "") })
        )
        assertTrue(
            ServerVerifier.checkStatus("https://cloud.example.com", HttpFetcher { throw IOException("offline") })
                is StatusOutcome.NetworkError
        )
    }

    @Test
    fun verifyAssetLinksFromServer() {
        val snippet = AssetLinks.buildSnippet(packageName, fingerprint)
        val fetcher = HttpFetcher { url ->
            assertEquals("https://cloud.example.com/.well-known/assetlinks.json", url)
            HttpResponse(200, snippet)
        }
        assertEquals(
            AssetLinksCheckOutcome.Verified("https://cloud.example.com", fingerprint),
            ServerVerifier.verifyAssetLinks("https://cloud.example.com", packageName, fingerprint, fetcher)
        )
        assertEquals(
            AssetLinksCheckOutcome.Mismatch("fingerprint_mismatch"),
            ServerVerifier.verifyAssetLinks("https://cloud.example.com", packageName, "00:11", fetcher)
        )
        assertEquals(
            AssetLinksCheckOutcome.HttpError(404),
            ServerVerifier.verifyAssetLinks(
                "https://cloud.example.com", packageName, fingerprint,
                HttpFetcher { HttpResponse(404, "") }
            )
        )
        assertEquals(
            AssetLinksCheckOutcome.NeedsServerUrl,
            ServerVerifier.verifyAssetLinks("", packageName, fingerprint, fetcher)
        )
        assertTrue(
            ServerVerifier.verifyAssetLinks(
                "https://cloud.example.com", packageName, fingerprint,
                HttpFetcher { throw IOException("timeout") }
            ) is AssetLinksCheckOutcome.NetworkError
        )
    }
}
