package com.goldrift.librora.data.sources.libgen

import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class LibGenParserTest {
    private val parser = LibGenParser()

    @Test
    fun parsesTheLiSearchTable() {
        val page = parser.parseSearch(
            libGenFixture("search_li.html"),
            "https://libgen.li/index.php?req=dune",
        )

        val items = (page as LibGenSearchPage.Results).items
        assertEquals(10, items.size)

        val dune = items[1]
        assertEquals(SourceId.LIBGEN, dune.sourceId)
        assertEquals("e7c75dc2964ce80c19cb69140aae8614", dune.sourceRef)
        assertEquals("e7c75dc2964ce80c19cb69140aae8614", dune.hashValue)
        assertEquals(HashType.MD5, dune.hashType)
        assertEquals(MediaType.EBOOK, dune.mediaType)
        assertEquals("Dune 1", dune.title)
        assertEquals("Frank Herbert - Le cycle de Dune - 1", dune.author)
        assertEquals("Presses Pocket", dune.publisher)
        assertEquals("French", dune.language)
        assertNull(dune.year)
        assertEquals(AssetFormat.EPUB, dune.format)
        assertEquals(799_744L, dune.sizeBytes)
        assertEquals("https://libgen.li/edition.php?id=143673667", dune.sourceUrl)
        assertEquals("EBOOK:MD5:e7c75dc2964ce80c19cb69140aae8614", dune.contentKey.value)

        val comic = items[0]
        assertEquals("Dune - The official Marvel Comics adaptation", comic.title)
        assertEquals(
            "Macchio, Ralph (sc.);Sienkiewicz, Bill (des.);Scheele, Christie (col.);",
            comic.author,
        )
        assertEquals("Marvel", comic.publisher)
        assertEquals(1984, comic.year)
        assertEquals("English", comic.language)
        assertEquals(26L * 1024 * 1024, comic.sizeBytes)
        assertNull(comic.format)
        assertEquals("e0d1e178d828288622b7ee6b8dc4dfbe", comic.hashValue)
        assertEquals("https://libgen.li/edition.php?id=317043", comic.sourceUrl)

        val azw3 = items[8]
        assertEquals("Heretics of Dune", azw3.title)
        assertEquals("Frank Herbert", azw3.author)
        assertEquals(1984, azw3.year)
        assertEquals(937L * 1024, azw3.sizeBytes)
        assertNull(azw3.format)
    }

    @Test
    fun parsesTheLegacySearchTableWithLowercaseMd5() {
        val page = parser.parseSearch(
            libGenFixture("search_legacy.html"),
            "https://libgen.is/index.php?req=anderson+aerodynamics",
        )

        val items = (page as LibGenSearchPage.Results).items
        assertEquals(10, items.size)

        val fundamentals = items[1]
        assertEquals(SourceId.LIBGEN, fundamentals.sourceId)
        assertEquals("12c79ec4c0a3fcc46f74894ac21f87a4", fundamentals.sourceRef)
        assertEquals("12c79ec4c0a3fcc46f74894ac21f87a4", fundamentals.hashValue)
        assertEquals(HashType.MD5, fundamentals.hashType)
        assertEquals("Fundamentals of Aerodynamics", fundamentals.title)
        assertEquals("John David Anderson", fundamentals.author)
        assertEquals("McGraw-Hill Companies", fundamentals.publisher)
        assertEquals(1984, fundamentals.year)
        assertEquals("English", fundamentals.language)
        assertEquals(22L * 1024 * 1024, fundamentals.sizeBytes)
        assertEquals(AssetFormat.PDF, fundamentals.format)
        assertEquals(
            "https://libgen.is/book/index.php?md5=12C79EC4C0A3FCC46F74894AC21F87A4",
            fundamentals.sourceUrl,
        )
        assertEquals("EBOOK:MD5:12c79ec4c0a3fcc46f74894ac21f87a4", fundamentals.contentKey.value)

        val djvu = items[0]
        assertEquals("Solutions manual to: Fundamentals of aerodynamics [2 ed.]", djvu.title)
        assertEquals("Anderson J.D.", djvu.author)
        assertNull(djvu.year)
        assertNull(djvu.format)
    }

    @Test
    fun aResultsTableWithoutAParseableRowIsAParserFailure() {
        val page = """
            <html><head><title>Library Genesis</title></head><body>
            <table id="tablelibgen"><tbody><tr><td>not a book row</td></tr></tbody></table>
            </body></html>
        """.trimIndent()

        assertThrows(LibGenParseException::class.java) {
            parser.parseSearch(page, "https://libgen.li/index.php?req=x")
        }
    }

    @Test
    fun aRecognisableSearchPageWithoutAResultsTableIsEmpty() {
        val page = parser.parseSearch(
            libGenFixture("search_empty.html"),
            "https://libgen.li/index.php?req=zzzqqxxnotarealbook",
        )

        assertEquals(LibGenSearchPage.Empty, page)
    }

    @Test
    fun aPageThatIsNotLibGenIsAParserFailure() {
        assertThrows(LibGenParseException::class.java) {
            parser.parseSearch(NOT_LIBGEN_PAGE, "https://example.com/index.php?req=x")
        }
    }

    @Test
    fun parsesTheLiDetailPage() {
        val detail = parser.parseDetail(
            libGenFixture("detail_li.html"),
            "https://libgen.li/edition.php?id=317043",
        )

        val page = checkNotNull(detail)
        assertEquals("e0d1e178d828288622b7ee6b8dc4dfbe", page.md5)
        assertEquals("Dune - The official Marvel Comics adaptation", page.title)
        assertEquals(
            "Macchio, Ralph (sc.);Sienkiewicz, Bill (des.);Scheele, Christie (col.);",
            page.author,
        )
        assertEquals("Marvel", page.publisher)
        assertEquals(1984, page.year)
        assertEquals("English", page.language)
        assertEquals(27_585_735L, page.sizeBytes)
        assertEquals(27_585_735L, page.exactSizeBytes)
        assertNull(page.format)
        assertNull(page.fileName)
        assertEquals(
            "https://libgen.li/get.php?md5=e0d1e178d828288622b7ee6b8dc4dfbe",
            page.downloadUrl,
        )
        assertEquals(
            "https://libgen.li/comicscovers/913000/e0d1e178d828288622b7ee6b8dc4dfbe_small.jpg",
            page.coverUrl,
        )
    }

    @Test
    fun parsesTheLegacyDetailPage() {
        val detail = parser.parseDetail(
            libGenFixture("detail_legacy.html"),
            "https://libgen.is/book/index.php?md5=F7D8DB14EB015FA886B0E4F7AA2F3CE7",
        )

        val page = checkNotNull(detail)
        assertEquals("f7d8db14eb015fa886b0e4f7aa2f3ce7", page.md5)
        assertEquals("Orientalism", page.title)
        assertEquals("Edward W Said", page.author)
        assertEquals("Pantheon Books", page.publisher)
        assertEquals(1978, page.year)
        assertEquals("English", page.language)
        assertEquals(1_757_290L, page.sizeBytes)
        assertEquals(1_757_290L, page.exactSizeBytes)
        assertEquals(AssetFormat.PDF, page.format)
        assertEquals("Edward W Said-Orientalism-Pantheon Books (1978).pdf", page.fileName)
        assertNull(page.downloadUrl)
        assertEquals(
            "https://libgen.is/covers/211000/f7d8db14eb015fa886b0e4f7aa2f3ce7.jpg",
            page.coverUrl,
        )
    }

    @Test
    fun aDisplayOnlyPageSizeIsNotAnExactSize() {
        val html = libGenFixture("detail_li.html").replace("26 MB (27585735 B)", "26 MB")

        val page = parser.parseDetail(html, "https://libgen.li/edition.php?id=317043")

        val detail = checkNotNull(page)
        assertNull(detail.exactSizeBytes)
        assertEquals(27_262_976L, detail.sizeBytes)
    }

    @Test
    fun aDetailPageWithoutMd5HasNoDetail() {
        val page = """
            <html><head><title>Library Genesis</title></head><body>
            <p><strong>Title:</strong> A Book</p>
            </body></html>
        """.trimIndent()

        assertNull(parser.parseDetail(page, "https://libgen.li/book/index.php"))
    }

    @Test
    fun readsTheDirectGetLinkOnlyForTheRequestedMd5() {
        val html = libGenFixture("detail_li.html")

        assertEquals(
            "https://libgen.li/get.php?md5=e0d1e178d828288622b7ee6b8dc4dfbe",
            parser.parseDownloadLink(html, "https://libgen.li/edition.php?id=317043", MD5),
        )
        assertNull(
            parser.parseDownloadLink(html, "https://libgen.li/edition.php?id=317043", OTHER_MD5),
        )
    }

    @Test
    fun readsTheGetLinkFromAnAdsPage() {
        val link = parser.parseDownloadLink(
            libGenFixture("ads_li.html"),
            "https://libgen.li/ads.php?md5=f7d8db14eb015fa886b0e4f7aa2f3ce7",
            "f7d8db14eb015fa886b0e4f7aa2f3ce7",
        )

        assertEquals(
            "https://libgen.li/get.php?md5=f7d8db14eb015fa886b0e4f7aa2f3ce7&key=QQQIHBCT9YEUQDIA",
            link,
        )
    }

    private companion object {
        const val MD5 = "e0d1e178d828288622b7ee6b8dc4dfbe"
        const val OTHER_MD5 = "f7d8db14eb015fa886b0e4f7aa2f3ce7"
    }
}
