package com.goldrift.librora.domain.search

import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchResultAccumulatorTest {
    @Test
    fun twoSourcesReturningTheSameMd5MergeIntoOneResultWithTheEnabledFirstPrimary() {
        val accumulator = SearchResultAccumulator(listOf(SourceId.LIBGEN, SourceId.ZLIBRARY))
        val zlibrary = md5Item(SourceId.ZLIBRARY, DUNE_MD5, sourceRef = "book-101")
        val libgen = md5Item(SourceId.LIBGEN, DUNE_MD5)

        val results = accumulator.merge(listOf(zlibrary, libgen))

        assertEquals(
            listOf("EBOOK:MD5:0123456789abcdef0123456789abcdef"),
            results.map { it.contentKey.value },
        )
        assertEquals(2, results.single().occurrences.size)
        assertEquals(1, results.single().occurrences.count { it.isPrimary })
        assertEquals(SourceId.LIBGEN, results.single().primary.item.sourceId)
    }

    @Test
    fun thePrimaryFollowsTheEnabledOrderNotTheArrivalOrder() {
        val enabled = listOf(SourceId.LIBGEN, SourceId.ZLIBRARY)
        val libgen = md5Item(SourceId.LIBGEN, DUNE_MD5)
        val zlibrary = md5Item(SourceId.ZLIBRARY, DUNE_MD5, sourceRef = "book-101")
        val unlistedAnnas = md5Item(SourceId.ANNAS, DUNE_MD5, sourceRef = "annas-1")

        val inEnabledOrder = SearchResultAccumulator(enabled).merge(listOf(libgen, zlibrary, unlistedAnnas))
        val reversed = SearchResultAccumulator(enabled).merge(listOf(unlistedAnnas, zlibrary, libgen))

        val interleaved = SearchResultAccumulator(enabled)
        val afterFirstPage = interleaved.merge(listOf(zlibrary))
        val afterSecondPage = interleaved.merge(listOf(unlistedAnnas, libgen))

        assertEquals(SourceId.ZLIBRARY, afterFirstPage.single().primary.item.sourceId)
        assertEquals(SourceId.LIBGEN, inEnabledOrder.single().primary.item.sourceId)
        assertEquals(SourceId.LIBGEN, reversed.single().primary.item.sourceId)
        assertEquals(SourceId.LIBGEN, afterSecondPage.single().primary.item.sourceId)
        assertEquals(3, afterSecondPage.single().occurrences.size)

        // ANNAS is absent from the enabled order, so it ranks after LIBGEN and ZLIBRARY.
        val unlistedOnly = SearchResultAccumulator(enabled).merge(listOf(unlistedAnnas, zlibrary))
        assertEquals(SourceId.ZLIBRARY, unlistedOnly.single().primary.item.sourceId)
    }

    @Test
    fun aProvisionalZLibraryItemNeverMergesWithALibgenItemOfTheSameTitleAndAuthor() {
        val accumulator = SearchResultAccumulator(listOf(SourceId.LIBGEN, SourceId.ZLIBRARY))
        val zlibrary = searchItem(SourceId.ZLIBRARY, "Dune", author = "Frank Herbert")
        val libgen = md5Item(SourceId.LIBGEN, DUNE_MD5)

        val results = accumulator.merge(listOf(zlibrary, libgen))

        assertEquals(
            listOf(
                "EBOOK:SOURCE:ZLIBRARY:ref-Dune",
                "EBOOK:MD5:0123456789abcdef0123456789abcdef",
            ),
            results.map { it.contentKey.value },
        )
        assertEquals(1, results.first().occurrences.size)
        assertEquals(1, results.last().occurrences.size)
    }

    @Test
    fun anEbookAndAnAudiobookOfTheSameTitleAndAuthorStayTwoResults() {
        val accumulator = SearchResultAccumulator(listOf(SourceId.LIBGEN, SourceId.ZLIBRARY))
        val ebook = md5Item(SourceId.LIBGEN, DUNE_MD5, mediaType = MediaType.EBOOK)
        val audiobook = md5Item(SourceId.ZLIBRARY, DUNE_MD5, mediaType = MediaType.AUDIOBOOK)

        val results = accumulator.merge(listOf(ebook, audiobook))

        assertEquals(
            listOf(
                "EBOOK:MD5:0123456789abcdef0123456789abcdef",
                "AUDIOBOOK:MD5:0123456789abcdef0123456789abcdef",
            ),
            results.map { it.contentKey.value },
        )
    }

    @Test
    fun mergingTheSameOccurrenceTwiceAddsNoCopyAndKeepsThePrimary() {
        val accumulator = SearchResultAccumulator(listOf(SourceId.LIBGEN, SourceId.ZLIBRARY))
        val zlibrary = md5Item(SourceId.ZLIBRARY, DUNE_MD5, sourceRef = "book-101")
        val libgen = md5Item(SourceId.LIBGEN, DUNE_MD5)
        val first = accumulator.merge(listOf(zlibrary, libgen))

        val second = accumulator.merge(listOf(zlibrary, libgen))
        val third = accumulator.merge(listOf(zlibrary))

        assertEquals(2, third.single().occurrences.size)
        assertEquals(SourceId.LIBGEN, third.single().primary.item.sourceId)
        assertEquals(first, second)
        assertEquals(first, third)
    }

    @Test
    fun pageTwoAddsOnlyNewKeysAndReMergingPageOneChangesNothing() {
        val accumulator = SearchResultAccumulator(listOf(SourceId.LIBGEN, SourceId.ZLIBRARY))
        val duneOnLibgen = md5Item(SourceId.LIBGEN, DUNE_MD5)
        val duneOnZlibrary = md5Item(SourceId.ZLIBRARY, DUNE_MD5, sourceRef = "book-101")
        val messiah = md5Item(SourceId.LIBGEN, MESSIAH_MD5, title = "Dune Messiah")
        val pageOne = listOf(duneOnLibgen, duneOnZlibrary, messiah)

        accumulator.merge(pageOne)
        val afterPageTwo = accumulator.merge(
            listOf(
                duneOnZlibrary,
                md5Item(SourceId.LIBGEN, CHILDREN_MD5, title = "Children of Dune"),
            ),
        )

        assertEquals(
            listOf(
                "EBOOK:MD5:0123456789abcdef0123456789abcdef",
                "EBOOK:MD5:fedcba9876543210fedcba9876543210",
                "EBOOK:MD5:a1b2c3d4e5f60718293a4b5c6d7e8f90",
            ),
            afterPageTwo.map { it.contentKey.value },
        )
        assertEquals(3, afterPageTwo.size)
        assertEquals(2, afterPageTwo.first().occurrences.size)

        val afterPageOneAgain = accumulator.merge(pageOne)

        assertEquals(afterPageTwo, afterPageOneAgain)
        assertEquals(SourceId.LIBGEN, afterPageOneAgain.first().primary.item.sourceId)
        assertEquals(2, afterPageOneAgain.first().occurrences.size)
    }

    @Test
    fun theNonPrimaryOccurrenceCarriesItsOwnSourceRefPageUrlFormatAndSize() {
        val accumulator = SearchResultAccumulator(listOf(SourceId.LIBGEN, SourceId.ZLIBRARY))
        val libgen = md5Item(
            SourceId.LIBGEN,
            DUNE_MD5,
            sourceRef = "libgen-dune",
            sourceUrl = "https://libgen.is/book/libgen-dune",
            sizeBytes = 1_048_576,
        )
        val zlibrary = md5Item(
            SourceId.ZLIBRARY,
            DUNE_MD5,
            sourceRef = "book-101",
            sourceUrl = "https://z-lib.example/book/book-101",
            sizeBytes = 4_194_304,
        )

        val result = accumulator.merge(listOf(libgen, zlibrary)).single()
        val nonPrimary = result.occurrences.single { !it.isPrimary }

        assertEquals(2, result.occurrences.size)
        assertEquals(SourceId.LIBGEN, result.primary.item.sourceId)
        assertEquals(SourceId.ZLIBRARY, nonPrimary.item.sourceId)
        assertEquals("book-101", nonPrimary.item.sourceRef)
        assertEquals("https://z-lib.example/book/book-101", nonPrimary.item.sourceUrl)
        assertEquals(AssetFormat.EPUB, nonPrimary.item.format)
        assertEquals(4_194_304L, nonPrimary.item.sizeBytes)
    }

    @Test
    fun theEarlierArrivalWinsThePrimaryWhenBothCandidatesRankEqually() {
        val enabled = listOf(SourceId.LIBGEN, SourceId.ZLIBRARY)
        val earliest = md5Item(SourceId.LIBGEN, DUNE_MD5, sourceRef = "libgen-earliest")
        val later = md5Item(SourceId.LIBGEN, DUNE_MD5, sourceRef = "libgen-later")

        val inArrivalOrder = SearchResultAccumulator(enabled).merge(listOf(earliest, later))
        val reversed = SearchResultAccumulator(enabled).merge(listOf(later, earliest))

        assertEquals(2, inArrivalOrder.single().occurrences.size)
        assertEquals(2, reversed.single().occurrences.size)
        assertEquals("libgen-earliest", inArrivalOrder.single().primary.item.sourceRef)
        assertEquals("libgen-later", reversed.single().primary.item.sourceRef)
    }

    @Test
    fun everyResultCarriesExactlyOnePrimaryOccurrence() {
        val accumulator = SearchResultAccumulator(listOf(SourceId.LIBGEN, SourceId.ZLIBRARY))
        val results = accumulator.merge(
            listOf(
                md5Item(SourceId.ZLIBRARY, DUNE_MD5, sourceRef = "book-101"),
                md5Item(SourceId.LIBGEN, DUNE_MD5),
                searchItem(SourceId.ZLIBRARY, "Dune Messiah", author = "Frank Herbert"),
                md5Item(SourceId.ZLIBRARY, DUNE_MD5, mediaType = MediaType.AUDIOBOOK),
            ),
        )

        assertEquals(3, results.size)
        for (result in results) {
            assertEquals(1, result.occurrences.count { it.isPrimary })
            assertEquals(result.occurrences.single { it.isPrimary }, result.primary)
            assertTrue(result.primary.isPrimary)
        }
    }

    private companion object {
        const val DUNE_MD5 = "0123456789abcdef0123456789abcdef"
        const val MESSIAH_MD5 = "fedcba9876543210fedcba9876543210"
        const val CHILDREN_MD5 = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
    }
}
