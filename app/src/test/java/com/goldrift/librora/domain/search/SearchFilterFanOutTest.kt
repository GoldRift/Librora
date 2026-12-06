package com.goldrift.librora.domain.search

import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.FilterDimension
import com.goldrift.librora.data.sources.SearchFilters
import com.goldrift.librora.data.sources.SourceRegistry
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.sources.SourceSearchRequest
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchFilterFanOutTest {
    @Test
    fun anAdapterReceivesOnlyTheDimensionsItDeclares() = runTest {
        val adapter = FakeSearchAdapter(
            sourceId = SourceId.LIBGEN,
            searchFilterDimensions = setOf(FilterDimension.FORMAT),
        ) { SourceResult.Empty }

        orchestrator(searchRegistry(adapter)).search(everyDimensionRequest).collect()

        assertEquals(
            SearchFilters(formats = setOf(AssetFormat.EPUB)),
            adapter.requests.single().filters,
        )
    }

    @Test
    fun anAdapterThatDeclaresNothingReceivesNoFilters() = runTest {
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty }

        orchestrator(searchRegistry(adapter)).search(everyDimensionRequest).collect()

        assertEquals(SearchFilters.NONE, adapter.requests.single().filters)
    }

    @Test
    fun anUndeclaredDimensionStillFiltersTheItemsClientSide() = runTest {
        val pdf = searchItem(SourceId.LIBGEN, "Dune PDF").copy(format = AssetFormat.PDF)
        val epub = searchItem(SourceId.LIBGEN, "Dune EPUB")
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(listOf(pdf, epub), 1) }

        val events = orchestrator(searchRegistry(adapter))
            .search(SourceSearchRequest(query = "dune", filters = SearchFilters(formats = setOf(AssetFormat.EPUB))))
            .toList()

        assertEquals(
            listOf(epub),
            events.filterIsInstance<SearchEvent.SourceItems>().flatMap { it.items },
        )
    }

    @Test
    fun aPageWhoseItemsAreAllFilteredOutEmitsNoItemsAndNoDegraded() = runTest {
        val english = searchItem(SourceId.LIBGEN, "Dune").copy(language = "English")
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(listOf(english), 1) }

        val events = orchestrator(searchRegistry(adapter))
            .search(SourceSearchRequest(query = "dune", filters = SearchFilters(languages = setOf("French"))))
            .toList()

        assertEquals(
            listOf(
                SearchEvent.SourceStarted(SourceId.LIBGEN),
                SearchEvent.SourceDone(SourceId.LIBGEN),
                SearchEvent.AllDone,
            ),
            events,
        )
    }

    private val everyDimensionRequest = SourceSearchRequest(
        query = "dune",
        filters = SearchFilters(
            mediaTypes = setOf(MediaType.EBOOK),
            formats = setOf(AssetFormat.EPUB),
            languages = setOf("English"),
            years = setOf(1965),
            sourceIds = setOf(SourceId.LIBGEN),
        ),
    )

    private fun orchestrator(registry: SourceRegistry): SearchOrchestrator =
        SearchOrchestrator(registry, SearchConcurrencyGate(), SourceIdHostResolver())
}
