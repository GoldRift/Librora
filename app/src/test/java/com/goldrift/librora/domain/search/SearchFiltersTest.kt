package com.goldrift.librora.domain.search

import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.FilterDimension
import com.goldrift.librora.data.sources.SearchFilters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchFiltersTest {
    @Test
    fun anEmptyFilterKeepsEveryItemIncludingOneWithNoOptionalFields() {
        val bare = searchItem(SourceId.ANNAS, "Dune")

        assertTrue(SearchFilters.NONE.isEmpty)
        assertTrue(SearchFilters.NONE.matches(bare))
        assertTrue(SearchFilters().only(emptySet()).isEmpty)
        assertTrue(SearchFilters().matches(bare))
    }

    @Test
    fun everyDimensionTheFiltersCarryMustMatch() {
        val item = searchItem(SourceId.LIBGEN, "Dune").copy(language = "English", year = 1965)
        val filters = SearchFilters(
            mediaTypes = setOf(MediaType.EBOOK),
            formats = setOf(AssetFormat.EPUB),
            languages = setOf("English"),
            years = setOf(1965),
            sourceIds = setOf(SourceId.LIBGEN),
        )

        assertTrue(filters.matches(item))
        assertFalse(filters.copy(mediaTypes = setOf(MediaType.AUDIOBOOK)).matches(item))
        assertFalse(filters.copy(formats = setOf(AssetFormat.PDF)).matches(item))
        assertFalse(filters.copy(languages = setOf("French")).matches(item))
        assertFalse(filters.copy(years = setOf(1966)).matches(item))
        assertFalse(filters.copy(sourceIds = setOf(SourceId.ANNAS)).matches(item))
    }

    @Test
    fun aLanguageMatchesRegardlessOfCase() {
        val item = searchItem(SourceId.LIBGEN, "Dune").copy(language = "english")

        assertTrue(SearchFilters(languages = setOf("ENGLISH")).matches(item))
        assertTrue(SearchFilters(languages = setOf("English")).matches(item))
    }

    @Test
    fun anUnsetItemFieldNeverMatchesANonEmptyDimension() {
        val bare = searchItem(SourceId.ANNAS, "Dune").copy(format = null)

        assertFalse(SearchFilters(formats = setOf(AssetFormat.EPUB)).matches(bare))
        assertFalse(SearchFilters(languages = setOf("English")).matches(bare))
        assertFalse(SearchFilters(years = setOf(1965)).matches(bare))
    }

    @Test
    fun onlyKeepsTheListedDimensions() {
        assertEquals(
            SearchFilters(formats = setOf(AssetFormat.EPUB)),
            everyDimension.only(setOf(FilterDimension.FORMAT)),
        )
        assertEquals(SearchFilters.NONE, everyDimension.only(emptySet()))
    }

    @Test
    fun exceptDropsTheListedDimensions() {
        assertEquals(
            SearchFilters(
                languages = setOf("English"),
                years = setOf(1965),
                sourceIds = setOf(SourceId.LIBGEN),
            ),
            everyDimension.except(setOf(FilterDimension.MEDIA_TYPE, FilterDimension.FORMAT)),
        )
    }

    private val everyDimension = SearchFilters(
        mediaTypes = setOf(MediaType.AUDIOBOOK),
        formats = setOf(AssetFormat.EPUB),
        languages = setOf("English"),
        years = setOf(1965),
        sourceIds = setOf(SourceId.LIBGEN),
    )
}
