package org.nextcloudhub.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

data class HttpResponse(val code: Int, val body: String)

fun interface HttpFetcher {
    @Throws(IOException::class)
    fun get(url: String): HttpResponse
}

/** Network fetcher. Set [followRedirects] to false for strict asset-links verification. */
class OkHttpFetcher(followRedirects: Boolean = true) : HttpFetcher {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .followRedirects(followRedirects)
        .followSslRedirects(followRedirects)
        .build()

    override fun get(url: String): HttpResponse {
        val request = Request.Builder().url(url).get().build()
        client.newCall(request).execute().use { response ->
            return HttpResponse(response.code, response.body?.string().orEmpty())
        }
    }
}

sealed interface StatusOutcome {
    data class Success(val versionString: String) : StatusOutcome
    data object HttpsRequired : StatusOutcome
    data object InvalidUrl : StatusOutcome
    data object NoVersion : StatusOutcome
    data class HttpError(val code: Int) : StatusOutcome
    data class NetworkError(val detail: String) : StatusOutcome
}

sealed interface AssetLinksCheckOutcome {
    data class Verified(val origin: String, val fingerprint: String) : AssetLinksCheckOutcome
    data class Mismatch(val reason: String) : AssetLinksCheckOutcome
    data class HttpError(val code: Int) : AssetLinksCheckOutcome
    data class NetworkError(val detail: String) : AssetLinksCheckOutcome
    data object NeedsServerUrl : AssetLinksCheckOutcome
}

/** Server diagnostics with an injectable fetcher so all logic is JVM-unit-testable. */
object ServerVerifier {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseVersionString(body: String): String? = runCatching {
        val obj = json.parseToJsonElement(body).jsonObject
        (obj["versionstring"] ?: obj["versionString"] ?: obj["version"])
            ?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
    }.getOrNull()

    fun checkStatus(originInput: String, fetcher: HttpFetcher): StatusOutcome {
        if (UrlRules.isPlainHttp(originInput)) return StatusOutcome.HttpsRequired
        val origin = UrlRules.normalizeOrigin(originInput) ?: return StatusOutcome.InvalidUrl
        return try {
            val response = fetcher.get(UrlRules.statusUrl(origin))
            if (response.code !in 200..299) {
                StatusOutcome.HttpError(response.code)
            } else {
                val version = parseVersionString(response.body)
                if (version != null) StatusOutcome.Success(version) else StatusOutcome.NoVersion
            }
        } catch (e: Exception) {
            StatusOutcome.NetworkError(e.message ?: e.javaClass.simpleName)
        }
    }

    fun verifyAssetLinks(
        originInput: String,
        packageName: String,
        sha256Fingerprint: String,
        fetcher: HttpFetcher
    ): AssetLinksCheckOutcome {
        val origin = UrlRules.normalizeOrigin(originInput)
            ?: return AssetLinksCheckOutcome.NeedsServerUrl
        return try {
            val response = fetcher.get(UrlRules.assetLinksUrl(origin))
            if (response.code !in 200..299) {
                AssetLinksCheckOutcome.HttpError(response.code)
            } else {
                when (val result = AssetLinks.verify(response.body, packageName, sha256Fingerprint)) {
                    is AssetLinksOutcome.Verified ->
                        AssetLinksCheckOutcome.Verified(origin, result.fingerprint)
                    is AssetLinksOutcome.Mismatch ->
                        AssetLinksCheckOutcome.Mismatch(result.reason)
                    is AssetLinksOutcome.Error ->
                        AssetLinksCheckOutcome.Mismatch(result.detail)
                }
            }
        } catch (e: Exception) {
            AssetLinksCheckOutcome.NetworkError(e.message ?: e.javaClass.simpleName)
        }
    }
}
