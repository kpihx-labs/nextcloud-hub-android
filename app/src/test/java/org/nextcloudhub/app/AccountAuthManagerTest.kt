package org.nextcloudhub.app

import okhttp3.Request
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class AccountAuthManagerTest {
    private val origin = "https://cloud.example.com"

    private val startBody = """
        {
          "poll": {
            "token": "poll-token-123",
            "endpoint": "https://cloud.example.com/index.php/login/v2/poll"
          },
          "login": "https://cloud.example.com/login/v2/flow/abc"
        }
    """.trimIndent()

    private val grantBody = """
        {
          "server": "https://cloud.example.com",
          "loginName": "alice",
          "appPassword": "abcd-efgh-ijkl-mnop"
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

    private fun bodyOf(request: Request): String {
        val body = request.body ?: return ""
        val buffer = Buffer()
        body.writeTo(buffer)
        return buffer.readUtf8()
    }

    @Test
    fun parsesLoginFlowStartAndGrant() {
        val start = AccountAuthManager.parseLoginFlowStart(startBody)
        assertEquals("https://cloud.example.com/login/v2/flow/abc", start?.loginUrl)
        assertEquals("poll-token-123", start?.token)
        assertEquals("https://cloud.example.com/index.php/login/v2/poll", start?.pollEndpoint)

        val grant = AccountAuthManager.parseLoginFlowCredentials(grantBody)
        assertEquals("alice", grant?.loginName)
        assertEquals("abcd-efgh-ijkl-mnop", grant?.appPassword)
        assertEquals(origin, grant?.server)

        assertNull(AccountAuthManager.parseLoginFlowStart("{}"))
        assertNull(AccountAuthManager.parseLoginFlowCredentials("{}"))
    }

    @Test
    fun buildsOcsEndpointsAndBasicAuthHeaders() {
        assertEquals("$origin/index.php/login/v2", UrlRules.loginFlowStartUrl(origin))
        assertEquals(
            "$origin/ocs/v2.php/apps/notifications/api/v2/notifications?format=json",
            UrlRules.notificationsUrl(origin)
        )
        assertEquals(
            "$origin/ocs/v2.php/apps/notifications/api/v2/notifications/42",
            UrlRules.notificationReadUrl(origin, "42")
        )
        assertEquals(
            "Basic YWxpY2U6c2VjcmV0",
            AccountAuthManager.basicAuthHeader("alice", "secret")
        )
        val headers = AccountAuthManager.ocsHeaders("alice", "secret")
        assertEquals("true", headers["OCS-APIRequest"])
        assertEquals("application/json", headers["Accept"])
        assertEquals("Basic YWxpY2U6c2VjcmV0", headers["Authorization"])
    }

    @Test
    fun startsAndPollsLoginFlowUntilGrant() {
        fakeResponse = { request ->
            assertEquals("POST", request.method)
            assertEquals("$origin/index.php/login/v2", request.url.toString())
            assertEquals("{}", bodyOf(request))
            assertEquals("application/json", request.header("Accept"))
            HttpResponse(200, startBody)
        }
        val start = AccountAuthManager.startLoginFlow(origin)
        assertTrue(start is LoginFlowStartOutcome.Success)
        val flow = (start as LoginFlowStartOutcome.Success).start
        assertEquals("poll-token-123", flow.token)

        fakeResponse = { request ->
            assertEquals("POST", request.method)
            assertEquals(flow.pollEndpoint, request.url.toString())
            assertEquals("token=${flow.token}", bodyOf(request))
            HttpResponse(404, "")
        }
        assertEquals(
            LoginFlowPollOutcome.Pending,
            AccountAuthManager.pollLoginFlow(flow.pollEndpoint, flow.token)
        )

        fakeResponse = { request ->
            assertEquals("POST", request.method)
            HttpResponse(200, grantBody)
        }
        val granted = AccountAuthManager.pollLoginFlow(flow.pollEndpoint, flow.token)
        assertTrue(granted is LoginFlowPollOutcome.Success)
        val credentials = (granted as LoginFlowPollOutcome.Success).credentials
        assertEquals("alice", credentials.loginName)
        assertEquals("abcd-efgh-ijkl-mnop", credentials.appPassword)
        assertEquals(origin, credentials.server)
    }

    @Test
    fun validatesCredentialsAgainstOcsNotifications() {
        fakeResponse = { request ->
            assertEquals("GET", request.method)
            assertEquals(UrlRules.notificationsUrl(origin), request.url.toString())
            assertEquals("true", request.header("OCS-APIRequest"))
            assertEquals("Basic YWxpY2U6cGFzcw==", request.header("Authorization"))
            HttpResponse(200, """{"ocs":{"meta":{"status":"ok","statuscode":200},"data":[]}}""")
        }
        assertEquals(
            CredentialCheckOutcome.Valid,
            AccountAuthManager.validateCredentials(origin, "alice", "pass")
        )

        fakeResponse = { HttpResponse(401, "") }
        assertEquals(
            CredentialCheckOutcome.Unauthorized,
            AccountAuthManager.validateCredentials(origin, "alice", "wrong")
        )

        fakeResponse = { HttpResponse(503, "") }
        assertEquals(
            CredentialCheckOutcome.HttpError(503),
            AccountAuthManager.validateCredentials(origin, "alice", "pass")
        )

        fakeResponse = { throw IOException("offline") }
        assertTrue(
            AccountAuthManager.validateCredentials(origin, "alice", "pass")
                is CredentialCheckOutcome.NetworkError
        )
    }

    @Test
    fun rejectsInsecureOriginsAndPollEndpoints() {
        fakeResponse = { throw AssertionError("Must not perform HTTP for invalid input") }
        assertEquals(
            LoginFlowStartOutcome.Failure("invalid_origin"),
            AccountAuthManager.startLoginFlow("http://cloud.example.com")
        )
        assertEquals(
            LoginFlowPollOutcome.Failure("insecure_poll_endpoint"),
            AccountAuthManager.pollLoginFlow("http://cloud.example.com/poll", "token")
        )
        assertEquals(
            CredentialCheckOutcome.InvalidOrigin,
            AccountAuthManager.validateCredentials("not a url", "alice", "pass")
        )
    }

    @Test
    fun sendsDeleteWithOcsHeadersWhenMarkingRead() {
        fakeResponse = { request ->
            assertEquals("DELETE", request.method)
            assertEquals(UrlRules.notificationReadUrl(origin, "3298"), request.url.toString())
            assertEquals("true", request.header("OCS-APIRequest"))
            assertEquals("Basic YWxpY2U6c2VjcmV0", request.header("Authorization"))
            HttpResponse(200, """{"ocs":{"meta":{"status":"ok"}}}""")
        }
        val response = Http.delete(
            UrlRules.notificationReadUrl(origin, "3298"),
            AccountAuthManager.ocsHeaders("alice", "secret")
        )
        assertEquals(200, response.code)
    }
}
