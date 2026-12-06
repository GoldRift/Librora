package com.goldrift.librora.data.sources.libgen

import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.HttpResult
import com.goldrift.librora.data.sources.SourceAdapter
import com.goldrift.librora.data.sources.SourceCapability
import com.goldrift.librora.data.sources.SourceItem
import com.goldrift.librora.data.sources.SourceResolution
import com.goldrift.librora.data.sources.SourceResolutionTarget
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.sources.SourceSearchRequest
import com.goldrift.librora.data.sources.mirror.SlumMirror
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.Locale
import javax.inject.Inject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A LibGen failure outside page parsing, such as a transport error with no cause attached. */
class LibGenSourceException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * LibGen search, detail and download resolution over the mirrors SLUM currently lists.
 *
 * libgen.li and the legacy libgen.is layout publish an MD5 for every book, so every item is
 * canonical. LibGen has no challenge path: a blocked response is reported and never solved.
 */
class LibGenSourceAdapter @Inject constructor(
    private val mirrorSource: LibGenMirrorSource,
    private val httpClientProvider: LibGenHttpClientProvider,
) : SourceAdapter {
    private val parser = LibGenParser()

    override val sourceId: SourceId = SourceId.LIBGEN

    override val capabilities: Set<SourceCapability> = setOf(
        SourceCapability.SEARCH,
        SourceCapability.DETAIL,
        SourceCapability.DOWNLOAD,
    )

    override suspend fun search(request: SourceSearchRequest): SourceResult {
        val mirrors = mirrorSource.mirrors()
        if (mirrors.isEmpty()) return SourceResult.Refused("no LibGen mirrors available")

        val client = httpClientProvider.forHosts(hostsOf(mirrors))
        var lastBlocked: SourceResult.Blocked? = null
        var lastRateLimited: SourceResult.RateLimited? = null
        var lastError: SourceResult.Error? = null
        var lastRefused: SourceResult.Refused? = null

        for (mirror in mirrors) {
            when (val result = client.get(searchUrl(mirror, request))) {
                is HttpResult.Success -> {
                    val page = try {
                        parser.parseSearch(result.response.body, result.response.url)
                    } catch (failure: LibGenParseException) {
                        // Another mirror may serve a layout this parser still understands.
                        lastError = SourceResult.Error(failure)
                        continue
                    }
                    return when (page) {
                        is LibGenSearchPage.Results -> SourceResult.Success(page.items, request.page)
                        LibGenSearchPage.Empty -> SourceResult.Empty
                    }
                }

                is HttpResult.Blocked -> lastBlocked = SourceResult.Blocked(result.challenge)
                is HttpResult.RateLimited -> lastRateLimited = rateLimited(result)
                is HttpResult.Refused -> lastRefused = refused(result)
                is HttpResult.Error -> lastError = error(result)
            }
        }

        // Deterministic mapping once every mirror failed: a challenge outranks throttling, which
        // outranks a broken page, which outranks a refused request.
        return lastBlocked
            ?: lastRateLimited
            ?: lastError
            ?: lastRefused
            ?: SourceResult.Refused("no LibGen mirrors available")
    }

    override suspend fun detail(item: SourceItem): SourceResult {
        val mirrors = mirrorSource.mirrors()
        if (mirrors.isEmpty()) return SourceResult.Refused("no LibGen mirrors available")

        val allowedHosts = hostsOf(mirrors)
        val pageUrl = item.sourceUrl.toHttpUrlOrNull()
        if (pageUrl == null || !isAllowed(pageUrl, allowedHosts)) {
            return SourceResult.Refused("detail page is outside the current LibGen mirror selection")
        }

        val client = httpClientProvider.forHosts(allowedHosts)
        return when (val result = client.get(item.sourceUrl)) {
            is HttpResult.Success -> {
                val detail = try {
                    parser.parseDetail(result.response.body, result.response.url)
                } catch (failure: LibGenParseException) {
                    null
                }
                if (detail == null) {
                    SourceResult.Refused("page is not a LibGen detail page")
                } else {
                    SourceResult.Success(listOf(canonicalItem(detail, item.sourceUrl)), page = 1)
                }
            }

            is HttpResult.Blocked -> SourceResult.Blocked(result.challenge)
            is HttpResult.RateLimited -> rateLimited(result)
            is HttpResult.Refused -> refused(result)
            is HttpResult.Error -> error(result)
        }
    }

    override suspend fun resolveDownload(target: SourceResolutionTarget): SourceResult {
        val md5 = target.sourceRef.lowercase(Locale.ROOT).takeIf(MD5_PATTERN::matches)
            ?: return SourceResult.Refused("source reference is not an MD5")

        val mirrors = mirrorSource.mirrors()
        if (mirrors.isEmpty()) return SourceResult.Refused("no LibGen mirrors available")

        val allowedHosts = hostsOf(mirrors)
        val pageUrl = target.sourceUrl.toHttpUrlOrNull()
        if (pageUrl == null || !isAllowed(pageUrl, allowedHosts)) {
            return SourceResult.Refused("download page is outside the current LibGen mirror selection")
        }

        val client = httpClientProvider.forHosts(allowedHosts)
        val page = when (val result = client.get(target.sourceUrl)) {
            is HttpResult.Success -> result
            is HttpResult.Blocked -> return SourceResult.Blocked(result.challenge)
            is HttpResult.RateLimited -> return rateLimited(result)
            is HttpResult.Refused -> return refused(result)
            is HttpResult.Error -> return error(result)
        }

        val detail = try {
            parser.parseDetail(page.response.body, page.response.url)
        } catch (failure: LibGenParseException) {
            null
        }

        val directLink = parser.parseDownloadLink(page.response.body, page.response.url, md5)
        val resolvedLink = directLink ?: run {
            // The legacy layout hides get.php behind an ads.php form step on the same mirror.
            when (val ads = client.get(adsUrl(pageUrl, md5))) {
                is HttpResult.Success ->
                    parser.parseDownloadLink(ads.response.body, ads.response.url, md5)
                else -> null
            }
        } ?: return SourceResult.Refused("no direct download link")

        val downloadUrl = absoluteHttpsOnMirror(resolvedLink, allowedHosts)
            ?: return SourceResult.Refused("download link is outside the current LibGen mirror selection")

        return SourceResult.Resolved(
            SourceResolution.Download(downloadUrl, detail?.fileName, detail?.exactSizeBytes),
        )
    }

    private fun searchUrl(mirror: SlumMirror, request: SourceSearchRequest): String {
        val encodedQuery = URLEncoder.encode(request.query, StandardCharsets.UTF_8.name())
        val page = if (request.page > 1) "&page=${request.page}" else ""
        return "${mirror.url.trimEnd('/')}/index.php?req=$encodedQuery$page"
    }

    private fun canonicalItem(detail: LibGenDetail, sourceUrl: String): SourceItem = SourceItem(
        sourceId = SourceId.LIBGEN,
        sourceRef = detail.md5,
        sourceUrl = sourceUrl,
        title = detail.title,
        author = detail.author,
        language = detail.language,
        year = detail.year,
        publisher = detail.publisher,
        mediaType = MediaType.EBOOK,
        format = detail.format,
        sizeBytes = detail.sizeBytes,
        hashType = HashType.MD5,
        hashValue = detail.md5,
    )

    private fun adsUrl(pageUrl: HttpUrl, md5: String): String =
        pageUrl.newBuilder()
            .encodedPath("/ads.php")
            .query(null)
            .fragment(null)
            .addQueryParameter("md5", md5)
            .build()
            .toString()

    private fun absoluteHttpsOnMirror(rawUrl: String, allowedHosts: Set<String>): String? {
        val url = rawUrl.toHttpUrlOrNull() ?: return null
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        if (url.host.lowercase(Locale.ROOT) !in allowedHosts) return null
        if (url.port != HTTPS_PORT && url.port != HTTP_PORT) return null
        return url.newBuilder()
            .scheme("https")
            .port(HTTPS_PORT)
            .fragment(null)
            .build()
            .toString()
    }

    private fun isAllowed(url: HttpUrl, allowedHosts: Set<String>): Boolean =
        url.isHttps &&
            url.username.isEmpty() &&
            url.password.isEmpty() &&
            url.port == HTTPS_PORT &&
            url.host.lowercase(Locale.ROOT) in allowedHosts

    private fun hostsOf(mirrors: List<SlumMirror>): Set<String> =
        mirrors.mapTo(mutableSetOf()) { it.host.lowercase(Locale.ROOT) }

    private fun rateLimited(result: HttpResult.RateLimited): SourceResult.RateLimited =
        SourceResult.RateLimited(result.retryAfterMillis?.let(Duration::ofMillis))

    private fun refused(result: HttpResult.Refused): SourceResult.Refused =
        SourceResult.Refused("LibGen request refused: ${result.refusal.reason}")

    private fun error(result: HttpResult.Error): SourceResult.Error =
        SourceResult.Error(result.cause ?: LibGenSourceException(result.message))

    private companion object {
        val MD5_PATTERN = Regex("^[0-9a-f]{32}$")

        const val HTTPS_PORT = 443
        const val HTTP_PORT = 80
    }
}
