package org.nextcloudhub.app

import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class RealtimePushParserTest {
    private val origin = "https://cloud.example.com"

    private val capabilitiesBody = """
        {
          "ocs": {
            "meta": {"status": "ok", "statuscode": 200},
            "data": {
              "version": {"major": 31, "minor": 0},
              "capabilities": {
                "notify_push": {
                  "endpoints": {
                    "websocket": "wss://cloud.example.com/push/ws"
                  }
                },
                "foobar": {"enabled": true}
              }
            }
          }
        }
    """.trimIndent()

    @Before
    fun installTransport() {
        Http.transport = Http.Transport { request -> fakeResponse(request) }
    }

    @After
    fun clearTransport() {
        Http.transport = null
    }

    private var fakeResponse: (Request) -> HttpResponse = { HttpResponse(500, "") }

    @Test
    fun parsesNotifyPushWebsocketFromCapabilities() {
        assertEquals(
            "wss://cloud.example.com/push/ws",
            RealtimePushParser.parseCapabilitiesWebsocket(capabilitiesBody)
        )
        assertEquals(
            "$origin/ocs/v2.php/cloud/capabilities?format=json",
            RealtimePushParser.capabilitiesUrl(origin)
        )
        assertEquals(
            "wss://cloud.example.com:8443/push/ws",
            RealtimePushParser.parseCapabilitiesWebsocket(
                """{"ocs":{"data":{"capabilities":{"notify_push":{"endpoints":{
                   "websocket":"wss://cloud.example.com:8443/"
                }}}}}}"""
            )
        )
    }

    @Test
    fun rejectsMissingOrInsecureWebsocketEndpoints() {
        assertNull(RealtimePushParser.parseCapabilitiesWebsocket("{}"))
        assertNull(RealtimePushParser.parseCapabilitiesWebsocket("not json"))
        assertNull(
            RealtimePushParser.parseCapabilitiesWebsocket(
                """{"ocs":{"data":{"capabilities":{"notify_push":{"endpoints":{}}}}}}"""
            )
        )
        assertNull(
            RealtimePushParser.parseCapabilitiesWebsocket(
                """{"ocs":{"data":{"capabilities":{"notify_push":{"endpoints":{
                   "websocket":"ws://cloud.example.com/push/ws"
                }}}}}}"""
            )
        )
        assertNull(RealtimePushParser.normalizeWebsocketEndpoint("https://cloud.example.com/push/ws"))
        assertNull(RealtimePushParser.normalizeWebsocketEndpoint("wss://user@cloud.example.com/push/ws"))
        assertNull(RealtimePushParser.normalizeWebsocketEndpoint("wss://cloud.example.com/push/ws?token=x"))
        assertNull(RealtimePushParser.normalizeWebsocketEndpoint("wss://"))
    }

    @Test
    fun discoversWebsocketWithOcsHeaders() {
        fakeResponse = { request ->
            assertEquals("GET", request.method)
            assertEquals(RealtimePushParser.capabilitiesUrl(origin), request.url.toString())
            assertEquals("true", request.header("OCS-APIRequest"))
            assertEquals("application/json", request.header("Accept"))
            assertEquals(
                AccountAuthManager.basicAuthHeader("alice", "app-secret"),
                request.header("Authorization")
            )
            HttpResponse(200, capabilitiesBody)
        }
        assertEquals(
            "wss://cloud.example.com/push/ws",
            RealtimePushParser.discoverWebsocketEndpoint(origin, "alice", "app-secret")
        )

        fakeResponse = { HttpResponse(404, "") }
        assertNull(RealtimePushParser.discoverWebsocketEndpoint(origin, "alice", "app-secret"))

        fakeResponse = { throw IOException("offline") }
        assertNull(RealtimePushParser.discoverWebsocketEndpoint(origin, "alice", "app-secret"))

        assertNull(RealtimePushParser.discoverWebsocketEndpoint("http://cloud.example.com", "a", "b"))
    }

    @Test
    fun classifiesOfficialNotifyPushFrames() {
        assertEquals(PushMessage.AUTHENTICATED, RealtimePushParser.classifyPushMessage("authenticated"))
        assertEquals(PushMessage.NOTIFICATION, RealtimePushParser.classifyPushMessage("notify_notification"))
        assertEquals(
            PushMessage.NOTIFICATION,
            RealtimePushParser.classifyPushMessage("notify_notification\n{\"type\":\"notification\"}")
        )
        assertTrue(RealtimePushParser.isSyncTrigger("event: notify_notification"))
        assertFalse(RealtimePushParser.isSyncTrigger("authenticated"))
        assertEquals(PushMessage.ERROR, RealtimePushParser.classifyPushMessage("err: invalid credentials"))
        assertEquals(PushMessage.UNKNOWN, RealtimePushParser.classifyPushMessage("hello"))
    }

    @Test
    fun reconnectBackoffFollowsExponentialScheduleCappedAtSixtySeconds() {
        assertEquals(2_000L, RealtimePushParser.reconnectDelayMillis(0))
        assertEquals(4_000L, RealtimePushParser.reconnectDelayMillis(1))
        assertEquals(8_000L, RealtimePushParser.reconnectDelayMillis(2))
        assertEquals(16_000L, RealtimePushParser.reconnectDelayMillis(3))
        assertEquals(32_000L, RealtimePushParser.reconnectDelayMillis(4))
        assertEquals(60_000L, RealtimePushParser.reconnectDelayMillis(5))
        assertEquals(60_000L, RealtimePushParser.reconnectDelayMillis(99))
        assertEquals(2_000L, RealtimePushParser.reconnectDelayMillis(-1))
    }

    @Test
    fun injectsRememberMeOnlyOnNextcloudLoginPages() {
        assertTrue(WebViewSession.shouldInjectRememberMe("$origin/index.php/login"))
        assertTrue(WebViewSession.shouldInjectRememberMe("$origin/login?redirect_url=%2Fapps%2Fdashboard%2F"))
        assertFalse(WebViewSession.shouldInjectRememberMe("$origin/index.php/login/v2/grant"))
        assertFalse(WebViewSession.shouldInjectRememberMe("$origin/apps/dashboard/"))
        assertFalse(WebViewSession.shouldInjectRememberMe(null))
        assertTrue(WebViewSession.REMEMBER_ME_JS.contains("input#remember_login"))
        assertTrue(WebViewSession.REMEMBER_ME_JS.contains("input[name=\"remember_login\"]"))
    }

    @Test
    fun foregroundServiceGuardFallsBackCleanlyWhenPromotionThrows() {
        var fallbackCalls = 0
        val ok = ForegroundServiceGuard.runStartForeground(
            promote = { /* succeeds */ },
            onRejected = { fallbackCalls++ }
        )
        assertTrue(ok)
        assertEquals(0, fallbackCalls)

        val rejected = ForegroundServiceGuard.runStartForeground(
            promote = { throw IllegalStateException("FGS start rejected by OS") },
            onRejected = { fallbackCalls++ }
        )
        assertFalse(rejected)
        assertEquals(1, fallbackCalls)
    }
}
