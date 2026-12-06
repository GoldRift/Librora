package com.goldrift.librora.data.sources.zlibrary

import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.ChallengeSignal
import com.goldrift.librora.core.network.HttpResponse
import com.goldrift.librora.core.network.HttpResult
import com.goldrift.librora.core.network.SourceHttpClient
import com.goldrift.librora.data.sources.SourceAdapter
import com.goldrift.librora.data.sources.SourceCapability
import com.goldrift.librora.data.sources.SourceHealth
import com.goldrift.librora.data.sources.SourceItem
import com.goldrift.librora.data.sources.SourceResolution
import com.goldrift.librora.data.sources.SourceResolutionTarget
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.sources.SourceSearchRequest
import com.goldrift.librora.data.sources.SourceStateRepository
import com.goldrift.librora.data.sources.mirror.SlumMirror
import java.time.Duration
import java.util.Locale
import javax.inject.Inject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A Z-Library failure outside page parsing, such as a transport error with no cause attached. */
class ZLibrarySourceException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Z-Library search, detail and download resolution over the mirrors SLUM currently lists.
 *
 * The pages publish no MD5, so every item is provisional and keyed on the book id. A challenge that
 * the native 503 solver can answer is replayed once; the browser-only tier is reported as blocked.
 */
class ZLibrarySourceAdapter @Inject constructor(
    private val mirrorSource: ZLibraryMirrorSource,
    private val httpClientProvider: ZLibraryHttpClientProvider,
    private val sourceStateRepository: SourceStateRepository,
) : SourceAdapter {
    private val parser = ZLibraryParser()

    override val sourceId: SourceId = SourceId.ZLIBRARY

    override val capabilities: Set<SourceCapability> = setOf(
        SourceCapability.SEARCH,
        SourceCapability.DETAIL,
        SourceCapability.DOWNLOAD,
    )

    override suspend fun search(request: SourceSearchRequest): SourceResult {
        val mirrors = mirrorSource.mirrors()
        if (mirrors.isEmpty()) return SourceResult.Refused(NO_MIRRORS)

        val client = httpClientProvider.forHosts(hostsOf(mirrors))
        var lastBlocked: Fetch.Failure.Blocked? = null
        var lastRateLimited: Fetch.Failure.RateLimited? = null
        var lastError: Fetch.Failure.Failed? = null
        var lastRefused: Fetch.Failure.Refused? = null

        for (mirror in mirrors) {
            val url = searchUrl(mirror, request) ?: continue
            when (val fetch = fetch(client, url)) {
                is Fetch.Page -> {
                    val page = try {
                        parser.parseSearch(fetch.response.body, fetch.response.url)
                    } catch (failure: ZLibraryParseException) {
                        // Another mirror may serve a layout this parser still understands.
                        lastError = Fetch.Failure.Failed(failure)
                        continue
                    }
                    return when (page) {
                        is ZLibrarySearchPage.Results -> {
                            sourceStateRepository.recordSuccess(sourceId, ZLibraryParser.PARSER_VERSION)
                            SourceResult.Success(page.items, request.page)
                        }

                        ZLibrarySearchPage.Empty -> SourceResult.Empty

                        ZLibrarySearchPage.Unparsed -> {
                            sourceStateRepository.recordError(sourceId, UNREADABLE_PAGE, SourceHealth.DEGRADED)
                            SourceResult.Empty
                        }
                    }
                }

                is Fetch.Failure.Blocked -> lastBlocked = fetch
                is Fetch.Failure.RateLimited -> lastRateLimited = fetch
                is Fetch.Failure.Failed -> lastError = fetch
                is Fetch.Failure.Refused -> lastRefused = fetch
            }
        }

        // Deterministic mapping once every mirror failed: a challenge outranks throttling, which
        // outranks a broken page, which outranks a refused request.
        val failure = lastBlocked ?: lastRateLimited ?: lastError ?: lastRefused
        val result = failure?.toSourceResult() ?: SourceResult.Refused(NO_MIRRORS)
        if (result is SourceResult.Blocked) {
            sourceStateRepository.recordError(sourceId, CHALLENGE_NEEDS_BROWSER, SourceHealth.BLOCKED)
        }
        return result
    }

    override suspend fun detail(item: SourceItem): SourceResult {
        val mirrors = mirrorSource.mirrors()
        if (mirrors.isEmpty()) return SourceResult.Refused(NO_MIRRORS)

        val allowedHosts = hostsOf(mirrors)
        if (!isOnMirror(item.sourceUrl, allowedHosts)) return SourceResult.Refused(PAGE_OUTSIDE)

        val client = httpClientProvider.forHosts(allowedHosts)
        val page = when (val fetch = fetch(client, item.sourceUrl)) {
            is Fetch.Page -> fetch.response
            is Fetch.Failure -> return fetch.toSourceResult()
        }

        val detail = parser.parseDetail(page.body, page.url)
            ?: return SourceResult.Refused(NOT_A_BOOK_PAGE)

        sourceStateRepository.recordSuccess(sourceId, ZLibraryParser.PARSER_VERSION)
        return SourceResult.Success(listOf(canonicalItem(detail, item.sourceUrl)), page = 1)
    }

    override suspend fun resolveDownload(target: SourceResolutionTarget): SourceResult {
        val mirrors = mirrorSource.mirrors()
        if (mirrors.isEmpty()) return SourceResult.Refused(NO_MIRRORS)

        val allowedHosts = hostsOf(mirrors)
        if (!isOnMirror(target.sourceUrl, allowedHosts)) return SourceResult.Refused(PAGE_OUTSIDE)

        val client = httpClientProvider.forHosts(allowedHosts)
        val page = when (val fetch = fetch(client, target.sourceUrl)) {
            is Fetch.Page -> fetch.response
            is Fetch.Failure -> return fetch.toSourceResult()
        }

        val link = parser.parseFileLink(page.body, page.url, target.sourceRef)
            ?: return SourceResult.Refused("no download link")
        // The page decides the link; a foreign host, a non-443 port or userinfo is refused rather
        // than repaired, so the engine only ever fetches a host the mirror selection named.
        if (!isOnMirror(link, allowedHosts)) return SourceResult.Refused(LINK_OUTSIDE)

        return SourceResult.Resolved(SourceResolution.Download(link))
    }

    /**
     * The only place the DiamWall solver runs. A browser-only challenge and a challenge the parser
     * cannot read are terminal for the mirror, and the replay is mapped here so a second challenge
     * can never be solved again.
     */
    private suspend fun fetch(client: SourceHttpClient, url: String): Fetch =
        when (val result = client.get(url)) {
            is HttpResult.Success -> Fetch.Page(result.response)
            is HttpResult.Blocked -> fetchAfterSolve(client, url, result)
            is HttpResult.RateLimited -> rateLimited(result)
            is HttpResult.Refused -> refused(result)
            is HttpResult.Error -> error(result)
        }

    private suspend fun fetchAfterSolve(
        client: SourceHttpClient,
        url: String,
        blocked: HttpResult.Blocked,
    ): Fetch {
        if (!blocked.challenge.solvable) return Fetch.Failure.Blocked(blocked.challenge)

        val challenge = DiamWallChallengeParser().parse(blocked.response.body)
            ?: return Fetch.Failure.Blocked(blocked.challenge)
        val answer = DiamWallSolver().solve(challenge)
            ?: return Fetch.Failure.Blocked(blocked.challenge)

        val headers = DiamWallChallengeHeaders.build(answer.answer, answer.elapsedSeconds)
        return when (val replay = client.get(url, headers)) {
            is HttpResult.Success -> Fetch.Page(replay.response)
            is HttpResult.Blocked -> Fetch.Failure.Blocked(replay.challenge)
            is HttpResult.RateLimited -> rateLimited(replay)
            is HttpResult.Refused -> refused(replay)
            is HttpResult.Error -> error(replay)
        }
    }

    private fun rateLimited(result: HttpResult.RateLimited): Fetch.Failure.RateLimited =
        Fetch.Failure.RateLimited(result.retryAfterMillis?.let(Duration::ofMillis))

    private fun refused(result: HttpResult.Refused): Fetch.Failure.Refused =
        Fetch.Failure.Refused("Z-Library request refused: ${result.refusal.reason}")

    private fun error(result: HttpResult.Error): Fetch.Failure.Failed =
        Fetch.Failure.Failed(result.cause ?: ZLibrarySourceException(result.message))

    private fun searchUrl(mirror: SlumMirror, request: SourceSearchRequest): String? {
        val base = mirror.url.trimEnd('/').toHttpUrlOrNull() ?: return null
        val builder = base.newBuilder()
            .addPathSegment(SEARCH_PATH)
            .addPathSegment(request.query)
        if (request.page > 1) builder.addQueryParameter(PAGE_PARAMETER, request.page.toString())
        return builder.build().toString()
    }

    private fun canonicalItem(detail: ZLibraryDetail, sourceUrl: String): SourceItem = SourceItem(
        sourceId = sourceId,
        sourceRef = detail.bookId,
        sourceUrl = sourceUrl,
        title = detail.title,
        author = detail.author,
        description = detail.description,
        coverUrl = detail.coverUrl,
        language = detail.language,
        year = detail.year,
        publisher = detail.publisher,
        mediaType = MediaType.EBOOK,
        format = detail.format,
        sizeBytes = detail.sizeBytes,
        hashType = HashType.NONE,
        hashValue = null,
    )

    private fun isOnMirror(rawUrl: String, allowedHosts: Set<String>): Boolean {
        val url: HttpUrl = rawUrl.toHttpUrlOrNull() ?: return false
        return url.isHttps &&
            url.username.isEmpty() &&
            url.password.isEmpty() &&
            url.port == HTTPS_PORT &&
            url.host.lowercase(Locale.ROOT) in allowedHosts
    }

    private fun hostsOf(mirrors: List<SlumMirror>): Set<String> =
        mirrors.mapTo(mutableSetOf()) { it.host.lowercase(Locale.ROOT) }

    private sealed interface Fetch {
        data class Page(val response: HttpResponse) : Fetch

        sealed interface Failure : Fetch {
            data class Blocked(val challenge: ChallengeSignal) : Failure

            data class RateLimited(val retryAfter: Duration?) : Failure

            data class Refused(val reason: String) : Failure

            data class Failed(val cause: Throwable) : Failure
        }
    }

    private fun Fetch.Failure.toSourceResult(): SourceResult = when (this) {
        is Fetch.Failure.Blocked -> SourceResult.Blocked(challenge)
        is Fetch.Failure.RateLimited -> SourceResult.RateLimited(retryAfter)
        is Fetch.Failure.Refused -> SourceResult.Refused(reason)
        is Fetch.Failure.Failed -> SourceResult.Error(cause)
    }

    private companion object {
        const val HTTPS_PORT = 443
        const val SEARCH_PATH = "s"
        const val PAGE_PARAMETER = "page"

        const val NO_MIRRORS = "no Z-Library mirrors available"
        const val PAGE_OUTSIDE = "detail page is outside the current Z-Library mirror selection"
        const val LINK_OUTSIDE = "download link is outside the current Z-Library mirror selection"
        const val NOT_A_BOOK_PAGE = "page is not a Z-Library book page"
        const val UNREADABLE_PAGE = "Z-Library search page carried no readable cards"
        const val CHALLENGE_NEEDS_BROWSER = "Z-Library challenge needs a browser"
    }
}
