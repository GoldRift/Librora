package com.goldrift.librora.data.extensions

import com.goldrift.librora.core.network.SharedHttpClient
import com.goldrift.librora.core.network.UrlValidation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.Closeable
import java.io.IOException
import java.io.InputStream

interface RepoTransport {
    suspend fun open(url: String): RepoResponse
}

interface RepoResponse : Closeable {
    val stream: InputStream
}

class OkHttpRepoTransport(
    private val client: OkHttpClient = SharedHttpClient.create(),
    private val urlPolicy: RepoUrlPolicy = RepoUrlPolicy(),
) : RepoTransport {

    override suspend fun open(url: String): RepoResponse = withContext(Dispatchers.IO) {
        var current = when (val validation = urlPolicy.validate(url)) {
            is UrlValidation.Valid -> validation.url
            is UrlValidation.Refused -> throw IOException(REFUSED_MESSAGE)
        }
        val visited = mutableSetOf<String>()
        var redirects = 0
        var opened: RepoResponse? = null
        while (opened == null) {
            if (!visited.add(current.toString())) throw IOException(REFUSED_MESSAGE)
            val request = Request.Builder().url(current).get().build()
            val response = client.newCall(request).execute()
            if (response.code in REDIRECT_CODES) {
                var next: okhttp3.HttpUrl? = null
                response.use {
                    val location = it.header("Location") ?: throw IOException(REFUSED_MESSAGE)
                    if (redirects >= MAX_REDIRECTS) throw IOException(REFUSED_MESSAGE)
                    val resolved = current.resolve(location) ?: throw IOException(REFUSED_MESSAGE)
                    when (urlPolicy.validate(resolved.toString())) {
                        is UrlValidation.Valid -> Unit
                        is UrlValidation.Refused -> throw IOException(REFUSED_MESSAGE)
                    }
                    redirects++
                    next = resolved
                }
                current = next ?: throw IOException(REFUSED_MESSAGE)
            } else if (response.code !in 200..299) {
                response.close()
                throw IOException(REFUSED_MESSAGE)
            } else {
                opened = OkHttpRepoResponse(response, response.body.byteStream())
            }
        }
        opened ?: throw IOException(REFUSED_MESSAGE)
    }

    private class OkHttpRepoResponse(
        private val response: Response,
        override val stream: InputStream,
    ) : RepoResponse {
        override fun close() {
            try {
                stream.close()
            } finally {
                response.close()
            }
        }
    }

    private companion object {
        const val MAX_REDIRECTS = 5
        const val REFUSED_MESSAGE = "Repository request refused"
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}
