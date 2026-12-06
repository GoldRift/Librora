package com.goldrift.librora.domain.search

import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.SearchFilters
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchCacheTest {
    private val clock = MutableClock()
    private val sources = setOf(SourceId.LIBGEN)
    private val key = SearchCacheKey.of("dune", SearchFilters.NONE, sources)

    @Test
    fun aStoredEntryIsReturnedInsideTheWindow() {
        val cache = SearchCache(clock)
        val stored = results("Dune")

        cache.put(key, stored)

        assertEquals(stored, cache.get(key))
    }

    @Test
    fun aGetAtOneSecondBeforeTheTtlReturnsTheEntryAndAGetAtTheTtlDoesNot() {
        val cache = SearchCache(clock)
        val stored = results("Dune")
        cache.put(key, stored)

        clock.advanceBy(Duration.ofMinutes(9).plusSeconds(59))
        assertEquals(stored, cache.get(key))

        clock.advanceBy(Duration.ofSeconds(1))
        assertNull(cache.get(key))
    }

    @Test
    fun aGetAfterTheTtlReturnsNullAndALaterGetDoesNotResurrectTheEntry() {
        val cache = SearchCache(clock)
        val stored = results("Dune")
        cache.put(key, stored)

        clock.advanceBy(Duration.ofMinutes(10).plusSeconds(1))

        assertNull(cache.get(key))
        assertNull(cache.get(key))
        assertEquals(0, cache.size)
    }

    @Test
    fun aDifferentFilterSetMisses() {
        val cache = SearchCache(clock)
        cache.put(key, results("Dune"))

        val pdfOnly = SearchCacheKey.of(
            "dune",
            SearchFilters(formats = setOf(AssetFormat.PDF)),
            sources,
        )

        assertNull(cache.get(pdfOnly))
        assertEquals(1, cache.size)
    }

    @Test
    fun aDifferentSourceSetMisses() {
        val cache = SearchCache(clock)
        cache.put(key, results("Dune"))

        val withZLibrary = SearchCacheKey.of(
            "dune",
            SearchFilters.NONE,
            setOf(SourceId.LIBGEN, SourceId.ZLIBRARY),
        )

        assertNull(cache.get(withZLibrary))
        assertEquals(1, cache.size)
    }

    @Test
    fun theKeyNormalizesPaddedAndDifferentlyCasedQueries() {
        val cache = SearchCache(clock)
        val stored = results("Dune")
        cache.put(SearchCacheKey.of("  Dune ", SearchFilters.NONE, sources), stored)

        assertEquals(stored, cache.get(SearchCacheKey.of("dune", SearchFilters.NONE, sources)))
        assertNull(cache.get(SearchCacheKey.of("dune messiah", SearchFilters.NONE, sources)))
    }

    @Test
    fun puttingTheSameKeyTwiceReplacesTheEntryInsteadOfGrowingTheCache() {
        val cache = SearchCache(clock)
        cache.put(key, results("Dune"))

        val replacement = results("Dune Messiah")
        cache.put(key, replacement)

        assertEquals(1, cache.size)
        assertEquals(replacement, cache.get(key))
    }

    @Test
    fun theCapEvictsTheOldestEntry() {
        val cache = SearchCache(clock, maxEntries = 2)
        val first = keyFor("dune")
        val second = keyFor("dune messiah")
        val third = keyFor("children of dune")
        cache.put(first, results("Dune"))
        cache.put(second, results("Dune Messiah"))

        cache.put(third, results("Children of Dune"))

        assertEquals(2, cache.size)
        assertNull(cache.get(first))
        assertEquals(results("Dune Messiah"), cache.get(second))
        assertEquals(results("Children of Dune"), cache.get(third))
    }

    @Test
    fun readingAnEntryProtectsItFromTheCap() {
        val cache = SearchCache(clock, maxEntries = 2)
        val first = keyFor("dune")
        val second = keyFor("dune messiah")
        val third = keyFor("children of dune")
        cache.put(first, results("Dune"))
        cache.put(second, results("Dune Messiah"))

        assertEquals(results("Dune"), cache.get(first))
        cache.put(third, results("Children of Dune"))

        assertEquals(results("Dune"), cache.get(first))
        assertNull(cache.get(second))
    }

    @Test
    fun clearEmptiesTheCache() {
        val cache = SearchCache(clock)
        cache.put(key, results("Dune"))
        cache.put(keyFor("dune messiah"), results("Dune Messiah"))

        cache.clear()

        assertEquals(0, cache.size)
        assertNull(cache.get(key))
    }

    private fun keyFor(query: String): SearchCacheKey =
        SearchCacheKey.of(query, SearchFilters.NONE, sources)

    private fun results(vararg titles: String): List<SearchResult> = titles.map { title ->
        val item = searchItem(SourceId.LIBGEN, title)
        SearchResult(item.contentKey, listOf(SearchOccurrence(item, isPrimary = true)))
    }
}
