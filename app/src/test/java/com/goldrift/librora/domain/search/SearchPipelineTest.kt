package com.goldrift.librora.domain.search

import com.goldrift.librora.core.database.SourceState
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.ChallengeProvider
import com.goldrift.librora.core.network.ChallengeSignal
import com.goldrift.librora.data.sources.SearchFilters
import com.goldrift.librora.data.sources.SourceAdapter
import com.goldrift.librora.data.sources.SourceHealth
import com.goldrift.librora.data.sources.SourceRegistry
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.sources.SourceSearchRequest
import com.goldrift.librora.data.sources.SourceStateRepository
import com.goldrift.librora.data.sources.healthStatus
import java.time.Duration
import kotlinx.coroutines.delay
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
        // The cached replay reports Done per source instead of the streamed statuses of the miss.
        assertEquals(first.finalResults(), second.finalResults())
        assertEquals(SearchUpdate.Complete, second.last())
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

    @Test
    fun aBlockedSourceReportsFailedBlockedWhileItsSiblingStillStreamsItems() = runTest {
        val dune = md5Item(SourceId.LIBGEN, DUNE_MD5)
        val challenge = ChallengeSignal(ChallengeProvider.DIAMWALL, "diamwall-proof-of-work", solvable = true)
        val libgen = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(listOf(dune), 1) }
        val zlibrary = FakeSearchAdapter(SourceId.ZLIBRARY) { SourceResult.Blocked(challenge) }
        val fixture = Fixture(libgen, zlibrary)

        val updates = fixture.search(SearchRequest(query = "dune"))

        assertEquals(
            listOf(
                SourceSearchStatus.Searching,
                SourceSearchStatus.Failed(SourceFailureReason.Blocked(challenge)),
            ),
            updates.statusesOf(SourceId.ZLIBRARY),
        )
        assertEquals(listOf(dune), updates.finalResults().single().occurrences.map { it.item })
        assertEquals(SearchUpdate.Complete, updates.last())
    }

    @Test
    fun eachFailureReachesTheCollectorWithItsOwnReason() = runTest {
        val rateLimited = FakeSearchAdapter(SourceId.ANNAS) {
            SourceResult.RateLimited(Duration.ofSeconds(30))
        }
        val refused = FakeSearchAdapter(SourceId.ZLIBRARY) { SourceResult.Refused("403 from the mirror") }
        val timedOut = FakeSearchAdapter(SourceId.LIBGEN) {
            delay(30_000)
            SourceResult.Empty
        }
        val fixture = Fixture(rateLimited, refused, timedOut)

        val updates = fixture.search(SearchRequest(query = "dune"))

        assertEquals(
            SourceSearchStatus.Failed(SourceFailureReason.RateLimited(Duration.ofSeconds(30))),
            updates.statusesOf(SourceId.ANNAS).last(),
        )
        assertEquals(
            SourceSearchStatus.Failed(SourceFailureReason.Refused("403 from the mirror")),
            updates.statusesOf(SourceId.ZLIBRARY).last(),
        )
        assertEquals(
            SourceSearchStatus.Failed(SourceFailureReason.Timeout),
            updates.statusesOf(SourceId.LIBGEN).last(),
        )
        assertEquals(SearchUpdate.Complete, updates.last())
    }

    @Test
    fun anEmptySuccessPageReportsDegradedThenDoneWhileAnEmptyResultReportsOnlyDone() = runTest {
        val libgen = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(emptyList(), 1) }
        val zlibrary = FakeSearchAdapter(SourceId.ZLIBRARY) { SourceResult.Empty }
        val fixture = Fixture(libgen, zlibrary)

        val updates = fixture.search(SearchRequest(query = "dune"))

        assertEquals(
            listOf(SourceSearchStatus.Searching, SourceSearchStatus.Degraded, SourceSearchStatus.Done),
            updates.statusesOf(SourceId.LIBGEN),
        )
        assertEquals(
            listOf(SourceSearchStatus.Searching, SourceSearchStatus.Done),
            updates.statusesOf(SourceId.ZLIBRARY),
        )
        assertEquals(SearchUpdate.Complete, updates.last())
    }

    @Test
    fun aSeededSecondPageReachesTheAdapterAsPageTwoAndAddsNoDuplicateOccurrence() = runTest {
        val pageOne = md5Item(SourceId.LIBGEN, DUNE_MD5)
        val pageTwo = md5Item(SourceId.LIBGEN, MESSIAH_MD5, sourceRef = "page-two", title = "Dune Messiah")
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) { request ->
            if (request.page == 1) {
                SourceResult.Success(listOf(pageOne), 1)
            } else {
                // Page two repeats an occurrence that page one already delivered, in reverse order,
                // so only the seeded key order can keep pageOne first.
                SourceResult.Success(listOf(pageTwo, pageOne), request.page)
            }
        }
        val fixture = Fixture(adapter)

        val first = fixture.search(SearchRequest(query = "dune"))
        val second = fixture.search(SearchRequest(query = "dune"), page = 2, seed = first.finalResults())

        assertEquals(listOf(1, 2), adapter.requests.map { it.page })
        assertEquals(listOf(pageOne), first.finalResults().map { it.primary.item })
        assertEquals(listOf(pageOne, pageTwo), second.finalResults().map { it.primary.item })
        assertEquals(listOf(1, 1), second.finalResults().map { it.occurrences.size })
        assertEquals(SearchUpdate.Complete, second.last())
    }

    @Test
    fun anOnlyRerunKeepsTheSeedAndReplacesThePlainCacheEntry() = runTest {
        val dune = md5Item(SourceId.LIBGEN, DUNE_MD5)
        val messiah = md5Item(SourceId.ZLIBRARY, MESSIAH_MD5, sourceRef = "book-101", title = "Dune Messiah")
        val libgen = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(listOf(dune), 1) }
        var zlibraryResult: SourceResult = SourceResult.Empty
        val zlibrary = FakeSearchAdapter(SourceId.ZLIBRARY) { zlibraryResult }
        val fixture = Fixture(libgen, zlibrary)

        val plain = fixture.search(SearchRequest(query = "dune"))
        zlibraryResult = SourceResult.Success(listOf(messiah), 1)

        val retried = fixture.search(
            SearchRequest(query = "dune"),
            only = SourceId.ZLIBRARY,
            seed = plain.finalResults(),
        )

        assertEquals(listOf(dune), plain.finalResults().map { it.primary.item })
        assertEquals(1, libgen.requests.size)
        assertEquals(2, zlibrary.requests.size)
        assertEquals(listOf(dune, messiah), retried.finalResults().map { it.primary.item })

        val afterRetry = fixture.search(SearchRequest(query = "dune"))

        assertEquals(1, libgen.requests.size)
        assertEquals(2, zlibrary.requests.size)
        assertEquals(1, fixture.cache.size)
        assertEquals(retried.finalResults(), afterRetry.finalResults())
        // A cached replay reports Done per source in enabled order and no Searching.
        assertEquals(
            listOf(
                SearchUpdate.SourceStatus(SourceId.LIBGEN, SourceSearchStatus.Done),
                SearchUpdate.SourceStatus(SourceId.ZLIBRARY, SourceSearchStatus.Done),
            ),
            afterRetry.filterIsInstance<SearchUpdate.SourceStatus>(),
        )
        assertEquals(SearchUpdate.Complete, afterRetry.last())
    }

    @Test
    fun anOnlyRerunWithoutASeedLeavesThePlainCacheEntryIntact() = runTest {
        val dune = md5Item(SourceId.LIBGEN, DUNE_MD5)
        val messiah = md5Item(SourceId.ZLIBRARY, MESSIAH_MD5, sourceRef = "book-101", title = "Dune Messiah")
        val libgen = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(listOf(dune), 1) }
        val zlibrary = FakeSearchAdapter(SourceId.ZLIBRARY) { SourceResult.Success(listOf(messiah), 1) }
        val fixture = Fixture(libgen, zlibrary)

        val plain = fixture.search(SearchRequest(query = "dune"))
        val rerun = fixture.search(SearchRequest(query = "dune"), only = SourceId.ZLIBRARY)
        val cached = fixture.search(SearchRequest(query = "dune"))

        assertEquals(listOf(dune, messiah), plain.finalResults().map { it.primary.item })
        assertEquals(listOf(messiah), rerun.finalResults().map { it.primary.item })
        // The rerun wrote nothing, so the plain search answers from the entry the first one stored.
        assertEquals(1, libgen.requests.size)
        assertEquals(2, zlibrary.requests.size)
        assertEquals(listOf(dune, messiah), cached.finalResults().map { it.primary.item })
    }

    @Test
    fun aLaterPageAndAnOnlyRerunBothSkipTheCache() = runTest {
        val pageOne = md5Item(SourceId.LIBGEN, DUNE_MD5)
        val pageTwo = md5Item(SourceId.LIBGEN, MESSIAH_MD5, sourceRef = "page-two")
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) { request ->
            if (request.page == 1) {
                SourceResult.Success(listOf(pageOne), 1)
            } else {
                SourceResult.Success(listOf(pageTwo), request.page)
            }
        }
        val fixture = Fixture(adapter)

        fixture.search(SearchRequest(query = "dune"))
        val laterPage = fixture.search(SearchRequest(query = "dune"), page = 2)
        val retry = fixture.search(SearchRequest(query = "dune"), only = SourceId.LIBGEN)

        assertEquals(listOf(1, 2, 1), adapter.requests.map { it.page })
        assertEquals(listOf(pageTwo), laterPage.finalResults().map { it.primary.item })
        assertEquals(listOf(pageOne), retry.finalResults().map { it.primary.item })
        assertEquals(SearchUpdate.Complete, retry.last())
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

        suspend fun search(
            request: SearchRequest,
            page: Int = 1,
            only: SourceId? = null,
            seed: List<SearchResult> = emptyList(),
        ): List<SearchUpdate> = pipeline.search(request, page, only, seed).toList()
    }

    private fun List<SearchUpdate>.finalResults(): List<SearchResult> =
        filterIsInstance<SearchUpdate.Results>().last().results

    private fun List<SearchUpdate>.statusesOf(sourceId: SourceId): List<SourceSearchStatus> =
        filterIsInstance<SearchUpdate.SourceStatus>()
            .filter { it.sourceId == sourceId }
            .map { it.status }

    private companion object {
        const val DUNE_MD5 = "0123456789abcdef0123456789abcdef"
        const val MESSIAH_MD5 = "fedcba9876543210fedcba9876543210"
    }
}
