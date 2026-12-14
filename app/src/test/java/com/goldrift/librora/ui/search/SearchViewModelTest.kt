package com.goldrift.librora.ui.search

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.goldrift.librora.core.database.SearchHistory
import com.goldrift.librora.core.database.SearchHistoryDao
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.database.InstalledExtension
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.extensions.ExtensionCapability
import com.goldrift.librora.data.extensions.ExtensionInstallRefusal
import com.goldrift.librora.data.extensions.ExtensionInstallResult
import com.goldrift.librora.data.extensions.ExtensionManifest
import com.goldrift.librora.data.extensions.ExtensionOrigin
import com.goldrift.librora.data.extensions.ExtensionPagination
import com.goldrift.librora.data.extensions.ExtensionRollbackResult
import com.goldrift.librora.data.extensions.ExtensionSettingsRepository
import com.goldrift.librora.data.extensions.ExtensionStore
import com.goldrift.librora.data.extensions.InstalledPackage
import com.goldrift.librora.data.extensions.JsExtensionContext
import com.goldrift.librora.data.extensions.JsRuntime
import com.goldrift.librora.data.extensions.SemVer
import com.goldrift.librora.data.sources.RegistrySourceLabelProvider
import com.goldrift.librora.data.sources.SourceRegistry
import java.io.File
import java.nio.file.Files
import com.goldrift.librora.core.network.ChallengeProvider
import com.goldrift.librora.core.updater.InstalledVersion
import com.goldrift.librora.core.updater.InstalledVersionProvider
import com.goldrift.librora.core.updater.UpdateChecker
import com.goldrift.librora.core.updater.UpdaterFetch
import com.goldrift.librora.core.updater.UpdaterTransport
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import com.goldrift.librora.core.network.ChallengeSignal
import com.goldrift.librora.data.download.CoverStore
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.sources.SearchFilters
import com.goldrift.librora.data.sources.SourceAdapter
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.sources.SourceLabelProvider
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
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
    fun addingAResultMarksItAddedWithoutANotice() = runTest(dispatcher) {
        val library = FakeLibraryAdd(AddOutcome.Queued(DownloadKind.HTTP))
        val fixture = Fixture(
            FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty },
            library = library,
        )
        val result = resultOf(SourceId.LIBGEN)

        fixture.viewModel.addResult(result)
        advanceUntilIdle()

        assertNull(fixture.state().notice)
        assertEquals(setOf(result.contentKey), fixture.state().addedContentKeys)
        assertEquals(listOf(result), library.added)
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
        val result = resultOf(SourceId.LIBGEN)

        fixture.viewModel.addResult(result)
        advanceUntilIdle()

        assertEquals(listOf("job-1"), fixture.starterCalls)
        assertNull(fixture.state().notice)
        assertEquals(setOf(result.contentKey), fixture.state().addedContentKeys)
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
        assertTrue(fixture.state().addedContentKeys.isEmpty())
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
        assertTrue(fixture.state().addedContentKeys.isEmpty())
    }

    @Test
    fun queuedAddWithoutAccessibleFolderDoesNotStartTheServiceButStillMarksAdded() = runTest(dispatcher) {
        val fixture = Fixture(
            FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty },
            library = FakeLibraryAdd(AddOutcome.Queued(DownloadKind.HTTP, jobId = "job-1")),
            folderAccessible = false,
        )
        val result = resultOf(SourceId.LIBGEN)

        fixture.viewModel.addResult(result)
        advanceUntilIdle()

        assertEquals(emptyList<String?>(), fixture.starterCalls)
        assertNull(fixture.state().notice)
        assertEquals(setOf(result.contentKey), fixture.state().addedContentKeys)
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

    @Test
    fun knownKeyFetchesRicherDetail() = runTest(dispatcher) {
        val searchItem = md5Item(SourceId.LIBGEN, DUNE_MD5)
            .copy(description = "Search description", publisher = "Search Publisher")
        val richItem = searchItem.copy(description = "Rich description", publisher = "Rich Publisher")
        val adapter = FakeSearchAdapter(
            SourceId.LIBGEN,
            detailRespond = { SourceResult.Success(listOf(richItem), 1) },
        ) { SourceResult.Success(listOf(searchItem), 1) }
        val fixture = Fixture(adapter)

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()
        val original = fixture.state().results.single()

        fixture.viewModel.openDetail(original.contentKey.value)
        advanceUntilIdle()

        val ready = fixture.state().detail as SearchDetailUiState.Ready
        assertEquals("Rich description", ready.displayedItem.description)
        assertEquals("Rich Publisher", ready.displayedItem.publisher)
        assertFalse(ready.detailsUnavailable)
        assertEquals(original, ready.result)
    }

    @Test
    fun blockedDetailFallsBack() = runTest(dispatcher) {
        val challenge = ChallengeSignal(ChallengeProvider.DIAMWALL, "diamwall-proof-of-work", solvable = true)
        val searchItem = md5Item(SourceId.LIBGEN, DUNE_MD5)
            .copy(description = "Search description", publisher = "Search Publisher")
        val adapter = FakeSearchAdapter(
            SourceId.LIBGEN,
            detailRespond = { SourceResult.Blocked(challenge) },
        ) { SourceResult.Success(listOf(searchItem), 1) }
        val library = FakeLibraryAdd(AddOutcome.Queued(DownloadKind.HTTP, jobId = "job-1"))
        val fixture = Fixture(adapter, library = library)

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()
        val original = fixture.state().results.single()

        fixture.viewModel.openDetail(original.contentKey.value)
        advanceUntilIdle()

        val ready = fixture.state().detail as SearchDetailUiState.Ready
        assertEquals("Search description", ready.displayedItem.description)
        assertEquals("Search Publisher", ready.displayedItem.publisher)
        assertTrue(ready.detailsUnavailable)

        fixture.viewModel.addDetailResult { }
        advanceUntilIdle()

        assertEquals(listOf(original), library.added)
    }

    @Test
    fun hangingDetailFallsBackAfterTimeout() = runTest(dispatcher) {
        val searchItem = md5Item(SourceId.LIBGEN, DUNE_MD5)
            .copy(description = "Search description", publisher = "Search Publisher")
        val adapter = FakeSearchAdapter(
            SourceId.LIBGEN,
            detailRespond = {
                delay(60_000)
                SourceResult.Success(listOf(it.copy(description = "Rich description")), 1)
            },
        ) { SourceResult.Success(listOf(searchItem), 1) }
        val fixture = Fixture(adapter)

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()
        val original = fixture.state().results.single()

        fixture.viewModel.openDetail(original.contentKey.value)
        advanceTimeBy(10_000)
        runCurrent()

        val ready = fixture.state().detail as SearchDetailUiState.Ready
        assertEquals("Search description", ready.displayedItem.description)
        assertEquals("Search Publisher", ready.displayedItem.publisher)
        assertTrue(ready.detailsUnavailable)
    }

    @Test
    fun fetchedItemWithDifferentKeyDoesNotChangeAdd() = runTest(dispatcher) {
        val searchItem = md5Item(SourceId.LIBGEN, DUNE_MD5)
        val otherItem = md5Item(SourceId.LIBGEN, MESSIAH_MD5, title = "Other Book")
        val adapter = FakeSearchAdapter(
            SourceId.LIBGEN,
            detailRespond = { SourceResult.Success(listOf(otherItem), 1) },
        ) { SourceResult.Success(listOf(searchItem), 1) }
        val library = FakeLibraryAdd(AddOutcome.Queued(DownloadKind.HTTP, jobId = "job-1"))
        val fixture = Fixture(adapter, library = library)

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()
        val original = fixture.state().results.single()

        fixture.viewModel.openDetail(original.contentKey.value)
        advanceUntilIdle()

        val ready = fixture.state().detail as SearchDetailUiState.Ready
        assertEquals(original.contentKey, ready.result.contentKey)
        assertEquals("Other Book", ready.displayedItem.title)

        fixture.viewModel.addDetailResult { }
        advanceUntilIdle()

        assertEquals(listOf(original), library.added)
    }

    @Test
    fun unknownKeyIsUnavailable() = runTest(dispatcher) {
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) {
            SourceResult.Success(listOf(md5Item(SourceId.LIBGEN, DUNE_MD5)), 1)
        }
        val fixture = Fixture(adapter)

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()

        fixture.viewModel.openDetail("EBOOK:MD5:ffffffffffffffffffffffffffffffff")

        assertEquals(
            SearchDetailUiState.Unavailable("EBOOK:MD5:ffffffffffffffffffffffffffffffff"),
            fixture.state().detail,
        )
        assertEquals(emptyList<com.goldrift.librora.data.sources.SourceItem>(), adapter.detailRequests)
    }

    @Test
    fun addFromDetailWithFolderStartsServiceOnceAndMarksAdded() = runTest(dispatcher) {
        val coverUrl = "https://example.invalid/dune-cover.jpg"
        val searchItem = md5Item(SourceId.LIBGEN, DUNE_MD5).copy(coverUrl = coverUrl)
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) {
            SourceResult.Success(listOf(searchItem), 1)
        }
        val fixture = Fixture(
            adapter,
            library = FakeLibraryAdd(AddOutcome.Queued(DownloadKind.HTTP, jobId = "job-1")),
            folderAccessible = true,
        )

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()
        val original = fixture.state().results.single()
        fixture.viewModel.openDetail(original.contentKey.value)
        advanceUntilIdle()

        fixture.viewModel.addDetailResult { }
        advanceUntilIdle()

        assertEquals(listOf("job-1"), fixture.starterCalls)
        assertNull(fixture.state().notice)
        assertEquals(setOf(original.contentKey), fixture.state().addedContentKeys)
        assertEquals(listOf(coverUrl), fixture.coverStore.fetchCalls)
    }

    @Test
    fun addFromDetailWithoutFolderNeverStartsService() = runTest(dispatcher) {
        val searchItem = md5Item(SourceId.LIBGEN, DUNE_MD5)
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) {
            SourceResult.Success(listOf(searchItem), 1)
        }
        val fixture = Fixture(
            adapter,
            library = FakeLibraryAdd(AddOutcome.Queued(DownloadKind.HTTP, jobId = "job-1")),
            folderAccessible = false,
        )

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()
        val original = fixture.state().results.single()
        fixture.viewModel.openDetail(original.contentKey.value)
        advanceUntilIdle()

        fixture.viewModel.addDetailResult { }
        advanceUntilIdle()

        assertEquals(emptyList<String?>(), fixture.starterCalls)
    }

    @Test
    fun refusedAddFromDetailFetchesNoCoverAndStaysReady() = runTest(dispatcher) {
        val coverUrl = "https://example.invalid/dune-cover.jpg"
        val searchItem = md5Item(SourceId.LIBGEN, DUNE_MD5).copy(coverUrl = coverUrl)
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) {
            SourceResult.Success(listOf(searchItem), 1)
        }
        val refusalOutcome = AddOutcome.Refused(AddRefusal.NO_OCCURRENCE)
        val fixture = Fixture(
            adapter,
            library = FakeLibraryAdd(refusalOutcome),
            folderAccessible = true,
        )

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()
        val original = fixture.state().results.single()
        fixture.viewModel.openDetail(original.contentKey.value)
        advanceUntilIdle()

        val outcomes = mutableListOf<AddOutcome>()
        fixture.viewModel.addDetailResult { outcomes += it }
        advanceUntilIdle()

        assertEquals(listOf(refusalOutcome), outcomes)
        assertEquals(SearchNotice.Refused, fixture.state().notice)
        assertTrue(fixture.state().detail is SearchDetailUiState.Ready)
        assertEquals(emptyList<String>(), fixture.coverStore.fetchCalls)
    }

    @Test
    fun listAddQueuedFetchesCover() = runTest(dispatcher) {
        val coverUrl = "https://example.invalid/dune-cover.jpg"
        val item = md5Item(SourceId.LIBGEN, DUNE_MD5).copy(coverUrl = coverUrl)
        val result = SearchResult(
            contentKey = item.contentKey,
            occurrences = listOf(SearchOccurrence(item, isPrimary = true)),
        )
        val fixture = Fixture(
            FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty },
            library = FakeLibraryAdd(AddOutcome.Queued(DownloadKind.HTTP, jobId = "job-1")),
        )

        fixture.viewModel.addResult(result)
        advanceUntilIdle()

        assertEquals(listOf(coverUrl), fixture.coverStore.fetchCalls)
    }

    @Test
    fun noKeyAudiobookDetailShowsMagnet() = runTest(dispatcher) {
        val audiobook = md5Item(
            SourceId.ABB,
            DUNE_MD5,
            title = "Dune",
            mediaType = MediaType.AUDIOBOOK,
        ).copy(hashType = HashType.BTIH, hashValue = "0123456789abcdef0123456789abcdef01234567")
        val adapter = FakeSearchAdapter(SourceId.ABB) {
            SourceResult.Success(listOf(audiobook), 1)
        }
        val fixture = Fixture(adapter)

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()
        val original = fixture.state().results.single()

        fixture.viewModel.openDetail(original.contentKey.value)
        advanceUntilIdle()

        val ready = fixture.state().detail as SearchDetailUiState.Ready
        assertEquals(
            "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Dune",
            ready.magnetUri,
        )
    }

    @Test
    fun audiobookDetailMagnetComesFromTheFetchedDetailHash() = runTest(dispatcher) {
        val searchItem = md5Item(
            SourceId.ABB,
            DUNE_MD5,
            sourceRef = "dune",
            title = "Dune",
            mediaType = MediaType.AUDIOBOOK,
        ).copy(hashType = HashType.NONE, hashValue = null)
        val fetched = searchItem.copy(
            hashType = HashType.BTIH,
            hashValue = "0123456789abcdef0123456789abcdef01234567",
        )
        val adapter = FakeSearchAdapter(
            SourceId.ABB,
            detailRespond = { SourceResult.Success(listOf(fetched), 1) },
        ) { SourceResult.Success(listOf(searchItem), 1) }
        val fixture = Fixture(adapter)

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()
        val original = fixture.state().results.single()

        fixture.viewModel.openDetail(original.contentKey.value)
        advanceUntilIdle()

        val ready = fixture.state().detail as SearchDetailUiState.Ready
        assertEquals(
            "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Dune",
            ready.magnetUri,
        )
    }

    @Test
    fun fetchedDetailTitleDoesNotChangeMagnetDn() = runTest(dispatcher) {
        val audiobook = md5Item(
            SourceId.ABB,
            DUNE_MD5,
            title = "Dune",
            mediaType = MediaType.AUDIOBOOK,
        ).copy(hashType = HashType.BTIH, hashValue = "0123456789abcdef0123456789abcdef01234567")
        val fetched = audiobook.copy(title = "Fetched Title")
        val adapter = FakeSearchAdapter(
            SourceId.ABB,
            detailRespond = { SourceResult.Success(listOf(fetched), 1) },
        ) { SourceResult.Success(listOf(audiobook), 1) }
        val fixture = Fixture(adapter)

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()
        val original = fixture.state().results.single()

        fixture.viewModel.openDetail(original.contentKey.value)
        advanceUntilIdle()

        val ready = fixture.state().detail as SearchDetailUiState.Ready
        assertEquals("Fetched Title", ready.displayedItem.title)
        assertEquals(
            "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Dune",
            ready.magnetUri,
        )
    }

    @Test
    fun httpsSourceUrlsFiltersToHttpsOnly() {
        val httpItem = md5Item(
            SourceId.LIBGEN,
            DUNE_MD5,
            sourceRef = "book-a",
            sourceUrl = "http://example.invalid/book-a",
        )
        val httpsItem = md5Item(
            SourceId.ZLIBRARY,
            DUNE_MD5,
            sourceRef = "book-b",
            sourceUrl = "https://example.invalid/book-b",
        )
        val result = SearchResult(
            contentKey = httpItem.contentKey,
            occurrences = listOf(
                SearchOccurrence(httpItem, isPrimary = true),
                SearchOccurrence(httpsItem, isPrimary = false),
            ),
        )

        assertEquals(listOf("https://example.invalid/book-b"), httpsSourceUrls(result))
    }

    @Test
    fun grayscaleSettingReachesState() = runTest(dispatcher) {
        val fixture = Fixture(FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty })

        assertTrue(fixture.state().einkGrayscaleCovers)

        fixture.settings.setEinkGrayscaleCovers(false)
        advanceUntilIdle()

        assertFalse(fixture.state().einkGrayscaleCovers)
    }

    @Test
    fun sourceLabelsUseManifestNameAndFallBackToIdValue() = runTest(dispatcher) {
        val fixtureId = SourceId("com.example.books")
        val manifestNames = mapOf(fixtureId to "Fixture Books")
        val fixture = Fixture(
            FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(listOf(md5Item(SourceId.LIBGEN, DUNE_MD5)), 1) },
            FakeSearchAdapter(fixtureId) { SourceResult.Success(listOf(md5Item(fixtureId, MESSIAH_MD5, sourceRef = "book-101", title = "Dune Messiah")), 1) },
            labelProvider = SourceLabelProvider { manifestNames[it] },
        )

        assertEquals("Fixture Books", fixture.state().sourceLabels[fixtureId])
        assertEquals("LIBGEN", fixture.state().sourceLabels[SourceId.LIBGEN])

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()

        assertEquals("Fixture Books", fixture.state().sourceLabels[fixtureId])
        assertEquals("LIBGEN", fixture.state().sourceLabels[SourceId.LIBGEN])
    }

    @Test
    fun sourceChipsFollowInstalledExtensionsWithManifestNames() = runTest(dispatcher) {
        val fixtureId = SourceId("com.example.books")
        val store = FakeExtensionStore()
        val registry = SourceRegistry(
            store,
            SourceStateRepository(FakeSourceStateDao(emptyList())),
            object : JsRuntime {
                override suspend fun call(context: JsExtensionContext, entry: String, request: Map<String, Any?>): Any? = null
            },
            ExtensionSettingsRepository(FakePreferencesDataStore()),
        )
        val fixture = Fixture(
            labelProvider = RegistrySourceLabelProvider(registry),
            registryOverride = registry,
        )

        // No extension installed: no source chips.
        assertEquals(emptyList<SourceId>(), fixture.state().availableSources)

        store.packages = listOf(installedPackage(fixtureId, "Fixture Books"))
        fixture.viewModel.refreshAvailableSources()

        assertEquals(listOf(fixtureId), fixture.state().availableSources)
        assertEquals(setOf(fixtureId), fixture.state().selectedSources)
        assertEquals("Fixture Books", fixture.state().sourceLabels[fixtureId])

        fixture.viewModel.toggleSource(fixtureId)
        store.packages = listOf(
            installedPackage(fixtureId, "Fixture Books"),
            installedPackage(SourceId.LIBGEN, "LibGen"),
        )
        fixture.viewModel.refreshAvailableSources()

        // The deselection survives a refresh; the newly installed source starts selected.
        assertEquals(setOf(SourceId.LIBGEN), fixture.state().selectedSources)
        assertEquals("LibGen", fixture.state().sourceLabels[SourceId.LIBGEN])

        store.packages = emptyList()
        fixture.viewModel.refreshAvailableSources()

        assertEquals(emptyList<SourceId>(), fixture.state().availableSources)
        assertEquals(emptySet<SourceId>(), fixture.state().selectedSources)
    }

    @Test
    fun updateBadgeHiddenWithoutPendingManifest() = runTest(dispatcher) {
        val fixture = Fixture(FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty })
        advanceUntilIdle()

        assertFalse(fixture.state().updateBadgeVisible)
    }

    @Test
    fun updateBadgeShownForPendingNewerManifest() = runTest(dispatcher) {
        val fixture = Fixture(FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty })
        advanceUntilIdle()
        assertFalse(fixture.state().updateBadgeVisible)

        fixture.settings.setPendingUpdateManifestJson(pendingManifestJson())
        advanceUntilIdle()

        assertTrue(fixture.state().updateBadgeVisible)
    }

    @Test
    fun updateBadgeHiddenAfterSeenVersionCode() = runTest(dispatcher) {
        val fixture = Fixture(FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty })
        fixture.settings.setPendingUpdateManifestJson(pendingManifestJson())
        advanceUntilIdle()
        assertTrue(fixture.state().updateBadgeVisible)

        fixture.settings.setUpdateSeenVersionCode(10204)
        advanceUntilIdle()

        assertFalse(fixture.state().updateBadgeVisible)
    }

    @Test
    fun clearingQueryResetsResultsStatusesAndPage() = runTest(dispatcher) {
        val libgen = FakeSearchAdapter(SourceId.LIBGEN) {
            SourceResult.Success(listOf(md5Item(SourceId.LIBGEN, DUNE_MD5)), 1)
        }
        val fixture = Fixture(libgen)

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()
        assertEquals(listOf("Dune"), fixture.titles())
        assertEquals(1, fixture.state().page)

        fixture.viewModel.onQueryChange("")
        advanceUntilIdle()

        assertEquals("", fixture.state().query)
        assertTrue(fixture.state().results.isEmpty())
        assertTrue(fixture.state().statuses.isEmpty())
        assertEquals(0, fixture.state().page)
        assertFalse(fixture.state().searching)
        assertFalse(fixture.state().canLoadMore)
    }

    @Test
    fun submitRecordsRecentQueriesAndClearRemovesThem() = runTest(dispatcher) {
        val libgen = FakeSearchAdapter(SourceId.LIBGEN) {
            SourceResult.Success(listOf(md5Item(SourceId.LIBGEN, DUNE_MD5)), 1)
        }
        val fixture = Fixture(libgen)

        fixture.viewModel.onQueryChange("dune")
        fixture.viewModel.submit()
        advanceUntilIdle()
        assertEquals(listOf("dune"), fixture.state().recentQueries)

        fixture.viewModel.clearRecentQueries()
        advanceUntilIdle()
        assertEquals(emptyList<String>(), fixture.state().recentQueries)
    }

    @Test
    fun sourceStatusStripHidesWhenAllSourcesDoneAndNotSearching() {
        val allDone = SearchUiState(
            searching = false,
            statuses = mapOf(
                SourceId.LIBGEN to SourceSearchStatus.Done,
                SourceId.ZLIBRARY to SourceSearchStatus.Done,
            ),
        )
        assertFalse(showSourceStatusStrip(allDone))
        assertTrue(showSourceStatusStrip(allDone.copy(searching = true)))
        assertTrue(
            showSourceStatusStrip(
                allDone.copy(
                    statuses = mapOf(
                        SourceId.LIBGEN to SourceSearchStatus.Done,
                        SourceId.ZLIBRARY to SourceSearchStatus.Failed(SourceFailureReason.Timeout),
                    ),
                ),
            ),
        )
    }

    private class Fixture(
        vararg adapters: SourceAdapter,
        val library: FakeLibraryAdd = FakeLibraryAdd(),
        folderAccessible: Boolean = false,
        val labelProvider: SourceLabelProvider = SourceLabelProvider { null },
        val coverStore: FakeCoverStore = FakeCoverStore(),
        val settings: LibroraSettings = LibroraSettings(FakePreferencesDataStore()),
        val registryOverride: SourceRegistry? = null,
    ) {
        val starterCalls = mutableListOf<String?>()
        private val starter = DownloadServiceStarter { jobId -> starterCalls += jobId; true }
        private val folder = FakeStorageFolder(accessible = folderAccessible)
        private val registry = registryOverride ?: searchRegistry(*adapters)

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
            coverStore = coverStore,
            labelProvider = labelProvider,
            settings = settings,
            updateChecker = UpdateChecker(
                settings,
                FakeBadgeTransport,
                FakeBadgeInstalledVersionProvider,
                Clock.fixed(Instant.ofEpochMilli(1760000000000L), ZoneOffset.UTC),
            ),
            searchHistoryDao = FakeSearchHistoryDao(),
        )

        fun state(): SearchUiState = viewModel.state.value

        fun titles(): List<String> = state().results.map { it.primary.item.title }
    }

    private class FakeSearchHistoryDao : SearchHistoryDao {
        private val entries = mutableListOf<SearchHistory>()

        override suspend fun insert(history: SearchHistory): Long {
            val id = entries.size + 1L
            entries += history.copy(id = id)
            return id
        }

        override suspend fun getAll(): List<SearchHistory> =
            entries.sortedWith(compareByDescending<SearchHistory> { it.lastUsedAt }.thenByDescending { it.id })

        override suspend fun getRecent(limit: Int): List<SearchHistory> = getAll().take(limit)

        override suspend fun clear() {
            entries.clear()
        }
    }

    private object FakeBadgeTransport : UpdaterTransport {
        override suspend fun fetch(url: String): UpdaterFetch {
            val bytes = pendingManifestJson(installed = true).toByteArray()
            return UpdaterFetch(bytes, bytes.size.toLong())
        }
    }

    private object FakeBadgeInstalledVersionProvider : InstalledVersionProvider {
        override fun get(): InstalledVersion = InstalledVersion("1.2.3", 10203, canSelfUpdate = false)
    }

    private class FakeCoverStore(
        private val uriByUrl: Map<String, String> = emptyMap(),
    ) : CoverStore {
        val fetchCalls = mutableListOf<String>()
        val deleteCalls = mutableListOf<String>()

        override suspend fun fetchAndStore(url: String): String? {
            fetchCalls += url
            return uriByUrl[url]
        }

        override suspend fun uriFor(url: String): String? = uriByUrl[url]

        override suspend fun deleteFor(url: String) {
            deleteCalls += url
        }
    }

    private fun installedPackage(sourceId: SourceId, name: String): InstalledPackage {
        val directory = Files.createTempDirectory("ext-" + sourceId.value).toFile()
        File(directory, "main.js").writeText("function search() { return []; }")
        return InstalledPackage(
            entity = InstalledExtension(
                sourceId = sourceId,
                name = name,
                version = "1.0.0",
                apiVersion = 1,
                origin = ExtensionOrigin.Seed.storageValue,
                signerFingerprint = null,
                manifestJson = "",
                installedAt = 0L,
            ),
            manifest = ExtensionManifest(
                id = sourceId,
                name = name,
                version = SemVer(1, 0, 0),
                apiVersion = 1,
                mediaTypes = listOf(MediaType.EBOOK),
                hosts = listOf("example.invalid"),
                capabilities = setOf(ExtensionCapability.SEARCH),
                pagination = ExtensionPagination.PAGE,
                filters = emptySet(),
                settings = emptyList(),
            ),
            directory = directory,
        )
    }

    private class FakeExtensionStore : ExtensionStore {
        var packages: List<InstalledPackage> = emptyList()

        override suspend fun install(
            packageDir: File,
            origin: ExtensionOrigin,
            signerFingerprint: String?,
        ): ExtensionInstallResult =
            ExtensionInstallResult.Refused(ExtensionInstallRefusal.PackageDirInvalid("test store"))

        override suspend fun installed(sourceId: SourceId): InstalledPackage? =
            packages.firstOrNull { it.entity.sourceId == sourceId }

        override suspend fun list(): List<InstalledPackage> = packages

        override suspend fun remove(sourceId: SourceId): Boolean {
            val existed = packages.any { it.entity.sourceId == sourceId }
            packages = packages.filterNot { it.entity.sourceId == sourceId }
            return existed
        }

        override suspend fun rollback(sourceId: SourceId): ExtensionRollbackResult =
            ExtensionRollbackResult.NotInstalled

        override fun cachedList(): List<InstalledPackage> = packages

        override suspend fun refresh(): List<InstalledPackage> = packages

        override suspend fun setRemotelyDisabled(sourceId: SourceId, disabled: Boolean) = Unit
    }

    private class FakePreferencesDataStore : DataStore<Preferences> {
        private val flow = MutableStateFlow(emptyPreferences())

        override val data: Flow<Preferences> = flow

        override suspend fun updateData(
            transform: suspend (t: Preferences) -> Preferences,
        ): Preferences {
            val updated = transform(flow.value)
            flow.value = updated
            return updated
        }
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

        fun pendingManifestJson(installed: Boolean = false): String {
            val version = if (installed) "1.2.3" else "1.2.4"
            val code = if (installed) 10203 else 10204
            val tag = if (installed) "v1.2.3" else "v1.2.4"
            val sha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
            return """{"version":"$version","versionCode":$code,"notes":"Bug fixes","apk":{"url":"https://github.com/GoldRift/Librora/releases/download/$tag/librora.apk","size":12345678,"sha256":"$sha"}}"""
        }

        fun resultOf(sourceId: SourceId): SearchResult {
            val item = md5Item(sourceId, DUNE_MD5)
            return SearchResult(
                contentKey = item.contentKey,
                occurrences = listOf(SearchOccurrence(item, isPrimary = true)),
            )
        }
    }
}
