package com.goldrift.librora.domain.search

import com.goldrift.librora.core.database.SourceState
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.SearchFilters
import com.goldrift.librora.data.sources.SourceAdapter
import com.goldrift.librora.data.sources.SourceHealth
import com.goldrift.librora.data.sources.SourceRegistry
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.sources.SourceSearchRequest
import com.goldrift.librora.data.sources.SourceStateRepository
import com.goldrift.librora.data.sources.healthStatus
import java.time.Duration
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SearchPipelineTest {
    @Test
    fun aSecondIdenticalSearchInsideTheWindowMakesNoAdapterCall() = runTest {
        val dune = md5Item(SourceId.LIBGEN, DUNE_MD5)
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(listOf(dune), 1) }
        val fixture = Fixture(adapter)

        val first = fixture.search(SearchRequest(query = "dune"))
        val second = fixture.search(SearchRequest(query = "dune"))

        assertEquals(1, adapter.requests.size)
        assertEquals(1, first.count { it is SearchUpdate.Results })
        assertEquals(SearchUpdate.Complete, first.last())
        assertEquals(first, second)
        assertEquals(listOf(dune), second.finalResults().single().occurrences.map { it.item })
    }

    @Test
    fun aSearchAfterTheTenMinuteWindowCallsTheAdapterAgain() = runTest {
        val dune = md5Item(SourceId.LIBGEN, DUNE_MD5)
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(listOf(dune), 1) }
        val fixture = Fixture(adapter)

        fixture.search(SearchRequest(query = "dune"))
        fixture.clock.advanceBy(Duration.ofMinutes(10))
        fixture.search(SearchRequest(query = "dune"))

        assertEquals(2, adapter.requests.size)
    }

    @Test
    fun aDifferentFilterSetMisses() = runTest {
        val dune = md5Item(SourceId.LIBGEN, DUNE_MD5)
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(listOf(dune), 1) }
        val fixture = Fixture(adapter)

        fixture.search(SearchRequest(query = "dune"))
        fixture.search(SearchRequest(query = "dune", filters = SearchFilters(years = setOf(1965))))

        assertEquals(2, adapter.requests.size)
        assertEquals(2, fixture.cache.size)
    }

    @Test
    fun aDifferentEnabledSourceSetMisses() = runTest {
        val dune = md5Item(SourceId.LIBGEN, DUNE_MD5)
        val libgen = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(listOf(dune), 1) }
        val zlibrary = FakeSearchAdapter(SourceId.ZLIBRARY) { SourceResult.Empty }
        val fixture = Fixture(libgen, zlibrary)

        fixture.search(SearchRequest(query = "dune"))
        fixture.sourceStateRepository.setEnabled(SourceId.ZLIBRARY, false)
        fixture.search(SearchRequest(query = "dune"))

        assertEquals(2, libgen.requests.size)
        assertEquals(1, zlibrary.requests.size)
    }

    @Test
    fun aSourceFilterNarrowsTheFanOutAndTheWiderSearchStillMisses() = runTest {
        val dune = md5Item(SourceId.LIBGEN, DUNE_MD5)
        val messiah = md5Item(SourceId.ZLIBRARY, MESSIAH_MD5, sourceRef = "book-101", title = "Dune Messiah")
        val libgen = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(listOf(dune), 1) }
        val zlibrary = FakeSearchAdapter(SourceId.ZLIBRARY) { SourceResult.Success(listOf(messiah), 1) }
        val fixture = Fixture(libgen, zlibrary)

        val narrowed = fixture.search(
            SearchRequest(query = "dune", filters = SearchFilters(sourceIds = setOf(SourceId.LIBGEN))),
        )

        assertEquals(emptyList<SourceSearchRequest>(), zlibrary.requests)
        assertEquals(listOf(dune), narrowed.finalResults().single().occurrences.map { it.item })

        val wider = fixture.search(SearchRequest(query = "dune"))

        assertEquals(2, libgen.requests.size)
        assertEquals(1, zlibrary.requests.size)
        assertEquals(
            listOf(dune, messiah),
            wider.finalResults().map { it.primary.item },
        )
    }

    @Test
    fun aRefreshBypassesTheCacheAndReplacesTheEntry() = runTest {
        val dune = md5Item(SourceId.LIBGEN, DUNE_MD5)
        val remastered = md5Item(SourceId.LIBGEN, MESSIAH_MD5, sourceRef = "remastered")
        var items = listOf(dune)
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(items, 1) }
        val fixture = Fixture(adapter)

        val first = fixture.search(SearchRequest(query = "dune"))
        items = listOf(remastered)
        val refreshed = fixture.search(SearchRequest(query = "dune", refresh = true))
        val third = fixture.search(SearchRequest(query = "dune"))

        assertEquals(2, adapter.requests.size)
        assertEquals(listOf(dune), first.finalResults().single().occurrences.map { it.item })
        assertEquals(listOf(remastered), refreshed.finalResults().single().occurrences.map { it.item })
        assertEquals(1, fixture.cache.size)
        assertEquals(refreshed.finalResults(), third.finalResults())
        assertEquals(SearchUpdate.Complete, third.last())
    }

    @Test
    fun anEmptySuccessPageRecordsTheSourceAsDegraded() = runTest {
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(emptyList(), 1) }
        val fixture = Fixture(adapter)

        fixture.search(SearchRequest(query = "dune"))

        val row = checkNotNull(fixture.sourceStateDao.getById(SourceId.LIBGEN))
        assertEquals(SourceHealth.DEGRADED, row.healthStatus)
        assertFalse(checkNotNull(row.lastError).contains("dune"))
    }

    @Test
    fun aSourceThatReportsNothingFoundStaysUnknown() = runTest {
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty }
        val fixture = Fixture(adapter)

        fixture.search(SearchRequest(query = "dune"))

        val state = fixture.sourceStateRepository.getAll().single { it.sourceId == SourceId.LIBGEN }
        assertEquals(SourceHealth.UNKNOWN, state.healthStatus)
    }

    @Test
    fun aSearchThatReturnsItemsWritesNoSourceStateRow() = runTest {
        val dune = md5Item(SourceId.LIBGEN, DUNE_MD5)
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(listOf(dune), 1) }
        val fixture = Fixture(adapter)

        fixture.search(SearchRequest(query = "dune"))

        assertEquals(emptyList<SourceState>(), fixture.sourceStateDao.getAll())
    }

    @Test
    fun streamedPagesMergeIntoOneResultKeepingBothOccurrences() = runTest {
        val libgen = md5Item(SourceId.LIBGEN, DUNE_MD5)
        val zlibrary = md5Item(SourceId.ZLIBRARY, DUNE_MD5, sourceRef = "book-101")
        val libgenAdapter = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(listOf(libgen), 1) }
        val zlibraryAdapter = FakeSearchAdapter(SourceId.ZLIBRARY) { SourceResult.Success(listOf(zlibrary), 1) }
        val fixture = Fixture(libgenAdapter, zlibraryAdapter)

        val updates = fixture.search(SearchRequest(query = "dune"))

        val merged = updates.finalResults().single()
        assertEquals(2, merged.occurrences.size)
        assertEquals(setOf(libgen, zlibrary), merged.occurrences.map { it.item }.toSet())
        assertEquals(libgen, merged.primary.item)
        assertEquals(2, updates.count { it is SearchUpdate.Results })
        assertEquals(SearchUpdate.Complete, updates.last())
    }

    private class Fixture(vararg adapters: SourceAdapter) {
        val sourceStateDao = FakeSourceStateDao(emptyList())
        val sourceStateRepository = SourceStateRepository(sourceStateDao)
        val registry = SourceRegistry(adapters.toSet(), sourceStateRepository)
        val clock = MutableClock()
        val cache = SearchCache(clock)
        val pipeline = SearchPipeline(
            registry = registry,
            orchestrator = SearchOrchestrator(registry, SearchConcurrencyGate(), SourceIdHostResolver()),
            cache = cache,
            sourceStateRepository = sourceStateRepository,
        )

        suspend fun search(request: SearchRequest): List<SearchUpdate> = pipeline.search(request).toList()
    }

    private fun List<SearchUpdate>.finalResults(): List<SearchResult> =
        filterIsInstance<SearchUpdate.Results>().last().results

    private companion object {
        const val DUNE_MD5 = "0123456789abcdef0123456789abcdef"
        const val MESSIAH_MD5 = "fedcba9876543210fedcba9876543210"
    }
}
