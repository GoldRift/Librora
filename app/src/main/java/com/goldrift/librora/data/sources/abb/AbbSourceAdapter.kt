package com.goldrift.librora.data.sources.abb

import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.HttpResult
import com.goldrift.librora.core.network.SourceHttpClient
import com.goldrift.librora.data.sources.SourceAdapter
import com.goldrift.librora.data.sources.SourceCapability
import com.goldrift.librora.data.sources.SourceItem
import com.goldrift.librora.data.sources.SourceResolution
import com.goldrift.librora.data.sources.SourceResolutionTarget
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.sources.SourceSearchRequest
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.Locale
import javax.inject.Inject
import okhttp3.HttpUrl

/** An AudiobookBay failure outside page parsing, such as a transport error with no cause attached. */
class AbbSourceException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * AudiobookBay search, detail and torrent resolution over one configured base URL.
 *
 * The base is validated on every operation: null or blank uses the allowlisted default, and a
 * refused value is reported rather than replaced by a hardcoded host. There is one base, so
 * there is no mirror fallback. ABB publishes the info hash on every book page and the magnet is
 * built locally; no account, cookie or magnet button is involved.
 */
class AbbSourceAdapter @Inject constructor(
    @AbbClient private val client: SourceHttpClient,
    private val baseUrlProvider: AbbBaseUrlProvider,
) : SourceAdapter {
    private val parser = AbbParser()

    override val sourceId: SourceId = SourceId.ABB

    override val capabilities: Set<SourceCapability> = setOf(
        SourceCapability.SEARCH,
        SourceCapability.DETAIL,
        SourceCapability.TORRENT,
    )

    override suspend fun search(request: SourceSearchRequest): SourceResult = withBase { base ->
        when (val result = client.get(searchUrl(base, request))) {
            is HttpResult.Success -> parseSearchPage(result, request.page)
            is HttpResult.Blocked -> SourceResult.Blocked(result.challenge)
            is HttpResult.RateLimited -> rateLimited(result)
            is HttpResult.Refused -> refused(result)
            is HttpResult.Error -> error(result)
        }
    }

    override suspend fun detail(item: SourceItem): SourceResult = withBase { base ->
        val canonicalUrl = parser.canonicalBookUrl(item.sourceUrl, base)
            ?: return@withBase notABookPage()

        when (val result = client.get(canonicalUrl)) {
            is HttpResult.Success -> detailResult(result, canonicalUrl)
            is HttpResult.Blocked -> SourceResult.Blocked(result.challenge)
            is HttpResult.RateLimited -> rateLimited(result)
            is HttpResult.Refused -> refused(result)
            is HttpResult.Error -> error(result)
        }
    }

    override suspend fun resolveTorrent(target: SourceResolutionTarget): SourceResult = withBase { base ->
        val canonicalUrl = parser.canonicalBookUrl(target.sourceUrl, base)
            ?: return@withBase notABookPage()

        when (val result = client.get(canonicalUrl)) {
            is HttpResult.Success -> torrentResult(result, canonicalUrl, target.sourceRef)
            is HttpResult.Blocked -> SourceResult.Blocked(result.challenge)
            is HttpResult.RateLimited -> rateLimited(result)
            is HttpResult.Refused -> refused(result)
            is HttpResult.Error -> error(result)
        }
    }

    private suspend fun withBase(block: suspend (HttpUrl) -> SourceResult): SourceResult {
        val configured = baseUrlProvider.baseUrl()
        return when (val validation = AbbHostPolicy.validateBaseUrl(configured)) {
            is AbbBaseUrlValidation.Valid -> block(validation.url)
            is AbbBaseUrlValidation.Refused ->
                SourceResult.Refused("configured AudiobookBay base URL refused: ${validation.reason}")
        }
    }

    private fun parseSearchPage(result: HttpResult.Success, page: Int): SourceResult {
        val parsed = try {
            parser.parseSearch(result.response.body, result.response.url)
        } catch (failure: AbbParseException) {
            return SourceResult.Error(failure)
        }
        return when (parsed) {
            is AbbSearchPage.Results -> SourceResult.Success(parsed.items, page)
            AbbSearchPage.Empty -> SourceResult.Empty
        }
    }

    private fun detailResult(result: HttpResult.Success, canonicalUrl: String): SourceResult {
        val detail = try {
            parser.parseDetail(result.response.body, canonicalUrl)
        } catch (failure: AbbParseException) {
            return SourceResult.Refused(failure.message ?: NOT_A_BOOK_PAGE)
        }
        return SourceResult.Success(listOf(canonicalItem(detail, canonicalUrl)), page = 1)
    }

    private fun torrentResult(
        result: HttpResult.Success,
        canonicalUrl: String,
        sourceRef: String,
    ): SourceResult {
        val detail = try {
            parser.parseDetail(result.response.body, canonicalUrl)
        } catch (failure: AbbParseException) {
            return SourceResult.Refused(failure.message ?: NOT_A_BOOK_PAGE)
        }

        // A search-card reference is only a provisional slug; a stored BTIH must match the page so
        // the caller never receives a magnet for a different torrent.
        if (parser.isInfoHash(sourceRef)) {
            val expected = sourceRef.trim().lowercase(Locale.ROOT)
            if (expected != detail.infoHash) {
                return SourceResult.Refused("info hash does not match the AudiobookBay page")
            }
        }

        val magnet = parser.buildMagnet(detail.infoHash, detail.title)
            ?: return SourceResult.Refused("AudiobookBay page has a malformed info hash")

        return SourceResult.Resolved(
            SourceResolution.Torrent(infoHash = detail.infoHash, magnetUri = magnet),
        )
    }

    private fun canonicalItem(detail: AbbDetail, canonicalUrl: String): SourceItem = SourceItem(
        sourceId = SourceId.ABB,
        sourceRef = detail.infoHash,
        sourceUrl = canonicalUrl,
        title = detail.title,
        author = detail.authors,
        coverUrl = detail.coverUrl,
        language = detail.language,
        mediaType = MediaType.AUDIOBOOK,
        format = detail.format,
        sizeBytes = detail.sizeBytes,
        hashType = HashType.BTIH,
        hashValue = detail.infoHash,
    )

    private fun searchUrl(baseUrl: HttpUrl, request: SourceSearchRequest): String {
        val encodedQuery = URLEncoder.encode(request.query, StandardCharsets.UTF_8.name())
        val origin = baseUrl.newBuilder()
            .encodedPath("/")
            .query(null)
            .fragment(null)
            .build()
            .toString()
        return if (request.page > 1) {
            "${origin}page/${request.page}/?s=$encodedQuery"
        } else {
            "${origin}?s=$encodedQuery"
        }
    }

    private fun notABookPage(): SourceResult = SourceResult.Refused(NOT_A_BOOK_PAGE)

    private fun rateLimited(result: HttpResult.RateLimited): SourceResult.RateLimited =
        SourceResult.RateLimited(result.retryAfterMillis?.let(Duration::ofMillis))

    private fun refused(result: HttpResult.Refused): SourceResult.Refused =
        SourceResult.Refused("AudiobookBay request refused: ${result.refusal.reason}")

    private fun error(result: HttpResult.Error): SourceResult.Error =
        SourceResult.Error(result.cause ?: AbbSourceException(result.message))

    private companion object {
        const val NOT_A_BOOK_PAGE = "page is not an AudiobookBay book page"
    }
}
