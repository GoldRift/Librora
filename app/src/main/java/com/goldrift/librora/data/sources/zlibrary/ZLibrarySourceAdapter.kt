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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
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

        // Mirrors are raced, not walked in order: a usable page takes seconds to arrive and any
        // one mirror may hang, fail its handshake, or serve the degraded no-results page, so a
        // sequential walk can burn the caller's whole budget on the first mirror. The first
        // usable page wins; the losers are cancelled.
        var lastBlocked: Fetch.Failure.Blocked? = null
        var lastRateLimited: Fetch.Failure.RateLimited? = null
        var lastError: Fetch.Failure.Failed? = null
        var lastRefused: Fetch.Failure.Refused? = null

        // Losers run in a detached scope on purpose: a mirror stuck in a blocking HTTP call
        // cannot be cancelled, and awaiting it would delay the winner's page until its call
        // timeout. Cancelled losers finish into the buffered channel nobody reads any more.
        val raceScope = CoroutineScope(currentCoroutineContext() + SupervisorJob())
        val outcomes = Channel<MirrorSearch>(Channel.UNLIMITED)
        val jobs = mirrors.mapNotNull { mirror ->
            val url = searchUrl(mirror, request) ?: return@mapNotNull null
            raceScope.launch { outcomes.send(searchMirror(client, url)) }
        }
        try {
                var remaining = jobs.size
                while (remaining > 0) {
                    when (val outcome = outcomes.receive()) {
                        is MirrorSearch.Page -> {
                            jobs.forEach { it.cancel() }
                            return when (val page = outcome.page) {
                                is ZLibrarySearchPage.Results -> {
                                    sourceStateRepository.recordSuccess(
                                        sourceId,
                                        ZLibraryParser.PARSER_VERSION,
                                    )
                                    SourceResult.Success(page.items, request.page)
                                }

                                ZLibrarySearchPage.Empty -> SourceResult.Empty

                                // A page that arrived and yielded nothing stays a success with no
                                // items, so SearchOrchestrator emits SourceDegraded and one place
                                // records the verdict.
                                ZLibrarySearchPage.Unparsed ->
                                    SourceResult.Success(emptyList(), request.page)
                            }
                        }

                        is MirrorSearch.Failed -> {
                            remaining--
                            when (val failure = outcome.failure) {
                                is Fetch.Failure.Blocked -> lastBlocked = failure
                                is Fetch.Failure.RateLimited -> lastRateLimited = failure
                                is Fetch.Failure.Failed -> lastError = failure
                                is Fetch.Failure.Refused -> lastRefused = failure
                            }
                        }
                    }
                }

                // Deterministic mapping once every mirror failed: a challenge outranks throttling,
                // which outranks a broken page, which outranks a refused request.
                val failure = lastBlocked ?: lastRateLimited ?: lastError ?: lastRefused
                val result = failure?.toSourceResult() ?: SourceResult.Refused(NO_MIRRORS)
                if (result is SourceResult.Blocked) {
                    sourceStateRepository.recordError(
                        sourceId,
                        CHALLENGE_NEEDS_BROWSER,
                        SourceHealth.BLOCKED,
                    )
                }
                return result
        } finally {
            jobs.forEach { it.cancel() }
        }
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
            is Fetch.Page -> fetch
            is Fetch.Failure -> return fetch.toSourceResult()
        }

        val link = parser.parseFileLink(page.response.body, page.response.url, target.sourceRef)
            ?: return SourceResult.Refused("no download link")
        // The page decides the link; a foreign host, a non-443 port or userinfo is refused rather
        // than repaired, so the engine only ever fetches a host the mirror selection named.
        if (!isOnMirror(link, allowedHosts)) return SourceResult.Refused(LINK_OUTSIDE)

        // A solved challenge cookie is scoped to the host that issued it. The file link sits
        // behind the same challenge, so the engine needs the pair, but only on that host.
        val solvedHost = page.response.url.toHttpUrlOrNull()?.host
        val linkHost = link.toHttpUrlOrNull()?.host
        val headers = if (solvedHost != null && solvedHost.equals(linkHost, ignoreCase = true)) {
            page.headers
        } else {
            emptyMap()
        }

        return SourceResult.Resolved(SourceResolution.Download(link, headers = headers))
    }

    private suspend fun searchMirror(client: SourceHttpClient, url: String): MirrorSearch =
        try {
            when (val fetch = fetch(client, url)) {
                is Fetch.Page -> try {
                    MirrorSearch.Page(parser.parseSearch(fetch.response.body, fetch.response.url))
                } catch (failure: ZLibraryParseException) {
                    // Another mirror may serve a layout this parser still understands.
                    MirrorSearch.Failed(Fetch.Failure.Failed(failure))
                }

                is Fetch.Failure -> MirrorSearch.Failed(fetch)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Throwable) {
            MirrorSearch.Failed(Fetch.Failure.Failed(failure))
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
            is HttpResult.Success -> Fetch.Page(replay.response, headers)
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

    private sealed interface MirrorSearch {
        data class Page(val page: ZLibrarySearchPage) : MirrorSearch

        data class Failed(val failure: Fetch.Failure) : MirrorSearch
    }

    private sealed interface Fetch {
        /** [headers] carries the solved-challenge cookie pair when the page needed a solve. */
        data class Page(
            val response: HttpResponse,
            val headers: Map<String, String> = emptyMap(),
        ) : Fetch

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
        const val CHALLENGE_NEEDS_BROWSER = "Z-Library challenge needs a browser"
    }
}
