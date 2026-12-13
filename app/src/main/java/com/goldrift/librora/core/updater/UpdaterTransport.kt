package com.goldrift.librora.core.updater

import com.goldrift.librora.core.network.SharedHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

interface UpdaterTransport {
    suspend fun fetch(url: String): UpdaterFetch
}

data class UpdaterFetch(val bytes: ByteArray, val contentLength: Long)

class OkHttpUpdaterTransport(
    private val client: OkHttpClient = SharedHttpClient.create(),
) : UpdaterTransport {

    override suspend fun fetch(url: String): UpdaterFetch = withContext(Dispatchers.IO) {
        var current = url.toHttpUrlOrNull() ?: throw IOException("Invalid updater URL")
        if (!current.isHttps) throw IOException("Invalid updater URL")
        val visited = mutableSetOf<String>()
        var redirects = 0
        var fetched: UpdaterFetch? = null
        while (true) {
            if (!visited.add(current.toString())) throw IOException("Updater redirect refused")
            var next: HttpUrl? = null
            var result: UpdaterFetch? = null
            val request = Request.Builder().url(current).get().build()
            client.newCall(request).execute().use { response ->
                if (response.code in REDIRECT_CODES) {
                    val location = response.header("Location")
                        ?: throw IOException("HTTP ${response.code}")
                    if (redirects >= MAX_REDIRECTS) throw IOException("Updater redirect refused")
                    val resolved = current.resolve(location)
                        ?: throw IOException("Updater redirect refused")
                    if (!UpdaterRedirectAllowlist.allows(resolved.toString())) {
                        throw IOException("Updater redirect refused")
                    }
                    redirects++
                    next = resolved
                } else if (response.code !in 200..299) {
                    throw IOException("HTTP ${response.code}")
                } else {
                    val bytes = response.body.bytes()
                    val contentLength = response.header("Content-Length")?.toLongOrNull()
                        ?: bytes.size.toLong()
                    result = UpdaterFetch(bytes, contentLength)
                }
            }
            if (result != null) {
                fetched = result
                break
            }
            current = next ?: throw IOException("Updater redirect refused")
        }
        fetched ?: throw IOException("Updater redirect refused")
    }

    private companion object {
        const val MAX_REDIRECTS = 5
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}
