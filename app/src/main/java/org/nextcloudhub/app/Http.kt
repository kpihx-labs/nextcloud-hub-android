package org.nextcloudhub.app

import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** Small shared synchronous HTTP helper built on OkHttp for OCS and Login Flow v2. */
object Http {
    /** Optional transport override used by JVM unit tests; null uses OkHttp. */
    fun interface Transport {
        fun execute(request: Request): HttpResponse
    }

    @Volatile
    var transport: Transport? = null

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    fun get(url: String, headers: Map<String, String> = emptyMap()): HttpResponse =
        execute(
            Request.Builder().url(url).get().apply {
                headers.forEach { (key, value) -> header(key, value) }
            }.build()
        )

    fun postJson(
        url: String,
        body: String,
        headers: Map<String, String> = emptyMap()
    ): HttpResponse {
        val requestBody = body.toRequestBody("application/json; charset=utf-8".toMediaType())
        return execute(
            Request.Builder().url(url).post(requestBody).apply {
                headers.forEach { (key, value) -> header(key, value) }
            }.build()
        )
    }

    fun postForm(
        url: String,
        form: Map<String, String>,
        headers: Map<String, String> = emptyMap()
    ): HttpResponse {
        val builder = FormBody.Builder()
        form.forEach { (key, value) -> builder.add(key, value) }
        return execute(
            Request.Builder().url(url).post(builder.build()).apply {
                headers.forEach { (key, value) -> header(key, value) }
            }.build()
        )
    }

    fun delete(url: String, headers: Map<String, String> = emptyMap()): HttpResponse =
        execute(
            Request.Builder().url(url).delete().apply {
                headers.forEach { (key, value) -> header(key, value) }
            }.build()
        )

    private fun execute(request: Request): HttpResponse =
        (transport ?: defaultTransport).execute(request)

    private val defaultTransport = Transport { request ->
        client.newCall(request).execute().use { response ->
            HttpResponse(response.code, response.body?.string().orEmpty())
        }
    }
}
