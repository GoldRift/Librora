package com.goldrift.librora.data.sources.abb

import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.ChallengeProvider
import com.goldrift.librora.data.sources.SourceItem
import com.goldrift.librora.data.sources.SourceResolution
import com.goldrift.librora.data.sources.SourceResolutionTarget
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.sources.SourceSearchRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AbbSourceAdapterTest {
    @Test
    fun searchUsesTheSearchQueryOnTheDefaultBase() = runBlocking {
        val transport = servingFixture("search.html")
        val adapter = abbAdapter(transport)

        val result = adapter.search(SourceSearchRequest(query = "lord of the rings"))

        assertEquals(
            listOf("https://audiobookbay.lu/?s=lord+of+the+rings"),
            transport.requests,
        )
        val success = result as SourceResult.Success
        assertEquals(1, success.page)
        assertEquals(9, success.items.size)
        assertEquals(
            "AUDIOBOOK:SOURCE:ABB:thge-lord-of-the-rings-unknow",
            success.items[8].contentKey.value,
        )
    }

    @Test
    fun searchUsesThePageRouteForLaterPages() = runBlocking {
        val transport = servingFixture("search_page2.html")
        val adapter = abbAdapter(transport)

        val result = adapter.search(SourceSearchRequest(query = "lord of the rings", page = 2))

        assertEquals(
            listOf("https://audiobookbay.lu/page/2/?s=lord+of+the+rings"),
            transport.requests,
        )
        assertEquals(2, (result as SourceResult.Success).page)
    }

    @Test
    fun searchUsesTheConfiguredBase() = runBlocking {
        val transport = servingFixture("search.html")
        val adapter = abbAdapter(transport, baseUrl = "https://www.audiobookbay.lu")

        adapter.search(SourceSearchRequest(query = "dune"))

        assertEquals(listOf("https://www.audiobookbay.lu/?s=dune"), transport.requests)
    }

    @Test
    fun searchMapsABlockedResponse() = runBlocking {
        val transport = AbbTransport { request ->
            abbResponse(request.url, status = 403, body = CLOUDFLARE_CHALLENGE)
        }
        val adapter = abbAdapter(transport)

        val result = adapter.search(SourceSearchRequest(query = "dune"))

        val blocked = result as SourceResult.Blocked
        assertEquals(ChallengeProvider.CLOUDFLARE, blocked.challenge.provider)
    }

    @Test
    fun searchMapsAThrottledResponse() = runBlocking {
        val transport = AbbTransport { request -> abbResponse(request.url, status = 500) }
        val adapter = abbAdapter(transport)

        val result = adapter.search(SourceSearchRequest(query = "dune"))

        assertEquals(SourceResult.RateLimited(null), result)
    }

    @Test
    fun searchMapsAPermanentFailureToAnError() = runBlocking {
        val transport = AbbTransport { request -> abbResponse(request.url, status = 404) }
        val adapter = abbAdapter(transport)

        val result = adapter.search(SourceSearchRequest(query = "dune"))

        val failure = (result as SourceResult.Error).cause
        assertTrue(failure is AbbSourceException)
        assertEquals("HTTP 404", failure.message)
    }

    @Test
    fun aBrokenSearchPageIsAnError() = runBlocking {
        val transport = AbbTransport { request -> abbResponse(request.url, body = NOT_ABB_PAGE) }
        val adapter = abbAdapter(transport)

        val result = adapter.search(SourceSearchRequest(query = "dune"))

        assertTrue((result as SourceResult.Error).cause is AbbParseException)
    }

    @Test
    fun aSearchPageWithoutResultsIsEmpty() = runBlocking {
        val transport = servingFixture("search_empty.html")
        val adapter = abbAdapter(transport)

        val result = adapter.search(SourceSearchRequest(query = "zzzqqxxnotarealbook"))

        assertEquals(SourceResult.Empty, result)
    }

    @Test
    fun aRefusedBaseIsReportedWithoutARequest() = runBlocking {
        val transport = AbbTransport { error("No request is expected") }
        val adapter = abbAdapter(transport, baseUrl = "https://audiobookbay.example")

        val result = adapter.search(SourceSearchRequest(query = "dune"))

        val refused = result as SourceResult.Refused
        assertTrue(refused.reason.contains("HOST_NOT_ALLOWED"))
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun detailFetchesOnlyTheCanonicalAbssUrlForTheAudioBooksAlias() = runBlocking {
        val transport = servingFixture("detail.html")
        val adapter = abbAdapter(transport)
        val alias = "https://www.audiobookbay.lu/audio-books/$ABB_SLUG/"

        val result = adapter.detail(provisionalItem(alias))

        assertEquals(listOf(ABB_CANONICAL_URL), transport.requests)

        val success = result as SourceResult.Success
        assertEquals(1, success.page)
        val item = success.items.single()
        assertEquals(SourceId.ABB, item.sourceId)
        assertEquals(ABB_INFO_HASH, item.sourceRef)
        assertEquals(ABB_INFO_HASH, item.hashValue)
        assertEquals(HashType.BTIH, item.hashType)
        assertEquals(MediaType.AUDIOBOOK, item.mediaType)
        assertEquals("Lord of the Rings (Complete Tolkien works) - J.R.R Tolkien", item.title)
        assertEquals("J.R.R Tolkien", item.author)
        assertEquals("English", item.language)
        assertEquals(AssetFormat.M4B, item.format)
        assertEquals(14_280_766_259L, item.sizeBytes)
        assertEquals(ABB_LOTR_COVER, item.coverUrl)
        assertEquals(ABB_CANONICAL_URL, item.sourceUrl)
        assertEquals("AUDIOBOOK:BTIH:$ABB_INFO_HASH", item.contentKey.value)
    }

    @Test
    fun aDetailPageOnAForeignHostIsRefusedWithoutARequest() = runBlocking {
        val transport = AbbTransport { error("No request is expected") }
        val adapter = abbAdapter(transport)

        val result = adapter.detail(provisionalItem("https://example.com/abss/$ABB_SLUG/"))

        assertTrue(result is SourceResult.Refused)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun aNonBookPathIsRefusedWithoutARequest() = runBlocking {
        val transport = AbbTransport { error("No request is expected") }
        val adapter = abbAdapter(transport)

        val result = adapter.detail(provisionalItem("https://audiobookbay.lu/audio-books/tag/dutch/"))

        assertTrue(result is SourceResult.Refused)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun aDetailPageWithoutInfoHashIsRefused() = runBlocking {
        val transport = AbbTransport { request ->
            abbResponse(
                request.url,
                body = """<div class="postTitle"><h1 itemprop="name">A Book</h1></div>""",
            )
        }
        val adapter = abbAdapter(transport)

        val result = adapter.detail(provisionalItem(ABB_CANONICAL_URL))

        val refused = result as SourceResult.Refused
        assertTrue(refused.reason.contains("info hash"))
    }

    @Test
    fun aDetailPageWithoutTitleIsRefused() = runBlocking {
        val transport = AbbTransport { request ->
            abbResponse(request.url, body = "<html><body><p>no book here</p></body></html>")
        }
        val adapter = abbAdapter(transport)

        val result = adapter.detail(provisionalItem(ABB_CANONICAL_URL))

        val refused = result as SourceResult.Refused
        assertTrue(refused.reason.contains("title"))
    }

    @Test
    fun resolveTorrentReturnsTheHashAndTheLocallyBuiltMagnet() = runBlocking {
        val transport = servingFixture("detail.html")
        val adapter = abbAdapter(transport)
        val target = SourceResolutionTarget(
            sourceRef = ABB_INFO_HASH.uppercase(),
            sourceUrl = "https://www.audiobookbay.lu/abss/$ABB_SLUG/",
        )

        val result = adapter.resolveTorrent(target)

        assertEquals(listOf(ABB_CANONICAL_URL), transport.requests)
        assertEquals(
            SourceResult.Resolved(
                SourceResolution.Torrent(
                    infoHash = ABB_INFO_HASH,
                    magnetUri = "magnet:?xt=urn:btih:$ABB_INFO_HASH" +
                        "&dn=Lord%20of%20the%20Rings%20%28Complete%20Tolkien%20works%29" +
                        "%20-%20J.R.R%20Tolkien",
                ),
            ),
            result,
        )
    }

    @Test
    fun resolveTorrentAcceptsAProvisionalSlugTarget() = runBlocking {
        val transport = servingFixture("detail.html")
        val adapter = abbAdapter(transport)
        val target = SourceResolutionTarget(
            sourceRef = ABB_SLUG,
            sourceUrl = "https://audiobookbay.lu/audio-books/$ABB_SLUG/",
        )

        val result = adapter.resolveTorrent(target)

        assertEquals(listOf(ABB_CANONICAL_URL), transport.requests)
        val resolved = (result as SourceResult.Resolved).resolution as SourceResolution.Torrent
        assertEquals(ABB_INFO_HASH, resolved.infoHash)
    }

    @Test
    fun resolveTorrentRefusesAReferenceForADifferentTorrent() = runBlocking {
        val transport = servingFixture("detail.html")
        val adapter = abbAdapter(transport)
        val target = SourceResolutionTarget(
            sourceRef = "0123456789abcdef0123456789abcdef01234567",
            sourceUrl = ABB_CANONICAL_URL,
        )

        val result = adapter.resolveTorrent(target)

        val refused = result as SourceResult.Refused
        assertTrue(refused.reason.contains("does not match"))
    }

    @Test
    fun resolveTorrentRefusesAPageWithoutInfoHash() = runBlocking {
        val transport = AbbTransport { request ->
            abbResponse(
                request.url,
                body = """<div class="postTitle"><h1 itemprop="name">A Book</h1></div>""",
            )
        }
        val adapter = abbAdapter(transport)

        val result = adapter.resolveTorrent(SourceResolutionTarget(ABB_SLUG, ABB_CANONICAL_URL))

        val refused = result as SourceResult.Refused
        assertTrue(refused.reason.contains("info hash"))
    }

    @Test
    fun resolveTorrentWithARefusedBaseMakesNoRequest() = runBlocking {
        val transport = AbbTransport { error("No request is expected") }
        val adapter = abbAdapter(transport, baseUrl = "http://audiobookbay.lu")

        val result = adapter.resolveTorrent(
            SourceResolutionTarget(ABB_INFO_HASH, ABB_CANONICAL_URL),
        )

        val refused = result as SourceResult.Refused
        assertTrue(refused.reason.contains("NOT_HTTPS"))
        assertTrue(transport.requests.isEmpty())
    }

    private fun servingFixture(name: String): AbbTransport =
        AbbTransport { request -> abbResponse(request.url, body = abbFixture(name)) }

    private fun provisionalItem(sourceUrl: String): SourceItem = SourceItem(
        sourceId = SourceId.ABB,
        sourceRef = ABB_SLUG,
        sourceUrl = sourceUrl,
        title = "A Book",
        mediaType = MediaType.AUDIOBOOK,
        hashType = HashType.NONE,
    )
}
