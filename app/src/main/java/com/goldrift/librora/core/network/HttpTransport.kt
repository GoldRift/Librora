package com.goldrift.librora.core.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class HttpRequest(
    val url: String,
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    /** Media type of [body]. API calls need form encoding or JSON; page fetches keep the default. */
    val contentType: String? = null,
)

data class HttpResponse(
    val url: String,
    val status: Int,
    val headers: Map<String, String>,
    val body: String,
)

interface HttpTransport {
    suspend fun execute(request: HttpRequest): HttpResponse
}

class OkHttpTransport(
    private val client: OkHttpClient = SharedHttpClient.create(),
) : HttpTransport {
    override suspend fun execute(request: HttpRequest): HttpResponse = withContext(Dispatchers.IO) {
        val body = request.body?.let { content ->
            // Encoding the bytes here keeps the declared media type exact; OkHttp would otherwise
            // append "; charset=utf-8" to a form or JSON content type.
            content.toByteArray(Charsets.UTF_8)
                .toRequestBody(request.contentType?.toMediaType() ?: TEXT_MEDIA_TYPE)
        }
        val httpRequest = Request.Builder()
            .url(request.url)
            .method(request.method, body)
            .apply {
                request.headers.forEach { (name, value) -> header(name, value) }
            }
            .build()

        client.newCall(httpRequest).execute().use { response ->
            HttpResponse(
                url = response.request.url.toString(),
                status = response.code,
                headers = response.headers.toMultimap().mapValues { it.value.first() },
                body = response.body.string(),
            )
        }
    }
}

object SharedHttpClient {
    fun create(): OkHttpClient =
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .addInterceptor(USER_AGENT_INTERCEPTOR)
            .build()

    private val USER_AGENT_INTERCEPTOR = Interceptor { chain ->
        chain.proceed(
            chain.request().newBuilder()
                .header("User-Agent", UserAgent.VALUE)
                .build(),
        )
    }
}

private val TEXT_MEDIA_TYPE = "text/plain; charset=utf-8".toMediaType()
