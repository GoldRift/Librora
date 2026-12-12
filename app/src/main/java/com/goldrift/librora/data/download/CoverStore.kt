package com.goldrift.librora.data.download

import com.goldrift.librora.core.network.SharedHttpClient
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** A fetched cover body. The caller owns [body] and must consume and close it. */
data class CoverFetch(val contentType: String?, val body: InputStream)

/** Fetches one cover URL. A null result is any HTTP or IO failure; the body is never logged. */
fun interface CoverFetcher {
    suspend fun fetch(url: String): CoverFetch?
}

data class CoverDocument(val name: String, val uri: String)

/**
 * The `covers/` documents in the library folder. [writeCover] may throw [IOException] while
 * copying; the caller then deletes the partial document.
 */
interface CoverDocumentStore {
    suspend fun listCovers(): List<CoverDocument>

    suspend fun createCover(name: String, mimeType: String): String?

    suspend fun writeCover(uri: String, body: InputStream): Boolean

    suspend fun deleteCover(uri: String): Boolean
}

interface CoverStore {
    suspend fun fetchAndStore(url: String): String?

    suspend fun uriFor(url: String): String?

    suspend fun deleteFor(url: String)
}

/**
 * Persists one cover per URL as `<sha256 of url>.<ext>` in `covers/`. The subfolder carries no
 * library hash suffix and folder scans list the root only, so covers stay invisible to
 * reconciliation and import claiming.
 */
class DefaultCoverStore(
    private val fetcher: CoverFetcher,
    private val documents: CoverDocumentStore,
) : CoverStore {
    override suspend fun fetchAndStore(url: String): String? {
        if (!isHttps(url)) return null
        val prefix = "${sha256Hex(url)}."
        documents.listCovers().firstOrNull { it.name.startsWith(prefix) }?.let { return it.uri }

        val fetched = try {
            fetcher.fetch(url)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            null
        } ?: return null

        val (extension, mimeType) = extensionAndMimeType(fetched.contentType)
        val uri = try {
            documents.createCover("$prefix$extension", mimeType)
        } catch (cancelled: CancellationException) {
            fetched.body.use { }
            throw cancelled
        } catch (failure: Exception) {
            fetched.body.use { }
            null
        } ?: return null

        val written = try {
            fetched.body.use { raw ->
                documents.writeCover(uri, CappedInputStream(raw, MAX_COVER_BYTES))
            }
        } catch (cancelled: CancellationException) {
            runCatching { documents.deleteCover(uri) }
            throw cancelled
        } catch (failure: Exception) {
            false
        }
        if (!written) {
            runCatching { documents.deleteCover(uri) }
            return null
        }
        return uri
    }

    override suspend fun uriFor(url: String): String? {
        if (!isHttps(url)) return null
        val prefix = "${sha256Hex(url)}."
        return documents.listCovers().firstOrNull { it.name.startsWith(prefix) }?.uri
    }

    override suspend fun deleteFor(url: String) {
        try {
            uriFor(url)?.let { documents.deleteCover(it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // Best effort: a cover that cannot be removed must not fail the caller.
        }
    }

    private fun isHttps(url: String): Boolean {
        if (url.isBlank()) return false
        val uri = try {
            URI(url)
        } catch (failure: Exception) {
            return false
        }
        return uri.scheme.equals("https", ignoreCase = true) && uri.host != null
    }

    private fun extensionAndMimeType(contentType: String?): Pair<String, String> =
        when (contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)) {
            "image/png" -> "png" to "image/png"
            "image/webp" -> "webp" to "image/webp"
            "image/gif" -> "gif" to "image/gif"
            else -> "jpg" to "image/jpeg"
        }

    private fun sha256Hex(url: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private class CappedInputStream(
        input: InputStream,
        private val maxBytes: Long,
    ) : FilterInputStream(input) {
        private var total = 0L

        override fun read(): Int {
            val value = super.read()
            if (value >= 0) count(1)
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val read = super.read(buffer, offset, length)
            if (read > 0) count(read.toLong())
            return read
        }

        private fun count(bytes: Long) {
            total += bytes
            // The partial document is deleted by the caller, so aborting here is safe.
            if (total > maxBytes) throw IOException("The cover is too large to save.")
        }
    }

    private companion object {
        const val MAX_COVER_BYTES = 5L * 1024 * 1024
    }
}

/** Production fetcher over the shared client, following same-scheme redirects the shared client refuses. */
class OkHttpCoverFetcher(
    private val client: OkHttpClient = SharedHttpClient.create()
        .newBuilder()
        .followRedirects(true)
        // Cross-scheme redirects stay off, so an https cover cannot downgrade to http.
        .followSslRedirects(false)
        .build(),
) : CoverFetcher {
    override suspend fun fetch(url: String): CoverFetch? = withContext(Dispatchers.IO) {
        try {
            val response = client.newCall(Request.Builder().url(url).build()).execute()
            if (!response.isSuccessful) {
                response.close()
                return@withContext null
            }
            val body = response.body
            if (body == null) {
                response.close()
                return@withContext null
            }
            // Closing the stream closes the response body; CoverStore owns that close.
            CoverFetch(response.header("Content-Type"), body.byteStream())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: IOException) {
            null
        } catch (failure: IllegalArgumentException) {
            null
        }
    }
}
