package com.goldrift.librora.ui.search

import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.ChallengeProvider
import com.goldrift.librora.core.network.ChallengeSignal
import com.goldrift.librora.data.sources.SearchFilters
import com.goldrift.librora.data.sources.SourceAdapter
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.sources.SourceSearchRequest
import com.goldrift.librora.data.download.DownloadServiceStarter
import com.goldrift.librora.data.download.FakeStorageFolder
import com.goldrift.librora.data.sources.SourceStateRepository
import com.goldrift.librora.domain.library.AddOutcome
import com.goldrift.librora.domain.library.AddRefusal
import com.goldrift.librora.domain.library.LibraryAdd
import com.goldrift.librora.domain.search.FakeSearchAdapter
import com.goldrift.librora.domain.search.FakeSourceStateDao
import com.goldrift.librora.domain.search.MutableClock
import com.goldrift.librora.domain.search.SearchCache
import com.goldrift.librora.domain.search.SearchCacheKey
import com.goldrift.librora.domain.search.SearchConcurrencyGate
import com.goldrift.librora.domain.search.SearchOccurrence
import com.goldrift.librora.domain.search.SearchOrchestrator
import com.goldrift.librora.domain.search.SearchPipeline
import com.goldrift.librora.domain.search.SearchResult
import com.goldrift.librora.domain.search.SourceFailureReason
import com.goldrift.librora.domain.search.SourceIdHostResolver
import com.goldrift.librora.domain.search.SourceSearchStatus
import com.goldrift.librora.domain.search.md5Item
import com.goldrift.librora.domain.search.searchRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun partialResultsArriveBeforeTheSlowSourceFinishes() = runTest(dispatcher) {
        val libgen = FakeSearchAdapter(SourceId.LIBGEN) {
            SourceResult.Success(listOf(md5Item(SourceId.LIBGEN, DUNE_MD5)), 1)
        }
        val zlibrary = FakeSearchAdapter(SourceId.ZLIBRARY) {
            delay(1_000)
            SourceResult.Success(
                listOf(md5Item(SourceId.ZLIBRARY, MESSIAH_MD5, sourceRef = "book-101", title = "Dune Messiah")),
                1,
            )
        }
        val fixture = Fixture(libgen, zlibrary)

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceTimeBy(500)

        assertEquals(listOf("Dune"), fixture.titles())
        assertTrue(fixture.state().searching)

        advanceUntilIdle()

        assertEquals(listOf("Dune", "Dune Messiah"), fixture.titles())
        assertFalse(fixture.state().searching)
        assertEquals(1, fixture.state().page)
    }

    @Test
    fun aBlockedSourceKeepsItsStatusAndRetryRerunsOnlyThatSource() = runTest(dispatcher) {
        val challenge = ChallengeSignal(ChallengeProvider.DIAMWALL, "diamwall-proof-of-work", solvable = true)
        val libgen = FakeSearchAdapter(SourceId.LIBGEN) {
            SourceResult.Success(listOf(md5Item(SourceId.LIBGEN, DUNE_MD5)), 1)
        }
        var zlibraryResult: SourceResult = SourceResult.Blocked(challenge)
        val zlibrary = FakeSearchAdapter(SourceId.ZLIBRARY) { zlibraryResult }
        val fixture = Fixture(libgen, zlibrary)

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()

        assertEquals(
            SourceSearchStatus.Failed(SourceFailureReason.Blocked(challenge)),
            fixture.state().statuses[SourceId.ZLIBRARY],
        )
        assertEquals(listOf("Dune"), fixture.titles())

        zlibraryResult = SourceResult.Success(
            listOf(md5Item(SourceId.ZLIBRARY, MESSIAH_MD5, sourceRef = "book-101", title = "Dune Messiah")),
            1,
        )
        fixture.viewModel.retrySource(SourceId.ZLIBRARY)
        advanceUntilIdle()

        assertEquals(2, zlibrary.requests.size)
        assertEquals(1, libgen.requests.size)
        assertEquals(listOf("Dune", "Dune Messiah"), fixture.titles())
    }

    @Test
    fun paginationAsksTheNextPageAndAppendsWithoutDuplicating() = runTest(dispatcher) {
        val pageOne = md5Item(SourceId.LIBGEN, DUNE_MD5)
        val pageTwo = md5Item(SourceId.LIBGEN, MESSIAH_MD5, sourceRef = "page-two", title = "Dune Messiah")
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) { request ->
            if (request.page == 1) {
                SourceResult.Success(listOf(pageOne), 1)
            } else {
                SourceResult.Success(listOf(pageTwo), request.page)
            }
        }
        val fixture = Fixture(adapter)

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()

        assertEquals(listOf(1), adapter.requests.map { it.page })
        assertEquals(1, fixture.state().page)
        assertTrue(fixture.state().canLoadMore)

        fixture.viewModel.loadMore()
        advanceUntilIdle()

        assertEquals(listOf(1, 2), adapter.requests.map { it.page })
        assertEquals(2, fixture.state().page)
        assertEquals(listOf("Dune", "Dune Messiah"), fixture.titles())
    }

    @Test
    fun aSecondPageThatRepeatsTheFirstAddsNoEntryAndStopsPaging() = runTest(dispatcher) {
        val pageOne = md5Item(SourceId.LIBGEN, DUNE_MD5)
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) { request ->
            SourceResult.Success(listOf(pageOne), request.page)
        }
        val fixture = Fixture(adapter)

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()
        fixture.viewModel.loadMore()
        advanceUntilIdle()

        assertEquals(listOf("Dune"), fixture.titles())
        assertFalse(fixture.state().canLoadMore)
    }

    @Test
    fun everySourceStartsSelectedAndDeselectingOneNarrowsTheFanOut() = runTest(dispatcher) {
        val libgen = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty }
        val zlibrary = FakeSearchAdapter(SourceId.ZLIBRARY) {
            SourceResult.Success(listOf(md5Item(SourceId.ZLIBRARY, DUNE_MD5)), 1)
        }
        val fixture = Fixture(libgen, zlibrary)

        assertEquals(setOf(SourceId.LIBGEN, SourceId.ZLIBRARY), fixture.state().selectedSources)

        fixture.viewModel.toggleSource(SourceId.LIBGEN)
        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()

        assertEquals(emptyList<SourceSearchRequest>(), libgen.requests)
        assertEquals(1, zlibrary.requests.size)
        assertEquals(listOf("Dune"), fixture.titles())
    }

    @Test
    fun deselectingEveryChipSearchesNothingAndSaysWhy() = runTest(dispatcher) {
        val libgen = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty }
        val zlibrary = FakeSearchAdapter(SourceId.ZLIBRARY) { SourceResult.Empty }
        val fixture = Fixture(libgen, zlibrary)

        fixture.viewModel.toggleSource(SourceId.LIBGEN)
        fixture.viewModel.toggleSource(SourceId.ZLIBRARY)
        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()

        assertEquals(emptyList<SourceSearchRequest>(), libgen.requests)
        assertEquals(emptyList<SourceSearchRequest>(), zlibrary.requests)
        assertEquals(SearchNotice.NoSource, fixture.state().notice)
        assertFalse(fixture.state().searching)
    }

    @Test
    fun aFullChipSelectionReachesTheCacheEntryOfAnUnfilteredSearch() = runTest(dispatcher) {
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) {
            SourceResult.Success(listOf(md5Item(SourceId.LIBGEN, DUNE_MD5)), 1)
        }
        val fixture = Fixture(adapter)

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()

        assertNotNull(
            fixture.cache.get(SearchCacheKey.of("dune", SearchFilters.NONE, setOf(SourceId.LIBGEN))),
        )
    }

    @Test
    fun aDegradedSourceKeepsThatStatusWhenItsPageReportsDone() = runTest(dispatcher) {
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(emptyList(), 1) }
        val fixture = Fixture(adapter)

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()

        assertEquals(SourceSearchStatus.Degraded, fixture.state().statuses[SourceId.LIBGEN])
    }

    @Test
    fun addingAResultReportsTheOutcome() = runTest(dispatcher) {
        val library = FakeLibraryAdd(AddOutcome.Queued(DownloadKind.HTTP))
        val fixture = Fixture(
            FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty },
            library = library,
        )
        val result = resultOf(SourceId.LIBGEN)

        fixture.viewModel.addResult(result)
        advanceUntilIdle()

        assertEquals(SearchNotice.Added, fixture.state().notice)
        assertEquals(listOf(result), library.added)

        fixture.viewModel.dismissNotice()

        assertNull(fixture.state().notice)
    }

    @Test
    fun aMagnetOnlyOutcomeOffersTheMagnet() = runTest(dispatcher) {
        val magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"
        val fixture = Fixture(
            FakeSearchAdapter(SourceId.ABB) { SourceResult.Empty },
            library = FakeLibraryAdd(AddOutcome.Remote(magnet = magnet)),
        )

        fixture.viewModel.addResult(resultOf(SourceId.ABB))
        advanceUntilIdle()

        assertEquals(SearchNotice.Magnet(magnet), fixture.state().notice)
    }

    @Test
    fun queuedAddWithAccessibleFolderStartsTheServiceOnceWithTheJobId() = runTest(dispatcher) {
        val fixture = Fixture(
            FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty },
            library = FakeLibraryAdd(AddOutcome.Queued(DownloadKind.HTTP, jobId = "job-1")),
            folderAccessible = true,
        )

        fixture.viewModel.addResult(resultOf(SourceId.LIBGEN))
        advanceUntilIdle()

        assertEquals(listOf("job-1"), fixture.starterCalls)
        assertEquals(SearchNotice.Added, fixture.state().notice)
    }

    @Test
    fun remoteOutcomeNeverStartsTheService() = runTest(dispatcher) {
        val magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"
        val fixture = Fixture(
            FakeSearchAdapter(SourceId.ABB) { SourceResult.Empty },
            library = FakeLibraryAdd(AddOutcome.Remote(magnet = magnet)),
            folderAccessible = true,
        )

        fixture.viewModel.addResult(resultOf(SourceId.ABB))
        advanceUntilIdle()

        assertEquals(emptyList<String?>(), fixture.starterCalls)
        assertEquals(SearchNotice.Magnet(magnet), fixture.state().notice)
    }

    @Test
    fun refusedOutcomeNeverStartsTheService() = runTest(dispatcher) {
        val fixture = Fixture(
            FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty },
            library = FakeLibraryAdd(AddOutcome.Refused(AddRefusal.NO_OCCURRENCE)),
            folderAccessible = true,
        )

        fixture.viewModel.addResult(resultOf(SourceId.LIBGEN))
        advanceUntilIdle()

        assertEquals(emptyList<String?>(), fixture.starterCalls)
        assertEquals(SearchNotice.Refused, fixture.state().notice)
    }

    @Test
    fun queuedAddWithoutAccessibleFolderDoesNotStartTheServiceButStillReportsAdded() = runTest(dispatcher) {
        val fixture = Fixture(
            FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty },
            library = FakeLibraryAdd(AddOutcome.Queued(DownloadKind.HTTP, jobId = "job-1")),
            folderAccessible = false,
        )

        fixture.viewModel.addResult(resultOf(SourceId.LIBGEN))
        advanceUntilIdle()

        assertEquals(emptyList<String?>(), fixture.starterCalls)
        assertEquals(SearchNotice.Added, fixture.state().notice)
    }

    @Test
    fun changingMediaScopeAfterASearchRerunsWithTheNewFilter() = runTest(dispatcher) {
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) {
            SourceResult.Success(listOf(md5Item(SourceId.LIBGEN, DUNE_MD5)), 1)
        }
        val fixture = Fixture(adapter)

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()
        assertEquals(1, adapter.requests.size)

        fixture.viewModel.setMediaTypes(setOf(com.goldrift.librora.core.model.MediaType.EBOOK))
        advanceUntilIdle()

        assertEquals(2, adapter.requests.size)
        assertEquals(setOf(com.goldrift.librora.core.model.MediaType.EBOOK), fixture.state().mediaTypes)
    }

    private class Fixture(
        vararg adapters: SourceAdapter,
        val library: FakeLibraryAdd = FakeLibraryAdd(),
        folderAccessible: Boolean = false,
    ) {
        val starterCalls = mutableListOf<String?>()
        private val starter = DownloadServiceStarter { jobId -> starterCalls += jobId; true }
        private val folder = FakeStorageFolder(accessible = folderAccessible)
        private val registry = searchRegistry(*adapters)

        val cache = SearchCache(MutableClock())

        private val pipeline = SearchPipeline(
            registry = registry,
            orchestrator = SearchOrchestrator(registry, SearchConcurrencyGate(), SourceIdHostResolver()),
            cache = cache,
            sourceStateRepository = SourceStateRepository(FakeSourceStateDao(emptyList())),
        )

        val viewModel = SearchViewModel(
            pipeline = pipeline,
            library = library,
            registry = registry,
            starter = starter,
            folder = folder,
        )

        fun state(): SearchUiState = viewModel.state.value

        fun titles(): List<String> = state().results.map { it.primary.item.title }
    }

    private class FakeLibraryAdd(
        private val outcome: AddOutcome = AddOutcome.Refused(AddRefusal.NO_OCCURRENCE),
    ) : LibraryAdd {
        val added = mutableListOf<SearchResult>()

        override suspend fun add(result: SearchResult): AddOutcome {
            added += result
            return outcome
        }
    }

    private companion object {
        const val DUNE_MD5 = "0123456789abcdef0123456789abcdef"
        const val MESSIAH_MD5 = "fedcba9876543210fedcba9876543210"

        fun resultOf(sourceId: SourceId): SearchResult {
            val item = md5Item(sourceId, DUNE_MD5)
            return SearchResult(
                contentKey = item.contentKey,
                occurrences = listOf(SearchOccurrence(item, isPrimary = true)),
            )
        }
    }
}
