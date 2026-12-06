package com.goldrift.librora.data.sources.abb

import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AbbParserTest {
    private val parser = AbbParser()

    @Test
    fun parsesTheSearchCards() {
        val page = parser.parseSearch(
            abbFixture("search.html"),
            "https://audiobookbay.lu/?s=lord+of+the+rings",
        ) as AbbSearchPage.Results

        assertEquals(9, page.items.size)

        val lotr = page.items[0]
        assertEquals(SourceId.ABB, lotr.sourceId)
        assertEquals("lorhd-of-the-rings-complete-tolkien-works-jrr-tolkien", lotr.sourceRef)
        assertEquals(
            "https://audiobookbay.lu/abss/lorhd-of-the-rings-complete-tolkien-works-jrr-tolkien/",
            lotr.sourceUrl,
        )
        assertEquals("Lord of the Rings (Complete Tolkien works) - J.R.R Tolkien", lotr.title)
        assertNull(lotr.author)
        assertEquals("English", lotr.language)
        assertEquals(MediaType.AUDIOBOOK, lotr.mediaType)
        assertEquals(AssetFormat.M4B, lotr.format)
        assertEquals(14_280_766_259L, lotr.sizeBytes)
        assertEquals(ABB_LOTR_COVER, lotr.coverUrl)
        assertEquals(HashType.NONE, lotr.hashType)
        assertNull(lotr.hashValue)
        assertEquals(
            "AUDIOBOOK:SOURCE:ABB:lorhd-of-the-rings-complete-tolkien-works-jrr-tolkien",
            lotr.contentKey.value,
        )

        val saga = page.items[1]
        assertEquals(
            "The Lord of The Rings: Middle-Earth Complete Saga - J. R. R. Tolkien, Christopher Tolkien",
            saga.title,
        )
        assertEquals(
            "the-ulord-of-the-rings-middle-earth-complete-saga-j-r-r-tolkien-christopher-tolkien",
            saga.sourceRef,
        )
        assertEquals(14_753_212_661L, saga.sizeBytes)
        assertEquals(AssetFormat.M4B, saga.format)
        assertEquals(
            "https://images-na.ssl-images-amazon.com/images/I/315D57vkETL._SX321_BO1,204,203,200_.jpg",
            saga.coverUrl,
        )

        val unknownFormat = page.items[8]
        assertEquals("The Lord Of The Rings - JRR Tolkien", unknownFormat.title)
        assertEquals("thge-lord-of-the-rings-unknow", unknownFormat.sourceRef)
        assertNull(unknownFormat.format)
        assertEquals(2_126_008_811L, unknownFormat.sizeBytes)
        assertEquals("https://audiobookbay.lu/images/default_cover.jpg", unknownFormat.coverUrl)
    }

    @Test
    fun parsesTheSecondSearchPage() {
        val page = parser.parseSearch(
            abbFixture("search_page2.html"),
            "https://audiobookbay.lu/page/2/?s=lord+of+the+rings",
        ) as AbbSearchPage.Results

        assertEquals(9, page.items.size)
        assertEquals(
            "The Lord of the Rings Trilogy, Andy Serkis, Chapterized - J. R. R. Tolkien",
            page.items[0].title,
        )
        assertEquals(
            "ythe-lord-of-the-rings-trilogy-andy-serkis-chapterized-j-r-r-tolkien",
            page.items[0].sourceRef,
        )
    }

    @Test
    fun aRecognisableSearchPageWithoutPostsIsEmpty() {
        val page = parser.parseSearch(
            abbFixture("search_empty.html"),
            "https://audiobookbay.lu/?s=zzzqqxxnotarealbook",
        )

        assertEquals(AbbSearchPage.Empty, page)
    }

    @Test
    fun aPageThatIsNotAudiobookBayIsAParseFailure() {
        assertThrows(AbbParseException::class.java) {
            parser.parseSearch(NOT_ABB_PAGE, "https://audiobookbay.lu/?s=dune")
        }
    }

    @Test
    fun cardsThatYieldNoItemAreAParseFailure() {
        val html = """
            <html><body>
            <div class="post"><div class="postTitle"><h2>no link</h2></div></div>
            </body></html>
        """.trimIndent()

        val failure = assertThrows(AbbParseException::class.java) {
            parser.parseSearch(html, "https://audiobookbay.lu/?s=dune")
        }
        assertTrue(failure.message.orEmpty().contains("cards"))
    }

    @Test
    fun parsesTheDetailPage() {
        val detail = parser.parseDetail(abbFixture("detail.html"), ABB_CANONICAL_URL)

        assertEquals("Lord of the Rings (Complete Tolkien works) - J.R.R Tolkien", detail.title)
        assertEquals("J.R.R Tolkien", detail.authors)
        assertEquals(ABB_INFO_HASH, detail.infoHash)
        assertEquals("English", detail.language)
        assertEquals(AssetFormat.M4B, detail.format)
        assertEquals(14_280_766_259L, detail.sizeBytes)
        assertEquals(ABB_LOTR_COVER, detail.coverUrl)
    }

    @Test
    fun aDetailPageWithoutInfoHashIsAParseFailure() {
        val html = """<div class="postTitle"><h1 itemprop="name">A Book</h1></div>"""

        val failure = assertThrows(AbbParseException::class.java) {
            parser.parseDetail(html, ABB_CANONICAL_URL)
        }
        assertTrue(failure.message.orEmpty().contains("info hash"))
    }

    @Test
    fun aDetailPageWithoutTitleIsAParseFailure() {
        val failure = assertThrows(AbbParseException::class.java) {
            parser.parseDetail("<html><body><p>no book here</p></body></html>", ABB_CANONICAL_URL)
        }
        assertTrue(failure.message.orEmpty().contains("title"))
    }

    @Test
    fun theAudioBooksAliasIsCanonicalisedBeforeFetch() {
        assertEquals(
            "https://audiobookbay.lu/abss/test-book-ada-example/",
            parser.canonicalBookUrl(
                "http://www.audiobookbay.lu/audio-books/test-book-ada-example",
                "https://audiobookbay.lu".toHttpUrl(),
            ),
        )
        assertEquals(
            "https://www.audiobookbay.lu/abss/test-book-ada-example/",
            parser.canonicalBookUrl(
                "https://audiobookbay.lu/abss/test-book-ada-example/",
                "https://www.audiobookbay.lu".toHttpUrl(),
            ),
        )
    }

    @Test
    fun linksThatAreNotABookPageAreRejected() {
        val base = "https://audiobookbay.lu".toHttpUrl()

        for (url in listOf(
            "https://audiobookbay.lu.evil.example/abss/test-book/",
            "https://evil.example/abss/test-book/",
            "https://audiobookbay.lu/audio-books/tag/dutch/",
            "https://audiobookbay.lu/",
            "https://audiobookbay.lu/?s=test-book",
            "ftp://audiobookbay.lu/abss/test-book/",
            "test-book-ada-example",
            "https://audiobookbay.lu/abss/../../etc/passwd",
        )) {
            assertNull(url, parser.canonicalBookUrl(url, base))
        }
    }
}
