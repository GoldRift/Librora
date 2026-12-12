package com.goldrift.librora.data.sources.libgen

import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.ChallengeProvider
import com.goldrift.librora.core.network.HttpTransport
import com.goldrift.librora.data.sources.SourceItem
import com.goldrift.librora.data.sources.SourceResolution
import com.goldrift.librora.data.sources.SourceResolutionTarget
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.sources.SourceSearchRequest
import com.goldrift.librora.data.sources.mirror.SlumMirror
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibGenSourceAdapterTest {
    @Test
    fun searchUsesTheIndexRouteWithTheEncodedQueryAndPage() = runBlocking {
        val transport = servingFixture("search_li.html")
        val adapter = adapter(listOf(LIBGEN_LI), transport)

        val result = adapter.search(SourceSearchRequest(query = "lord of the rings", page = 2))

        assertEquals(
            listOf("https://libgen.li/index.php?req=lord+of+the+rings&page=2"),
            transport.requests,
        )
        val success = result as SourceResult.Success
        assertEquals(2, success.page)
        assertEquals(10, success.items.size)
        assertEquals("EBOOK:MD5:e7c75dc2964ce80c19cb69140aae8614", success.items[1].contentKey.value)
    }

    @Test
    fun searchPageOneOmitsThePageParameter() = runBlocking {
        val transport = servingFixture("search_li.html")
        val adapter = adapter(listOf(LIBGEN_LI), transport)

        val result = adapter.search(SourceSearchRequest(query = "dune"))

        assertEquals(listOf("https://libgen.li/index.php?req=dune"), transport.requests)
        assertTrue(result is SourceResult.Success)
    }

    @Test
    fun searchRacesMirrorsSoASlowFirstMirrorDoesNotBurnTheBudget() = runTest {
        val transport = LibGenTransport { request ->
            when (request.url) {
                "https://libgen.bz/index.php?req=dune" -> {
                    delay(10_000)
                    libGenResponse(request.url, body = libGenFixture("search_li.html"))
                }

                "https://libgen.li/index.php?req=dune" ->
                    libGenResponse(request.url, body = libGenFixture("search_li.html"))

                else -> error("Unexpected request ${request.url}")
            }
        }
        val adapter = adapter(listOf(LIBGEN_BZ, LIBGEN_LI), transport)

        val result = adapter.search(SourceSearchRequest(query = "dune"))

        assertEquals(10, (result as SourceResult.Success).items.size)
        assertTrue(
            "search consumed ${testScheduler.currentTime}ms of virtual time",
            testScheduler.currentTime < 10_000,
        )
    }

    @Test
    fun searchReturnsTheWinnerWhileALoserIsStuckInABlockingCall() = runBlocking {
        val latch = CountDownLatch(1)
        val transport = LibGenTransport { request ->
            when (request.url) {
                "https://libgen.bz/index.php?req=dune" -> {
                    // A blocking call cannot be cancelled; the race must not await it.
                    latch.await(15, TimeUnit.SECONDS)
                    libGenResponse(request.url, body = libGenFixture("search_li.html"))
                }

                "https://libgen.li/index.php?req=dune" ->
                    libGenResponse(request.url, body = libGenFixture("search_li.html"))

                else -> error("Unexpected request ${request.url}")
            }
        }
        val adapter = adapter(listOf(LIBGEN_BZ, LIBGEN_LI), transport)

        val pending = async(Dispatchers.Default) {
            adapter.search(SourceSearchRequest(query = "dune"))
        }
        try {
            val result = withTimeoutOrNull(5_000) { pending.await() }

            assertEquals(10, (result as? SourceResult.Success)?.items?.size)
        } finally {
            latch.countDown()
            pending.cancel()
        }
    }

    @Test
    fun searchFallsBackToTheNextMirrorWhenTheFirstFails() = runBlocking {
        val transport = LibGenTransport { request ->
            when (request.url) {
                "https://libgen.bz/index.php?req=dune" -> libGenResponse(request.url, status = 500)
                "https://libgen.li/index.php?req=dune" ->
                    libGenResponse(request.url, body = libGenFixture("search_li.html"))
                else -> error("Unexpected request ${request.url}")
            }
        }
        val adapter = adapter(listOf(LIBGEN_BZ, LIBGEN_LI), transport)

        val result = adapter.search(SourceSearchRequest(query = "dune"))

        assertEquals(
            listOf(
                "https://libgen.bz/index.php?req=dune",
                "https://libgen.li/index.php?req=dune",
            ),
            transport.requests,
        )
        assertEquals(10, (result as SourceResult.Success).items.size)
    }

    @Test
    fun aBlockedMirrorDoesNotPreventTheNextMirrorFromServingTheResults() = runBlocking {
        val transport = LibGenTransport { request ->
            when (request.url) {
                "https://libgen.bz/index.php?req=dune" -> libGenResponse(
                    request.url,
                    status = 403,
                    body = CLOUDFLARE_CHALLENGE,
                )
                "https://libgen.li/index.php?req=dune" ->
                    libGenResponse(request.url, body = libGenFixture("search_li.html"))
                else -> error("Unexpected request ${request.url}")
            }
        }
        val adapter = adapter(listOf(LIBGEN_BZ, LIBGEN_LI), transport)

        val result = adapter.search(SourceSearchRequest(query = "dune"))

        assertEquals(10, (result as SourceResult.Success).items.size)
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun everyBlockedMirrorReportsTheLastChallenge() = runBlocking {
        val transport = LibGenTransport { request ->
            libGenResponse(request.url, status = 403, body = CLOUDFLARE_CHALLENGE)
        }
        val adapter = adapter(listOf(LIBGEN_BZ, LIBGEN_LI), transport)

        val result = adapter.search(SourceSearchRequest(query = "dune"))

        val blocked = result as SourceResult.Blocked
        assertEquals(ChallengeProvider.CLOUDFLARE, blocked.challenge.provider)
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun aChallengeOutranksThrottlingWhenEveryMirrorFails() = runBlocking {
        val transport = LibGenTransport { request ->
            if (request.url.startsWith("https://libgen.bz/")) {
                libGenResponse(request.url, status = 403, body = CLOUDFLARE_CHALLENGE)
            } else {
                libGenResponse(request.url, status = 500)
            }
        }
        val adapter = adapter(listOf(LIBGEN_BZ, LIBGEN_LI), transport)

        val result = adapter.search(SourceSearchRequest(query = "dune"))

        assertTrue(result is SourceResult.Blocked)
    }

    @Test
    fun throttlingOutranksAParseFailureWhenEveryMirrorFails() = runBlocking {
        val transport = LibGenTransport { request ->
            if (request.url.startsWith("https://libgen.bz/")) {
                libGenResponse(request.url, status = 500)
            } else {
                libGenResponse(request.url, body = NOT_LIBGEN_PAGE)
            }
        }
        val adapter = adapter(listOf(LIBGEN_BZ, LIBGEN_LI), transport)

        val result = adapter.search(SourceSearchRequest(query = "dune"))

        assertTrue(result is SourceResult.RateLimited)
    }

    @Test
    fun anUnparseablePageIsAnErrorAfterEveryMirrorFails() = runBlocking {
        val transport = LibGenTransport { request ->
            libGenResponse(request.url, body = NOT_LIBGEN_PAGE)
        }
        val adapter = adapter(listOf(LIBGEN_BZ, LIBGEN_LI), transport)

        val result = adapter.search(SourceSearchRequest(query = "dune"))

        val error = (result as SourceResult.Error).cause
        assertTrue(error is LibGenParseException)
    }

    @Test
    fun aSearchPageWithoutResultsIsEmpty() = runBlocking {
        val transport = servingFixture("search_empty.html")
        val adapter = adapter(listOf(LIBGEN_LI), transport)

        val result = adapter.search(SourceSearchRequest(query = "zzzqqxxnotarealbook"))

        assertEquals(SourceResult.Empty, result)
    }

    @Test
    fun noMirrorsIsRefusedWithoutAnyRequest() = runBlocking {
        val transport = LibGenTransport { error("No request is expected") }
        val adapter = adapter(emptyList(), transport)

        val result = adapter.search(SourceSearchRequest(query = "dune"))

        assertEquals(SourceResult.Refused("no LibGen mirrors available"), result)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun detailReturnsTheCanonicalMd5Item() = runBlocking {
        val transport = LibGenTransport { request ->
            assertEquals("https://libgen.li/edition.php?id=317043", request.url)
            libGenResponse(request.url, body = libGenFixture("detail_li.html"))
        }
        val adapter = adapter(listOf(LIBGEN_LI), transport)

        val result = adapter.detail(
            sourceItem("https://libgen.li/edition.php?id=317043", MD5),
        )

        val success = result as SourceResult.Success
        assertEquals(1, success.page)
        val item = success.items.single()
        assertEquals(SourceId.LIBGEN, item.sourceId)
        assertEquals("e0d1e178d828288622b7ee6b8dc4dfbe", item.sourceRef)
        assertEquals("e0d1e178d828288622b7ee6b8dc4dfbe", item.hashValue)
        assertEquals(HashType.MD5, item.hashType)
        assertEquals(MediaType.EBOOK, item.mediaType)
        assertEquals("Dune - The official Marvel Comics adaptation", item.title)
        assertEquals(
            "Macchio, Ralph (sc.);Sienkiewicz, Bill (des.);Scheele, Christie (col.);",
            item.author,
        )
        assertEquals("Marvel", item.publisher)
        assertEquals(1984, item.year)
        assertEquals("English", item.language)
        assertEquals(27_585_735L, item.sizeBytes)
        assertEquals("https://libgen.li/edition.php?id=317043", item.sourceUrl)
        assertEquals("EBOOK:MD5:e0d1e178d828288622b7ee6b8dc4dfbe", item.contentKey.value)
    }

    @Test
    fun legacyDetailReturnsTheCanonicalMd5Item() = runBlocking {
        val transport = LibGenTransport { request ->
            assertEquals("https://libgen.is/book/index.php?md5=F7D8DB14EB015FA886B0E4F7AA2F3CE7", request.url)
            libGenResponse(request.url, body = libGenFixture("detail_legacy.html"))
        }
        val adapter = adapter(listOf(LIBGEN_IS), transport)

        val result = adapter.detail(
            sourceItem("https://libgen.is/book/index.php?md5=F7D8DB14EB015FA886B0E4F7AA2F3CE7", LEGACY_MD5),
        )

        val item = (result as SourceResult.Success).items.single()
        assertEquals("f7d8db14eb015fa886b0e4f7aa2f3ce7", item.hashValue)
        assertEquals("Orientalism", item.title)
        assertEquals("Edward W Said", item.author)
        assertEquals("Pantheon Books", item.publisher)
        assertEquals(1978, item.year)
        assertEquals(AssetFormat.PDF, item.format)
        assertEquals(1_757_290L, item.sizeBytes)
    }

    @Test
    fun aDetailPageOutsideTheSelectionIsRefusedWithoutARequest() = runBlocking {
        val transport = LibGenTransport { error("No request is expected") }
        val adapter = adapter(listOf(LIBGEN_LI), transport)

        val result = adapter.detail(
            sourceItem("https://example.com/book/index.php?md5=$MD5", MD5),
        )

        assertTrue(result is SourceResult.Refused)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun aDetailPageWithoutMd5IsRefused() = runBlocking {
        val page = """
            <html><head><title>Library Genesis</title></head><body>
            <p><strong>Title:</strong> A Book</p>
            </body></html>
        """.trimIndent()
        val transport = LibGenTransport { request -> libGenResponse(request.url, body = page) }
        val adapter = adapter(listOf(LIBGEN_LI), transport)

        val result = adapter.detail(sourceItem("https://libgen.li/book/index.php", MD5))

        assertEquals(SourceResult.Refused("page is not a LibGen detail page"), result)
    }

    @Test
    fun resolveDownloadReturnsTheMirrorGetLink() = runBlocking {
        val transport = LibGenTransport { request ->
            libGenResponse(request.url, body = libGenFixture("detail_li.html"))
        }
        val adapter = adapter(listOf(LIBGEN_LI), transport)

        val result = adapter.resolveDownload(
            SourceResolutionTarget(MD5, "https://libgen.li/edition.php?id=317043"),
        )

        assertEquals(
            SourceResult.Resolved(
                SourceResolution.Download(
                    "https://libgen.li/get.php?md5=e0d1e178d828288622b7ee6b8dc4dfbe",
                    sizeBytes = 27_585_735L,
                ),
            ),
            result,
        )
        assertEquals(listOf("https://libgen.li/edition.php?id=317043"), transport.requests)
    }

    @Test
    fun aDisplayOnlyPageSizeIsNotPassedOnAsAnExactSize() = runBlocking {
        val page = libGenFixture("detail_li.html").replace("26 MB (27585735 B)", "26 MB")
        val transport = LibGenTransport { request -> libGenResponse(request.url, body = page) }
        val adapter = adapter(listOf(LIBGEN_LI), transport)

        val result = adapter.resolveDownload(
            SourceResolutionTarget(MD5, "https://libgen.li/edition.php?id=317043"),
        )

        assertEquals(
            SourceResult.Resolved(
                SourceResolution.Download(
                    "https://libgen.li/get.php?md5=e0d1e178d828288622b7ee6b8dc4dfbe",
                ),
            ),
            result,
        )
    }

    @Test
    fun aLegacyDetailResolvesThroughTheSameMirrorAdsPage() = runBlocking {
        val transport = LibGenTransport { request ->
            when (request.url) {
                "https://libgen.is/book/index.php?md5=F7D8DB14EB015FA886B0E4F7AA2F3CE7" ->
                    libGenResponse(request.url, body = libGenFixture("detail_legacy.html"))
                "https://libgen.is/ads.php?md5=f7d8db14eb015fa886b0e4f7aa2f3ce7" ->
                    libGenResponse(request.url, body = libGenFixture("ads_li.html"))
                else -> error("Unexpected request ${request.url}")
            }
        }
        val adapter = adapter(listOf(LIBGEN_IS), transport)

        val result = adapter.resolveDownload(
            SourceResolutionTarget(LEGACY_MD5.uppercase(), LEGACY_PAGE_URL),
        )

        assertEquals(
            SourceResult.Resolved(
                SourceResolution.Download(
                    "https://libgen.is/get.php?md5=f7d8db14eb015fa886b0e4f7aa2f3ce7&key=QQQIHBCT9YEUQDIA",
                    "Edward W Said-Orientalism-Pantheon Books (1978).pdf",
                    sizeBytes = 1_757_290L,
                ),
            ),
            result,
        )
        assertEquals(
            listOf(
                "https://libgen.is/book/index.php?md5=F7D8DB14EB015FA886B0E4F7AA2F3CE7",
                "https://libgen.is/ads.php?md5=f7d8db14eb015fa886b0e4f7aa2f3ce7",
            ),
            transport.requests,
        )
    }

    @Test
    fun resolveDownloadWithoutAnyLinkIsRefused() = runBlocking {
        val transport = LibGenTransport { request ->
            when {
                request.url.contains("book/index.php") ->
                    libGenResponse(request.url, body = libGenFixture("detail_legacy.html"))
                else -> libGenResponse(
                    request.url,
                    body = "<html><head><title>Library Genesis</title></head><body>none</body></html>",
                )
            }
        }
        val adapter = adapter(listOf(LIBGEN_IS), transport)

        val result = adapter.resolveDownload(SourceResolutionTarget(LEGACY_MD5, LEGACY_PAGE_URL))

        assertEquals(SourceResult.Refused("no direct download link"), result)
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun resolveDownloadRejectsANonMd5SourceReferenceWithoutARequest() = runBlocking {
        val transport = LibGenTransport { error("No request is expected") }
        val adapter = adapter(listOf(LIBGEN_LI), transport)

        val result = adapter.resolveDownload(
            SourceResolutionTarget("not-an-md5", "https://libgen.li/edition.php?id=317043"),
        )

        assertTrue(result is SourceResult.Refused)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun resolveDownloadRejectsAPageOutsideTheSelectionWithoutARequest() = runBlocking {
        val transport = LibGenTransport { error("No request is expected") }
        val adapter = adapter(listOf(LIBGEN_LI), transport)

        val result = adapter.resolveDownload(
            SourceResolutionTarget(MD5, "https://example.com/edition.php?id=317043"),
        )

        assertTrue(result is SourceResult.Refused)
        assertTrue(transport.requests.isEmpty())
    }

    private fun adapter(mirrors: List<SlumMirror>, transport: HttpTransport): LibGenSourceAdapter =
        LibGenSourceAdapter(
            mirrorSource = LibGenMirrorSource { mirrors },
            httpClientProvider = libGenHttpClientProvider(transport),
        )

    private fun servingFixture(name: String): LibGenTransport =
        LibGenTransport { request ->
            libGenResponse(request.url, body = libGenFixture(name))
        }

    private fun sourceItem(sourceUrl: String, md5: String): SourceItem = SourceItem(
        sourceId = SourceId.LIBGEN,
        sourceRef = md5,
        sourceUrl = sourceUrl,
        title = "A Book",
        mediaType = MediaType.EBOOK,
        hashType = HashType.MD5,
        hashValue = md5,
    )

    private companion object {
        const val MD5 = "e0d1e178d828288622b7ee6b8dc4dfbe"
        const val LEGACY_MD5 = "f7d8db14eb015fa886b0e4f7aa2f3ce7"
        const val LEGACY_PAGE_URL =
            "https://libgen.is/book/index.php?md5=F7D8DB14EB015FA886B0E4F7AA2F3CE7"

        val LIBGEN_LI = libGenMirror("https://libgen.li")
        val LIBGEN_IS = libGenMirror("https://libgen.is")
        val LIBGEN_BZ = libGenMirror("https://libgen.bz")
    }
}
