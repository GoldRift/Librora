package com.goldrift.librora.data.sources.zlibrary

import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ZLibraryParserTest {
    private val parser = ZLibraryParser()

    @Test
    fun parsesTheSearchCards() {
        val page = parser.parseSearch(
            zLibraryFixture("search.html"),
            "https://z-lib.gd/s/dune",
        )

        val items = (page as ZLibrarySearchPage.Results).items
        assertEquals(3, items.size)

        val dune = items[0]
        assertEquals(SourceId.ZLIBRARY, dune.sourceId)
        assertEquals("11735659", dune.sourceRef)
        assertEquals("https://z-lib.gd/book/11735659/e48a0d/dune.html", dune.sourceUrl)
        assertEquals("Dune", dune.title)
        assertEquals("Frank Herbert", dune.author)
        assertEquals(
            "https://s3proxy.cdn-zlib.sk/covers100/collections/userbooks/" +
                "dd995d99a24f9a7645183b5352e620ebfcc5280857e8ed23d033927eb9ce531b.jpg",
            dune.coverUrl,
        )
        assertEquals("English", dune.language)
        assertEquals(2003, dune.year)
        assertEquals(AssetFormat.EPUB, dune.format)
        assertEquals(1_939_865L, dune.sizeBytes)
        assertEquals(MediaType.EBOOK, dune.mediaType)
        assertEquals(HashType.NONE, dune.hashType)
        assertNull(dune.hashValue)
        assertEquals("EBOOK:SOURCE:ZLIBRARY:11735659", dune.contentKey.value)

        val ace = items[1]
        assertEquals("1490631", ace.sourceRef)
        assertEquals("https://z-lib.gd/book/1490631/fdac7d/dune.html", ace.sourceUrl)
        assertEquals(1999, ace.year)
        assertEquals(748_544L, ace.sizeBytes)

        val mobi = items[2]
        assertEquals("1238984", mobi.sourceRef)
        assertNull(mobi.year)
        assertNull(mobi.format)
        assertEquals(1_373_634L, mobi.sizeBytes)
    }

    @Test
    fun dropsCardWithoutTitleInsteadOfThrowing() {
        val page = parser.parseSearch(
            """
            <html><body><div id="searchResultBox">
                <z-bookcard id="11735659" href="/book/11735659/e48a0d/dune.html" language="English" year="2003" extension="epub" filesize="1.85 MB">
                    <div slot="title">Dune</div>
                    <div slot="author">Frank Herbert</div>
                </z-bookcard>
                <z-bookcard id="1490631" href="/book/1490631/fdac7d/dune.html" language="English" year="1999" extension="epub" filesize="731 KB">
                    <div slot="author">Frank Herbert</div>
                </z-bookcard>
            </div></body></html>
            """.trimIndent(),
            "https://z-lib.gd/s/dune",
        )

        val items = (page as ZLibrarySearchPage.Results).items
        assertEquals(1, items.size)
        assertEquals("11735659", items[0].sourceRef)
        assertEquals("Dune", items[0].title)
    }

    @Test
    fun separatesAnEmptyPageFromAnUnreadableOne() {
        val empty = parser.parseSearch(
            """<html><body><div id="searchResultBox"></div></body></html>""",
            "https://z-lib.gd/s/dune",
        )
        assertEquals(ZLibrarySearchPage.Empty, empty)

        val unreadable = parser.parseSearch(
            """<html><body><div id="searchResultBox"><z-bookcard></z-bookcard></div></body></html>""",
            "https://z-lib.gd/s/dune",
        )
        assertEquals(ZLibrarySearchPage.Unparsed, unreadable)
    }

    @Test
    fun aDegradedSearchShellWithoutResultBoxIsUnparsedNotAPageRefusal() {
        // The live degraded page (2026-12-12): search form and title intact, the result box
        // replaced by a "temporary unavailable" banner.
        val degraded = parser.parseSearch(
            """
            <html><head><title>dune: search on Z-Library</title></head><body>
            <form id="searchForm" action="javascript:void(0);"></form>
            <div class="alert">Search service temporary unavailable!</div>
            </body></html>
            """.trimIndent(),
            "https://z-lib.gd/s/dune",
        )

        assertEquals(ZLibrarySearchPage.Unparsed, degraded)
    }

    @Test
    fun parsesTheBookPage() {
        val detail = parser.parseDetail(
            zLibraryFixture("book.html"),
            "https://z-lib.gd/book/11735659/e48a0d/dune.html",
        ) ?: error("The book fixture must parse")

        assertEquals("11735659", detail.bookId)
        assertEquals("Dune", detail.title)
        assertEquals("Frank Herbert", detail.author)
        assertEquals("english", detail.language)
        assertEquals(2003, detail.year)
        assertEquals("Penguin Publishing Group", detail.publisher)
        assertEquals(AssetFormat.EPUB, detail.format)
        assertEquals(1_939_865L, detail.sizeBytes)
        assertEquals("https://z-lib.gd/dl/11735659/6ed06d", detail.downloadUrl)
        assertEquals(
            "https://s3proxy.cdn-zlib.sk/covers300/collections/userbooks/" +
                "dd995d99a24f9a7645183b5352e620ebfcc5280857e8ed23d033927eb9ce531b.jpg",
            detail.coverUrl,
        )
        val description = detail.description ?: error("The book fixture carries a description")
        assertTrue(description.startsWith("Frank Herbert's classic masterpiece"))
        assertTrue(description.length > 200)
    }

    @Test
    fun refusesASearchPageAsADetail() {
        assertNull(
            parser.parseDetail(
                zLibraryFixture("search.html"),
                "https://z-lib.gd/s/dune",
            ),
        )
    }

    @Test
    fun refusesABookPageAsASearchPage() {
        assertThrows(ZLibraryParseException::class.java) {
            parser.parseSearch(
                zLibraryFixture("book.html"),
                "https://z-lib.gd/book/11735659/e48a0d/dune.html",
            )
        }
    }

    @Test
    fun prefersTheCardFileLink() {
        assertEquals(
            "https://z-lib.gd/dl/11735659/2c7fbc",
            parser.parseFileLink(
                zLibraryFixture("search.html"),
                "https://z-lib.gd/s/dune",
                "11735659",
            ),
        )
    }

    @Test
    fun fallsBackToTheBookPageFileLink() {
        assertEquals(
            "https://z-lib.gd/dl/11735659/6ed06d",
            parser.parseFileLink(
                zLibraryFixture("book.html"),
                "https://z-lib.gd/book/11735659/e48a0d/dune.html",
                "11735659",
            ),
        )
    }

    @Test
    fun keepsUserInfoInTheLinkSoTheCallerCanRefuseIt() {
        val html = """
            <html><body>
            <div class="cardBooks" data-book_id="11735659">
            <a class="addDownloadedBook" href="https://user:pass@z-lib.gd/dl/11735659/6ed06d">epub</a>
            </div>
            </body></html>
        """.trimIndent()

        assertEquals(
            "https://user:pass@z-lib.gd/dl/11735659/6ed06d",
            parser.parseFileLink(
                html,
                "https://z-lib.gd/book/11735659/e48a0d/dune.html",
                "11735659",
            ),
        )
    }

    @Test
    fun neverReturnsAnotherBooksFileLink() {
        assertNull(
            parser.parseFileLink(
                zLibraryFixture("book.html"),
                "https://z-lib.gd/book/11735659/e48a0d/dune.html",
                "1490631",
            ),
        )
    }
}
