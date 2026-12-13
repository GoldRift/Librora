package com.goldrift.librora.domain.search

import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.ChallengeProvider
import com.goldrift.librora.core.network.ChallengeSignal
import com.goldrift.librora.data.sources.SourceRegistry
import com.goldrift.librora.data.sources.SourceResolution
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.sources.SourceSearchRequest
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchOrchestratorTest {
    @Test
    fun fastSourceItemsReachTheCollectorWhileASlowSourceRuns() = runTest {
        // ANNAS is registered before LIBGEN, which is the order the fan-out starts sources in,
        // so a serialised fan-out would run the slow source to completion before the fast one.
        val slowItems = listOf(searchItem(SourceId.ANNAS, "Dune Messiah"))
        val slow = FakeSearchAdapter(SourceId.ANNAS) {
            delay(5_000)
            SourceResult.Success(slowItems, 1)
        }
        val fastItems = listOf(searchItem(SourceId.LIBGEN, "Dune"))
        val fast = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(fastItems, 1) }

        val events = mutableListOf<SearchEvent>()
        var slowWasStillRunningWhenFastItemsArrived = false
        orchestrator(searchRegistry(slow, fast)).search(request).collect { event ->
            events += event
            if (event == SearchEvent.SourceItems(SourceId.LIBGEN, fastItems)) {
                slowWasStillRunningWhenFastItemsArrived = !slow.completed
            }
        }

        assertTrue(slowWasStillRunningWhenFastItemsArrived)
        assertTrue(
            events.indexOf(SearchEvent.SourceItems(SourceId.LIBGEN, fastItems)) <
                events.indexOf(SearchEvent.SourceDone(SourceId.ANNAS)),
        )
        assertTrue(SearchEvent.SourceItems(SourceId.ANNAS, slowItems) in events)
        assertEquals(SearchEvent.AllDone, events.last())
    }

    @Test
    fun aSourcePastTenSecondsFailsWithTimeoutAndItsSiblingsStillFinish() = runTest {
        val quickItems = listOf(searchItem(SourceId.LIBGEN, "Dune"))
        val slow = FakeSearchAdapter(SourceId.ANNAS) {
            delay(30_000)
            SourceResult.Success(listOf(searchItem(SourceId.ANNAS, "Dune")), 1)
        }
        val quick = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(quickItems, 1) }

        val events = orchestrator(searchRegistry(slow, quick)).search(request).toList()

        assertEquals(
            1,
            events.count { it == SearchEvent.SourceFailed(SourceId.ANNAS, SourceFailureReason.Timeout) },
        )
        assertTrue(slow.cancelled)
        assertFalse(slow.completed)
        assertFalse(events.contains(SearchEvent.SourceDone(SourceId.ANNAS)))
        assertTrue(SearchEvent.SourceItems(SourceId.LIBGEN, quickItems) in events)
        assertTrue(SearchEvent.SourceDone(SourceId.LIBGEN) in events)
        assertEquals(SearchEvent.AllDone, events.last())
        assertEquals(1, events.count { it == SearchEvent.AllDone })
    }

    @Test
    fun theTenSecondBudgetIsTheBoundaryBetweenAnsweringAndTimingOut() = runTest {
        val insideItems = listOf(searchItem(SourceId.LIBGEN, "Dune"))
        val inside = FakeSearchAdapter(SourceId.LIBGEN) {
            delay(9_999)
            SourceResult.Success(insideItems, 1)
        }
        val outside = FakeSearchAdapter(SourceId.ANNAS) {
            delay(10_001)
            SourceResult.Success(listOf(searchItem(SourceId.ANNAS, "Dune")), 1)
        }

        val events = orchestrator(searchRegistry(outside, inside)).search(request).toList()

        assertTrue(SearchEvent.SourceItems(SourceId.LIBGEN, insideItems) in events)
        assertTrue(SearchEvent.SourceDone(SourceId.LIBGEN) in events)
        assertEquals(
            1,
            events.count { it == SearchEvent.SourceFailed(SourceId.ANNAS, SourceFailureReason.Timeout) },
        )
        assertTrue(outside.cancelled)
        assertEquals(SearchEvent.AllDone, events.last())
    }

    @Test
    fun fiveEnabledSourcesNeverRunMoreThanFourCallsAtOnce() = runTest {
        val release = CompletableDeferred<Unit>()
        val inFlight = AtomicInteger()
        val peak = AtomicInteger()
        val adapters = listOf(SourceId.ANNAS, SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.WELIB, SourceId.ABB).map { sourceId ->
            FakeSearchAdapter(sourceId) {
                peak.updateAndGet { maxOf(it, inFlight.incrementAndGet()) }
                release.await()
                inFlight.decrementAndGet()
                SourceResult.Empty
            }
        }

        val collector = launch { orchestrator(searchRegistry(*adapters.toTypedArray())).search(request).collect() }
        // runCurrent keeps virtual time still, so the ten-second source timeout stays out of the way.
        runCurrent()

        assertEquals(4, peak.get())
        assertEquals(4, inFlight.get())

        release.complete(Unit)
        advanceUntilIdle()
        collector.join()

        assertEquals(4, peak.get())
        assertEquals(5, adapters.count { it.completed })
    }

    @Test
    fun fourSourcesOnOneHostNeverRunMoreThanTwoCallsAtOnce() = runTest {
        val release = CompletableDeferred<Unit>()
        val inFlight = AtomicInteger()
        val peak = AtomicInteger()
        val adapters = listOf(SourceId.ANNAS, SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.WELIB).map { sourceId ->
            FakeSearchAdapter(sourceId) {
                peak.updateAndGet { maxOf(it, inFlight.incrementAndGet()) }
                release.await()
                inFlight.decrementAndGet()
                SourceResult.Empty
            }
        }
        val sharedHost = SearchHostResolver { "shared.example.invalid" }

        val collector = launch {
            orchestrator(searchRegistry(*adapters.toTypedArray()), sharedHost).search(request).collect()
        }
        runCurrent()

        assertEquals(2, peak.get())
        assertEquals(2, inFlight.get())

        release.complete(Unit)
        advanceUntilIdle()
        collector.join()

        assertEquals(2, peak.get())
        assertEquals(4, adapters.count { it.completed })
    }

    @Test
    fun eachFailureKeepsItsOwnReasonAndEmptyProducesOnlyDone() = runTest {
        val challenge = ChallengeSignal(ChallengeProvider.CLOUDFLARE, "cf-mitigated")
        val retryAfter = Duration.ofSeconds(30)
        val refusal = "The mirror is experimental"
        val cause = IllegalStateException("The LibGen page returned 500")
        val annas = FakeSearchAdapter(SourceId.ANNAS) { SourceResult.Blocked(challenge) }
        val libgen = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.RateLimited(retryAfter) }
        val zlibrary = FakeSearchAdapter(SourceId.ZLIBRARY) { SourceResult.Refused(refusal) }
        val welib = FakeSearchAdapter(SourceId.WELIB) { SourceResult.Error(cause) }
        val abb = FakeSearchAdapter(SourceId.ABB) { SourceResult.Empty }

        val events = orchestrator(searchRegistry(annas, libgen, zlibrary, welib, abb))
            .search(request)
            .toList()

        assertTrue(SearchEvent.SourceFailed(SourceId.ANNAS, SourceFailureReason.Blocked(challenge)) in events)
        assertTrue(SearchEvent.SourceFailed(SourceId.LIBGEN, SourceFailureReason.RateLimited(retryAfter)) in events)
        assertTrue(SearchEvent.SourceFailed(SourceId.ZLIBRARY, SourceFailureReason.Refused(refusal)) in events)
        val welibFailure = events.filterIsInstance<SearchEvent.SourceFailed>().single { it.sourceId == SourceId.WELIB }
        assertSame(cause, (welibFailure.reason as SourceFailureReason.Error).cause)

        val reasons = events.filterIsInstance<SearchEvent.SourceFailed>().map { it.reason }
        assertEquals(4, reasons.size)
        assertEquals(4, reasons.map { it::class }.toSet().size)

        assertTrue(SearchEvent.SourceDone(SourceId.ABB) in events)
        assertFalse(events.any { it is SearchEvent.SourceItems && it.sourceId == SourceId.ABB })
        assertTrue(events.filterIsInstance<SearchEvent.SourceItems>().none { it.items.isEmpty() })
        assertEquals(SearchEvent.AllDone, events.last())
    }

    @Test
    fun anEmptySuccessPageIsDegradedAndEmitsNoItems() = runTest {
        val empty = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(emptyList(), 1) }

        val events = orchestrator(searchRegistry(empty)).search(request).toList()

        assertEquals(
            listOf(
                SearchEvent.SourceStarted(SourceId.LIBGEN),
                SearchEvent.SourceDegraded(SourceId.LIBGEN),
                SearchEvent.SourceDone(SourceId.LIBGEN),
                SearchEvent.AllDone,
            ),
            events,
        )
    }

    @Test
    fun aSourceThatReportsNothingFoundIsNotDegraded() = runTest {
        val nothing = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty }

        val events = orchestrator(searchRegistry(nothing)).search(request).toList()

        assertEquals(
            listOf(
                SearchEvent.SourceStarted(SourceId.LIBGEN),
                SearchEvent.SourceDone(SourceId.LIBGEN),
                SearchEvent.AllDone,
            ),
            events,
        )
        assertTrue(events.none { it is SearchEvent.SourceDegraded })
    }

    @Test
    fun aResolvedResultBecomesAnErrorBecauseSearchNeverResolves() = runTest {
        val resolution = SourceResolution.Download(url = "https://cdn.example.invalid/ebook.epub")
        val resolving = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Resolved(resolution) }

        val events = orchestrator(searchRegistry(resolving)).search(request).toList()

        val failure = events.filterIsInstance<SearchEvent.SourceFailed>().single()
        assertEquals(SourceId.LIBGEN, failure.sourceId)
        val reason = failure.reason as SourceFailureReason.Error
        assertTrue(reason.cause is IllegalStateException)
        assertFalse(events.contains(SearchEvent.SourceDone(SourceId.LIBGEN)))
    }

    @Test
    fun aThrowingAdapterBecomesAnErrorAndSiblingsStillFinish() = runTest {
        val thrown = IllegalArgumentException("LibGen markup changed")
        val broken = FakeSearchAdapter(SourceId.ANNAS) { throw thrown }
        val healthyItems = listOf(searchItem(SourceId.LIBGEN, "Dune"))
        val healthy = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Success(healthyItems, 1) }

        val events = orchestrator(searchRegistry(broken, healthy)).search(request).toList()

        val failure = events.filterIsInstance<SearchEvent.SourceFailed>().single { it.sourceId == SourceId.ANNAS }
        // Coroutine stack trace recovery copies a thrown exception, so compare its content, not identity.
        val reason = failure.reason as SourceFailureReason.Error
        assertTrue(reason.cause is IllegalArgumentException)
        assertEquals("LibGen markup changed", reason.cause.message)
        assertTrue(SearchEvent.SourceItems(SourceId.LIBGEN, healthyItems) in events)
        assertTrue(SearchEvent.SourceDone(SourceId.LIBGEN) in events)
        assertEquals(SearchEvent.AllDone, events.last())
    }

    @Test
    fun aDisabledSourceEmitsNothingAndIsNeverCalled() = runTest {
        val enabled = FakeSearchAdapter(SourceId.ANNAS) { SourceResult.Empty }
        val disabled = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty }

        val events = orchestrator(searchRegistry(enabled, disabled, disabled = setOf(SourceId.LIBGEN)))
            .search(request)
            .toList()

        assertEquals(
            listOf(
                SearchEvent.SourceStarted(SourceId.ANNAS),
                SearchEvent.SourceDone(SourceId.ANNAS),
                SearchEvent.AllDone,
            ),
            events,
        )
        assertEquals(emptyList<SourceSearchRequest>(), disabled.requests)
    }

    @Test
    fun everyEnabledSourceStartsOnceEndsOnceAndAllDoneComesLast() = runTest {
        val annas = FakeSearchAdapter(SourceId.ANNAS) {
            SourceResult.Success(listOf(searchItem(SourceId.ANNAS, "Dune")), 1)
        }
        val libgen = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty }
        val zlibrary = FakeSearchAdapter(SourceId.ZLIBRARY) { error("Z-Library page fetch failed") }

        val events = orchestrator(searchRegistry(annas, libgen, zlibrary)).search(request).toList()

        for (sourceId in listOf(SourceId.ANNAS, SourceId.LIBGEN, SourceId.ZLIBRARY)) {
            assertEquals(1, events.count { it is SearchEvent.SourceStarted && it.sourceId == sourceId })
            val terminals = events.count {
                (it is SearchEvent.SourceDone && it.sourceId == sourceId) ||
                    (it is SearchEvent.SourceFailed && it.sourceId == sourceId)
            }
            assertEquals(1, terminals)
        }
        assertEquals(1, events.count { it == SearchEvent.AllDone })
        assertEquals(SearchEvent.AllDone, events.last())
    }

    @Test
    fun theAdapterReceivesTheCallerRequestUnchanged() = runTest {
        val adapter = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty }

        orchestrator(searchRegistry(adapter)).search(SourceSearchRequest(query = "dune", page = 2)).collect()

        assertEquals(listOf(SourceSearchRequest(query = "dune", page = 2)), adapter.requests)
    }

    @Test
    fun cancellingTheCollectorCancelsEveryStartedSource() = runTest {
        val adapters = listOf(SourceId.ANNAS, SourceId.LIBGEN, SourceId.ZLIBRARY).map { sourceId ->
            FakeSearchAdapter(sourceId) { awaitCancellation() }
        }
        val events = mutableListOf<SearchEvent>()

        val collector = launch {
            orchestrator(searchRegistry(*adapters.toTypedArray())).search(request).collect { events += it }
        }
        runCurrent()

        assertEquals(
            setOf(
                SearchEvent.SourceStarted(SourceId.ANNAS),
                SearchEvent.SourceStarted(SourceId.LIBGEN),
                SearchEvent.SourceStarted(SourceId.ZLIBRARY),
            ),
            events.toSet(),
        )
        assertTrue(adapters.none { it.cancelled })

        collector.cancelAndJoin()

        // The timeout path would have advanced virtual time to 10 000 ms before cancelling.
        assertEquals(0L, currentTime)
        assertEquals(3, adapters.count { it.cancelled })
        assertFalse(events.contains(SearchEvent.AllDone))
    }

    @Test
    fun onlyRestrictsTheFanOutAndNeverRevivesADisabledSource() = runTest {
        val annas = FakeSearchAdapter(SourceId.ANNAS) { SourceResult.Empty }
        val libgen = FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty }
        val zlibrary = FakeSearchAdapter(SourceId.ZLIBRARY) { SourceResult.Empty }

        val events = orchestrator(searchRegistry(annas, libgen, zlibrary, disabled = setOf(SourceId.ZLIBRARY)))
            .search(request, only = setOf(SourceId.LIBGEN, SourceId.ZLIBRARY))
            .toList()

        assertEquals(emptyList<SourceSearchRequest>(), annas.requests)
        assertEquals(1, libgen.requests.size)
        assertEquals(emptyList<SourceSearchRequest>(), zlibrary.requests)
        assertEquals(
            listOf(
                SearchEvent.SourceStarted(SourceId.LIBGEN),
                SearchEvent.SourceDone(SourceId.LIBGEN),
                SearchEvent.AllDone,
            ),
            events,
        )
    }

    @Test
    fun workContextDispatchesAdapterSearchOffCallerThread() = kotlinx.coroutines.runBlocking {
        val callerThread = Thread.currentThread()
        var adapterThread: Thread? = null
        val libgen = FakeSearchAdapter(SourceId.LIBGEN) {
            adapterThread = Thread.currentThread()
            SourceResult.Empty
        }

        val events = SearchOrchestrator(
            registry = searchRegistry(libgen),
            concurrencyGate = SearchConcurrencyGate(),
            hostResolver = SourceIdHostResolver(),
            workContext = kotlinx.coroutines.Dispatchers.IO,
        ).search(request).toList()

        assertTrue(SearchEvent.SourceDone(SourceId.LIBGEN) in events)
        assertTrue(adapterThread != null && adapterThread !== callerThread)
    }

    private val request = SourceSearchRequest(query = "dune", page = 2)

    private fun orchestrator(
        registry: SourceRegistry,
        hostResolver: SearchHostResolver = SourceIdHostResolver(),
    ): SearchOrchestrator = SearchOrchestrator(registry, SearchConcurrencyGate(), hostResolver)
}
