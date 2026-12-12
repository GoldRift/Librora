package com.goldrift.librora.data.sources.zlibrary

import com.goldrift.librora.core.database.SourceState
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.ChallengeProvider
import com.goldrift.librora.core.network.HttpTransport
import com.goldrift.librora.data.sources.SourceCapability
import com.goldrift.librora.data.sources.SourceHealth
import com.goldrift.librora.data.sources.SourceItem
import com.goldrift.librora.data.sources.SourceResolution
import com.goldrift.librora.data.sources.SourceResolutionTarget
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.sources.SourceSearchRequest
import com.goldrift.librora.data.sources.SourceStateRepository
import com.goldrift.librora.data.sources.healthStatus
import com.goldrift.librora.data.sources.mirror.SlumMirror
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZLibrarySourceAdapterTest {
    @Test
    fun declaresSearchDetailAndDownloadOnly() {
        val adapter = harness(transport = ZLibraryTransport { error("No request is expected") }).adapter

        assertEquals(SourceId.ZLIBRARY, adapter.sourceId)
        assertEquals(
            setOf(SourceCapability.SEARCH, SourceCapability.DETAIL, SourceCapability.DOWNLOAD),
            adapter.capabilities,
        )
        assertFalse(adapter.supports(SourceCapability.TORRENT))
        assertFalse(adapter.supports(SourceCapability.CHALLENGE_WEBVIEW))
    }

    @Test
    fun searchOnPageOneRequestsTheCanonicalQueryPath() = runBlocking {
        val transport = servingFixture("search.html")
        val harness = harness(transport = transport)

        val result = harness.adapter.search(SourceSearchRequest(query = "dune"))

        assertEquals(listOf("https://z-lib.gd/s/dune"), transport.urls)
        val success = result as SourceResult.Success
        assertEquals(1, success.page)
        assertEquals(3, success.items.size)
        assertEquals("EBOOK:SOURCE:ZLIBRARY:11735659", success.items[0].contentKey.value)

        val state = harness.state()
        assertEquals(SourceHealth.HEALTHY, state.healthStatus)
        assertNull(state.lastError)
        assertNotNull(state.parserVersion)
    }

    @Test
    fun searchOnPageTwoAddsThePageParameter() = runBlocking {
        val transport = servingFixture("search.html")
        val harness = harness(transport = transport)

        val result = harness.adapter.search(SourceSearchRequest(query = "dune", page = 2))

        assertEquals(listOf("https://z-lib.gd/s/dune?page=2"), transport.urls)
        assertEquals(2, (result as SourceResult.Success).page)
    }

    @Test
    fun searchFallsBackToTheNextMirrorWhenTheFirstFails() = runBlocking {
        val transport = ZLibraryTransport { request ->
            when (request.url) {
                "https://z-lib.gd/s/dune" -> zLibraryResponse(request.url, status = 500)
                "https://z-lib.sk/s/dune" ->
                    zLibraryResponse(request.url, body = zLibraryFixture("search.html"))
                else -> error("Unexpected request ${request.url}")
            }
        }
        val harness = harness(listOf(ZLIBRARY_GD, ZLIBRARY_SK), transport)

        val result = harness.adapter.search(SourceSearchRequest(query = "dune"))

        assertEquals(listOf("https://z-lib.gd/s/dune", "https://z-lib.sk/s/dune"), transport.urls)
        assertEquals(3, (result as SourceResult.Success).items.size)
    }

    @Test
    fun aBrowserOnlyMirrorIsSkippedWithoutASolve() = runBlocking {
        val transport = ZLibraryTransport { request ->
            when (request.url) {
                "https://z-lib.gd/s/dune" -> zLibraryResponse(
                    request.url,
                    status = 517,
                    body = diamWallFixture("diamwall_v2.html"),
                )
                "https://z-lib.sk/s/dune" ->
                    zLibraryResponse(request.url, body = zLibraryFixture("search.html"))
                else -> error("Unexpected request ${request.url}")
            }
        }
        val harness = harness(listOf(ZLIBRARY_GD, ZLIBRARY_SK), transport)

        val result = harness.adapter.search(SourceSearchRequest(query = "dune"))

        assertEquals(2, transport.requests.size)
        assertEquals(1, transport.urls.count { it.startsWith("https://z-lib.gd/") })
        assertTrue(transport.cookieHeaders.isEmpty())
        assertEquals(3, (result as SourceResult.Success).items.size)
    }

    @Test
    fun searchRacesMirrorsAndReturnsTheFirstUsablePage() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val transport = ZLibraryTransport { request ->
            when {
                request.url == "https://z-lib.gd/s/dune" && transportCookie(request.headers).isEmpty() ->
                    zLibraryResponse(request.url, status = 503, body = diamWallFixture("diamwall_503.html"))
                request.url == "https://z-lib.gd/s/dune" -> {
                    gate.await()
                    zLibraryResponse(request.url, body = zLibraryFixture("search.html"))
                }
                request.url == "https://z-lib.sk/s/dune" ->
                    zLibraryResponse(request.url, body = zLibraryFixture("search.html"))
                else -> error("Unexpected request ${request.url}")
            }
        }
        val harness = harness(listOf(ZLIBRARY_GD, ZLIBRARY_SK), transport)

        // The gd replay stays gated, so a sequential search could never reach the sk mirror.
        // Mirrors answer in seconds and intermittently serve a degraded page, so the search
        // must be usable from whichever mirror answers first.
        val pending = async { harness.adapter.search(SourceSearchRequest(query = "dune")) }
        try {
            val result = withTimeoutOrNull(3_000) { pending.await() }
            val success = result as? SourceResult.Success
            assertEquals(3, success?.items?.size)
        } finally {
            gate.complete(Unit)
            pending.cancel()
        }
    }

    @Test
    fun aProofOfWorkChallengeIsSolvedOnceAndReplayedWithTheCookiePair() = runBlocking {
        val transport = ZLibraryTransport { request ->
            if (transportCookie(request.headers).isEmpty()) {
                zLibraryResponse(
                    request.url,
                    status = 503,
                    body = diamWallFixture("diamwall_503.html"),
                )
            } else {
                zLibraryResponse(request.url, body = zLibraryFixture("search.html"))
            }
        }
        val harness = harness(transport = transport)

        val result = harness.adapter.search(SourceSearchRequest(query = "dune"))

        assertEquals(2, transport.requests.size)
        val cookie = transport.cookieHeaders.single()
        assertTrue(transportCookie(transport.requests[1].headers).isNotEmpty())
        assertTrue(transportCookie(transport.requests[0].headers).isEmpty())
        assertTrue(SOLVED_COOKIE.matches(cookie))
        assertTrue(result is SourceResult.Success)
        assertEquals(SourceHealth.HEALTHY, harness.state().healthStatus)
    }

    @Test
    fun aSecondChallengeIsBlockedWithoutASecondSolve() = runBlocking {
        val transport = ZLibraryTransport { request ->
            zLibraryResponse(
                request.url,
                status = 503,
                body = diamWallFixture("diamwall_503.html"),
            )
        }
        val harness = harness(transport = transport)

        val result = harness.adapter.search(SourceSearchRequest(query = "dune"))

        val blocked = result as SourceResult.Blocked
        assertEquals(ChallengeProvider.DIAMWALL, blocked.challenge.provider)
        assertEquals(2, transport.requests.size)

        val state = harness.state()
        assertEquals(SourceHealth.BLOCKED, state.healthStatus)
        val lastError = state.lastError ?: error("A blocked search must record a message")
        assertFalse(lastError.contains("c_token"))
        assertFalse(lastError.contains("c_time"))
        assertFalse(lastError.contains("AD6778374B6B57852650BB5783467A6652CF4C9497965"))
    }

    @Test
    fun everyRefusedMirrorIsRefusedInsteadOfEmpty() = runBlocking {
        val transport = ZLibraryTransport { request ->
            zLibraryResponse(
                request.url,
                status = 302,
                headers = mapOf("Location" to "https://evil.example/"),
            )
        }
        val harness = harness(listOf(ZLIBRARY_GD, ZLIBRARY_SK), transport)

        val result = harness.adapter.search(SourceSearchRequest(query = "dune"))

        assertTrue(result is SourceResult.Refused)
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun noMirrorsIsRefusedWithoutAnyRequest() = runBlocking {
        val transport = ZLibraryTransport { error("No request is expected") }
        val harness = harness(emptyList(), transport)

        val result = harness.adapter.search(SourceSearchRequest(query = "dune"))

        assertEquals(SourceResult.Refused("no Z-Library mirrors available"), result)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun detailReturnsTheCanonicalProvisionalItem() = runBlocking {
        val transport = ZLibraryTransport { request ->
            when (request.url) {
                BOOK_PAGE_URL -> zLibraryResponse(request.url, body = zLibraryFixture("book.html"))
                else -> error("Unexpected request ${request.url}")
            }
        }
        val harness = harness(transport = transport)

        val result = harness.adapter.detail(searchItem(BOOK_PAGE_URL))

        val success = result as SourceResult.Success
        assertEquals(1, success.page)
        val item = success.items.single()
        assertEquals(SourceId.ZLIBRARY, item.sourceId)
        assertEquals("11735659", item.sourceRef)
        assertEquals(BOOK_PAGE_URL, item.sourceUrl)
        assertEquals("Dune", item.title)
        assertEquals("Frank Herbert", item.author)
        assertEquals("Penguin Publishing Group", item.publisher)
        assertEquals(2003, item.year)
        assertEquals("english", item.language)
        assertEquals(AssetFormat.EPUB, item.format)
        assertEquals(1_939_865L, item.sizeBytes)
        assertEquals(MediaType.EBOOK, item.mediaType)
        assertEquals(HashType.NONE, item.hashType)
        assertNull(item.hashValue)
        assertEquals("EBOOK:SOURCE:ZLIBRARY:11735659", item.contentKey.value)
        assertEquals(
            "https://s3proxy.cdn-zlib.sk/covers300/collections/userbooks/" +
                "dd995d99a24f9a7645183b5352e620ebfcc5280857e8ed23d033927eb9ce531b.jpg",
            item.coverUrl,
        )
        assertEquals(SourceHealth.HEALTHY, harness.state().healthStatus)
    }

    @Test
    fun aSearchPageHandedToDetailIsRefused() = runBlocking {
        val transport = ZLibraryTransport { request ->
            zLibraryResponse(request.url, body = zLibraryFixture("search.html"))
        }
        val harness = harness(transport = transport)

        val result = harness.adapter.detail(searchItem("https://z-lib.gd/s/dune"))

        assertEquals(SourceResult.Refused("page is not a Z-Library book page"), result)
    }

    @Test
    fun aDetailPageOutsideTheSelectionIsRefusedWithoutARequest() = runBlocking {
        val transport = ZLibraryTransport { error("No request is expected") }
        val harness = harness(transport = transport)

        val result = harness.adapter.detail(searchItem("https://example.com$BOOK_PATH"))

        assertEquals(
            SourceResult.Refused("detail page is outside the current Z-Library mirror selection"),
            result,
        )
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun resolveDownloadReturnsTheCardLinkFromTheSearchPage() = runBlocking {
        val transport = ZLibraryTransport { request ->
            when (request.url) {
                SEARCH_PAGE_URL -> zLibraryResponse(request.url, body = zLibraryFixture("search.html"))
                else -> error("Unexpected request ${request.url}")
            }
        }
        val harness = harness(transport = transport)

        val result = harness.adapter.resolveDownload(
            SourceResolutionTarget("11735659", SEARCH_PAGE_URL),
        )

        assertEquals(
            SourceResult.Resolved(SourceResolution.Download("https://z-lib.gd/dl/11735659/2c7fbc")),
            result,
        )
    }

    @Test
    fun resolveDownloadFallsBackToTheBookPageLink() = runBlocking {
        val transport = ZLibraryTransport { request ->
            when (request.url) {
                BOOK_PAGE_URL -> zLibraryResponse(request.url, body = zLibraryFixture("book.html"))
                else -> error("Unexpected request ${request.url}")
            }
        }
        val harness = harness(transport = transport)

        val result = harness.adapter.resolveDownload(
            SourceResolutionTarget("11735659", BOOK_PAGE_URL),
        )

        assertEquals(
            SourceResult.Resolved(SourceResolution.Download("https://z-lib.gd/dl/11735659/6ed06d")),
            result,
        )
    }

    @Test
    fun resolveDownloadCarriesTheSolvedCookieToTheFileLinkOnTheSameHost() = runBlocking {
        val transport = ZLibraryTransport { request ->
            if (transportCookie(request.headers).isEmpty()) {
                zLibraryResponse(
                    request.url,
                    status = 503,
                    body = diamWallFixture("diamwall_503.html"),
                )
            } else {
                zLibraryResponse(request.url, body = zLibraryFixture("book.html"))
            }
        }
        val harness = harness(transport = transport)

        val result = harness.adapter.resolveDownload(
            SourceResolutionTarget("11735659", BOOK_PAGE_URL),
        )

        val download = (result as SourceResult.Resolved).resolution as SourceResolution.Download
        assertEquals("https://z-lib.gd/dl/11735659/6ed06d", download.url)
        assertTrue(SOLVED_COOKIE.matches(download.headers.getValue("Cookie")))
    }

    @Test
    fun resolveDownloadWithholdsTheSolvedCookieFromALinkOnAnotherHost() = runBlocking {
        val transport = ZLibraryTransport { request ->
            if (transportCookie(request.headers).isEmpty()) {
                zLibraryResponse(
                    request.url,
                    status = 503,
                    body = diamWallFixture("diamwall_503.html"),
                )
            } else {
                zLibraryResponse(
                    request.url,
                    body = bookPageWithFileLink("https://z-lib.sk/dl/11735659/6ed06d"),
                )
            }
        }
        val harness = harness(mirrors = listOf(ZLIBRARY_GD, ZLIBRARY_SK), transport = transport)

        val result = harness.adapter.resolveDownload(
            SourceResolutionTarget("11735659", BOOK_PAGE_URL),
        )

        val download = (result as SourceResult.Resolved).resolution as SourceResolution.Download
        assertEquals("https://z-lib.sk/dl/11735659/6ed06d", download.url)
        assertEquals(emptyMap<String, String>(), download.headers)
    }

    @Test
    fun anInjectedDownloadLinkIsRefusedBeforeTheEngineSeesIt() = runBlocking {
        val injectedLinks = listOf(
            "https://evil.example/dl/11735659/6ed06d",
            "https://z-lib.gd:8443/dl/11735659/6ed06d",
        )

        for (link in injectedLinks) {
            val transport = ZLibraryTransport { request ->
                zLibraryResponse(request.url, body = bookPageWithFileLink(link))
            }
            val harness = harness(transport = transport)

            val result = harness.adapter.resolveDownload(
                SourceResolutionTarget("11735659", BOOK_PAGE_URL),
            )

            assertEquals(
                "Expected a refusal for $link",
                SourceResult.Refused(
                    "download link is outside the current Z-Library mirror selection",
                ),
                result,
            )
        }
    }

    @Test
    fun refusesADownloadLinkWithUserInfo() = runBlocking {
        val transport = ZLibraryTransport { request ->
            zLibraryResponse(
                request.url,
                body = bookPageWithFileLink("https://user:pass@z-lib.gd/dl/11735659/6ed06d"),
            )
        }
        val harness = harness(transport = transport)

        val result = harness.adapter.resolveDownload(
            SourceResolutionTarget("11735659", BOOK_PAGE_URL),
        )

        assertEquals(
            SourceResult.Refused("download link is outside the current Z-Library mirror selection"),
            result,
        )
        assertFalse(result is SourceResult.Resolved)
    }

    @Test
    fun aPageUrlWithUserInfoIsRefusedWithoutARequest() = runBlocking {
        val transport = ZLibraryTransport { error("No request is expected") }
        val harness = harness(transport = transport)
        val pageWithCredentials = "https://user:pass@z-lib.gd$BOOK_PATH"

        val detail = harness.adapter.detail(searchItem(pageWithCredentials))
        val download = harness.adapter.resolveDownload(
            SourceResolutionTarget("11735659", pageWithCredentials),
        )

        val refusal = SourceResult.Refused(
            "detail page is outside the current Z-Library mirror selection",
        )
        assertEquals(refusal, detail)
        assertEquals(refusal, download)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun anUnreadableSearchPageIsAnEmptySuccessAndRecordsNothing() = runBlocking {
        val unreadable = ZLibraryTransport { request ->
            zLibraryResponse(
                request.url,
                body = """<html><body><div id="searchResultBox"><z-bookcard></z-bookcard></div></body></html>""",
            )
        }
        val unreadableHarness = harness(transport = unreadable)

        val unreadableResult = unreadableHarness.adapter.search(SourceSearchRequest(query = "dune"))

        // A page that arrived and yielded nothing is a success with no items, so the search
        // pipeline, not the adapter, owns the degraded verdict.
        assertEquals(SourceResult.Success(emptyList(), 1), unreadableResult)
        assertEquals(SourceHealth.UNKNOWN, unreadableHarness.state().healthStatus)

        val empty = ZLibraryTransport { request ->
            zLibraryResponse(
                request.url,
                body = """<html><body><div id="searchResultBox"></div></body></html>""",
            )
        }
        val emptyHarness = harness(transport = empty)

        val emptyResult = emptyHarness.adapter.search(SourceSearchRequest(query = "dune"))

        assertEquals(SourceResult.Empty, emptyResult)
        assertEquals(SourceHealth.UNKNOWN, emptyHarness.state().healthStatus)
    }

    private class Harness(
        mirrors: List<SlumMirror>,
        transport: HttpTransport,
    ) {
        private val repository = SourceStateRepository(InMemorySourceStateDao())

        val adapter = ZLibrarySourceAdapter(
            mirrorSource = ZLibraryMirrorSource { mirrors },
            httpClientProvider = zLibraryHttpClientProvider(transport),
            sourceStateRepository = repository,
        )

        suspend fun state(): SourceState = repository.getAll().single { it.sourceId == SourceId.ZLIBRARY }
    }

    private fun harness(
        mirrors: List<SlumMirror> = listOf(ZLIBRARY_GD),
        transport: HttpTransport,
    ): Harness = Harness(mirrors, transport)

    private fun servingFixture(name: String): ZLibraryTransport =
        ZLibraryTransport { request ->
            zLibraryResponse(request.url, body = zLibraryFixture(name))
        }

    private fun searchItem(sourceUrl: String): SourceItem = SourceItem(
        sourceId = SourceId.ZLIBRARY,
        sourceRef = "11735659",
        sourceUrl = sourceUrl,
        title = "Dune",
        mediaType = MediaType.EBOOK,
        hashType = HashType.NONE,
    )

    private fun bookPageWithFileLink(link: String): String = """
        <html><body>
        <div class="cardBooks" data-book_id="11735659">
        <a class="btn btn-default addDownloadedBook" href="$link" data-book_id="11735659">epub</a>
        </div>
        </body></html>
    """.trimIndent()

    private fun transportCookie(headers: Map<String, String>): String =
        headers.entries.firstOrNull { it.key.equals("Cookie", ignoreCase = true) }?.value.orEmpty()

    private companion object {
        const val BOOK_PATH = "/book/11735659/e48a0d/dune.html"
        const val BOOK_PAGE_URL = "https://z-lib.gd$BOOK_PATH"
        const val SEARCH_PAGE_URL = "https://z-lib.gd/s/dune"

        val SOLVED_COOKIE =
            Regex("""c_token=AD6778374B6B57852650BB5783467A6652CF4C9497965; c_time=\d+""")

        val ZLIBRARY_GD = zLibraryMirror("https://z-lib.gd")
        val ZLIBRARY_SK = zLibraryMirror("https://z-lib.sk")
    }
}
