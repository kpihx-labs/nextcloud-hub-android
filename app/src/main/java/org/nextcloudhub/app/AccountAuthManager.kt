package org.nextcloudhub.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.Base64

data class LoginFlowStart(
    val loginUrl: String,
    val pollEndpoint: String,
    val token: String
)

data class LoginFlowCredentials(
    val server: String,
    val loginName: String,
    val appPassword: String
)

sealed interface LoginFlowStartOutcome {
    data class Success(val start: LoginFlowStart) : LoginFlowStartOutcome
    data class Failure(val detail: String) : LoginFlowStartOutcome
}

sealed interface LoginFlowPollOutcome {
    data object Pending : LoginFlowPollOutcome
    data class Success(val credentials: LoginFlowCredentials) : LoginFlowPollOutcome
    data class Failure(val detail: String) : LoginFlowPollOutcome
}

sealed interface CredentialCheckOutcome {
    data object Valid : CredentialCheckOutcome
    data object Unauthorized : CredentialCheckOutcome
    data class HttpError(val code: Int) : CredentialCheckOutcome
    data class NetworkError(val detail: String) : CredentialCheckOutcome
    data object InvalidOrigin : CredentialCheckOutcome
}

/**
 * Nextcloud Login Flow v2 client plus app-password validation.
 * All parsing lives in pure functions so it can be exercised in JVM unit tests.
 */
object AccountAuthManager {
    private val json = Json { ignoreUnknownKeys = true }

    fun startLoginFlow(originInput: String): LoginFlowStartOutcome {
        val origin = UrlRules.normalizeOrigin(originInput)
            ?: return LoginFlowStartOutcome.Failure("invalid_origin")
        return try {
            val response = Http.postJson(
                url = UrlRules.loginFlowStartUrl(origin),
                body = "{}",
                headers = mapOf("Accept" to "application/json")
            )
            if (response.code !in 200..299) {
                return LoginFlowStartOutcome.Failure("HTTP ${response.code}")
            }
            val start = parseLoginFlowStart(response.body)
                ?: return LoginFlowStartOutcome.Failure("invalid_response")
            LoginFlowStartOutcome.Success(start)
        } catch (e: Exception) {
            LoginFlowStartOutcome.Failure(e.message ?: "network_error")
        }
    }

    fun pollLoginFlow(pollEndpoint: String, token: String): LoginFlowPollOutcome {
        if (!pollEndpoint.startsWith("https://", ignoreCase = true)) {
            return LoginFlowPollOutcome.Failure("insecure_poll_endpoint")
        }
        if (token.isBlank()) return LoginFlowPollOutcome.Failure("missing_token")
        return try {
            val response = Http.postForm(
                url = pollEndpoint,
                form = mapOf("token" to token),
                headers = mapOf("Accept" to "application/json")
            )
            when {
                response.code == 404 -> LoginFlowPollOutcome.Pending
                response.code in 200..299 -> {
                    val credentials = parseLoginFlowCredentials(response.body)
                        ?: return LoginFlowPollOutcome.Failure("invalid_response")
                    LoginFlowPollOutcome.Success(credentials)
                }
                else -> LoginFlowPollOutcome.Failure("HTTP ${response.code}")
            }
        } catch (e: Exception) {
            LoginFlowPollOutcome.Failure(e.message ?: "network_error")
        }
    }

    /** Validates username + app password against the OCS notifications endpoint. */
    fun validateCredentials(
        originInput: String,
        loginName: String,
        appPassword: String
    ): CredentialCheckOutcome {
        val origin = UrlRules.normalizeOrigin(originInput)
            ?: return CredentialCheckOutcome.InvalidOrigin
        if (loginName.isBlank() || appPassword.isBlank()) {
            return CredentialCheckOutcome.Unauthorized
        }
        return try {
            val response = Http.get(
                url = UrlRules.notificationsUrl(origin),
                headers = ocsHeaders(loginName, appPassword)
            )
            when {
                response.code in 200..299 -> CredentialCheckOutcome.Valid
                response.code == 401 || response.code == 403 -> CredentialCheckOutcome.Unauthorized
                else -> CredentialCheckOutcome.HttpError(response.code)
            }
        } catch (e: Exception) {
            CredentialCheckOutcome.NetworkError(e.message ?: e.javaClass.simpleName)
        }
    }

    fun ocsHeaders(loginName: String, appPassword: String): Map<String, String> = mapOf(
        "Authorization" to basicAuthHeader(loginName, appPassword),
        "OCS-APIRequest" to "true",
        "Accept" to "application/json"
    )

    fun basicAuthHeader(loginName: String, appPassword: String): String {
        val raw = "$loginName:$appPassword".toByteArray(Charsets.UTF_8)
        return "Basic " + Base64.getEncoder().encodeToString(raw)
    }

    fun parseLoginFlowStart(body: String): LoginFlowStart? = runCatching {
        val root = json.parseToJsonElement(body) as? JsonObject ?: return null
        val poll = root["poll"] as? JsonObject ?: return null
        val token = poll.string("token") ?: return null
        val endpoint = poll.string("endpoint") ?: return null
        val login = root.string("login") ?: return null
        if (token.isBlank() || endpoint.isBlank() || login.isBlank()) return null
        LoginFlowStart(loginUrl = login, pollEndpoint = endpoint, token = token)
    }.getOrNull()

    fun parseLoginFlowCredentials(body: String): LoginFlowCredentials? = runCatching {
        val root = json.parseToJsonElement(body) as? JsonObject ?: return null
        val server = root.string("server") ?: return null
        val loginName = root.string("loginName") ?: return null
        val appPassword = root.string("appPassword") ?: return null
        if (server.isBlank() || loginName.isBlank() || appPassword.isBlank()) return null
        LoginFlowCredentials(server = server, loginName = loginName, appPassword = appPassword)
    }.getOrNull()

    private fun JsonObject.string(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return primitive.contentOrNull
    }
}
