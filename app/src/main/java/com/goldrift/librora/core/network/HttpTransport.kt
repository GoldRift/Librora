package com.goldrift.librora.core.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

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
    const val DEFAULT_REQUEST_TIMEOUT_SECONDS = 30

    private const val CONNECT_TIMEOUT_SECONDS = 10L

    /**
     * Every call is bounded. Page fetches also get a whole-call timeout so a trickling body or a
     * dead host cannot hold a request attempt (and its rate-limit permits) open indefinitely;
     * [callTimeout] = false is for file downloads, whose total length is the file's, not a
     * request's. The read timeout still bounds the gap between chunks there.
     */
    fun create(
        requestTimeoutSeconds: Int = DEFAULT_REQUEST_TIMEOUT_SECONDS,
        callTimeout: Boolean = true,
    ): OkHttpClient {
        require(requestTimeoutSeconds > 0) { "requestTimeoutSeconds must be positive" }
        return OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(requestTimeoutSeconds.toLong(), TimeUnit.SECONDS)
            .writeTimeout(requestTimeoutSeconds.toLong(), TimeUnit.SECONDS)
            .apply {
                if (callTimeout) {
                    callTimeout(requestTimeoutSeconds.toLong(), TimeUnit.SECONDS)
                }
            }
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .addInterceptor(USER_AGENT_INTERCEPTOR)
            .build()
    }

    private val USER_AGENT_INTERCEPTOR = Interceptor { chain ->
        chain.proceed(
            chain.request().newBuilder()
                .header("User-Agent", UserAgent.VALUE)
                .build(),
        )
    }
}

private val TEXT_MEDIA_TYPE = "text/plain; charset=utf-8".toMediaType()
