package com.goldrift.librora.data.download

import com.goldrift.librora.core.network.HttpRequest
import com.goldrift.librora.core.network.SharedHttpClient
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** A response whose body is a live stream. The caller owns [body] and must close it. */
data class DownloadStreamResponse(
    val url: String,
    val status: Int,
    val headers: Map<String, String>,
    val body: InputStream,
) {
    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}

/**
 * A byte-stream transport. [com.goldrift.librora.core.network.HttpTransport] buffers the whole body
 * into a String, which an audiobook download cannot do.
 */
interface DownloadTransport {
    suspend fun open(request: HttpRequest): DownloadStreamResponse
}

class OkHttpDownloadTransport(
    // No whole-call timeout: a large file legitimately streams for minutes. The read timeout
    // still bounds a stalled connection, and the engine owns overall retry policy.
    private val client: OkHttpClient = SharedHttpClient.create(callTimeout = false),
) : DownloadTransport {
    override suspend fun open(request: HttpRequest): DownloadStreamResponse =
        withContext(Dispatchers.IO) {
            val httpRequest = Request.Builder()
                .url(request.url)
                .method(request.method, null)
                .apply { request.headers.forEach { (name, value) -> header(name, value) } }
                .build()
            val call = client.newCall(httpRequest)
            val response = call.execute()
            DownloadStreamResponse(
                url = response.request.url.toString(),
                status = response.code,
                headers = response.headers.toMultimap().mapValues { it.value.first() },
                // Closing this stream closes the response and releases the connection.
                body = response.body.byteStream(),
            )
        }
}
