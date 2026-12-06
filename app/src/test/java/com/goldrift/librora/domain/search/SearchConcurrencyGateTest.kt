package com.goldrift.librora.domain.search

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchConcurrencyGateTest {
    @Test
    fun globalConcurrencyIsFourAcrossSixHosts() = runTest {
        val gate = SearchConcurrencyGate()
        val release = CompletableDeferred<Unit>()
        val active = AtomicInteger()
        val maxActive = AtomicInteger()
        val finished = AtomicInteger()

        val jobs = (1..6).map { index ->
            launch {
                gate.withPermit("host$index.example.com") {
                    maxActive.updateAndGet { maxOf(it, active.incrementAndGet()) }
                    release.await()
                    active.decrementAndGet()
                }
                finished.incrementAndGet()
            }
        }
        advanceUntilIdle()

        assertEquals(4, maxActive.get())
        assertEquals(0, finished.get())

        release.complete(Unit)
        advanceUntilIdle()
        jobs.forEach { it.join() }

        assertEquals(4, maxActive.get())
        assertEquals(6, finished.get())
    }

    @Test
    fun perHostConcurrencyIsTwoOnOneHost() = runTest {
        val gate = SearchConcurrencyGate()
        val release = CompletableDeferred<Unit>()
        val active = AtomicInteger()
        val maxActive = AtomicInteger()
        val finished = AtomicInteger()

        val jobs = (1..4).map {
            launch {
                gate.withPermit("libgen.li") {
                    maxActive.updateAndGet { maxOf(it, active.incrementAndGet()) }
                    release.await()
                    active.decrementAndGet()
                }
                finished.incrementAndGet()
            }
        }
        advanceUntilIdle()

        assertEquals(2, maxActive.get())
        assertEquals(0, finished.get())

        release.complete(Unit)
        advanceUntilIdle()
        jobs.forEach { it.join() }

        assertEquals(2, maxActive.get())
        assertEquals(4, finished.get())
    }

    @Test
    fun busyHostDoesNotStarveAnotherHost() = runTest {
        val gate = SearchConcurrencyGate()
        val releaseHostA = CompletableDeferred<Unit>()
        val enteredHostA = AtomicInteger()

        val hostAJobs = (1..2).map {
            launch {
                gate.withPermit("libgen.li") {
                    enteredHostA.incrementAndGet()
                    releaseHostA.await()
                }
            }
        }
        advanceUntilIdle()
        assertEquals(2, enteredHostA.get())

        var queuedOnHostAEntered = false
        launch {
            gate.withPermit("LibGen.li") { queuedOnHostAEntered = true }
        }
        var enteredHostB = false
        launch {
            gate.withPermit("annas-archive.org") { enteredHostB = true }
        }
        advanceUntilIdle()

        assertFalse(queuedOnHostAEntered)
        assertTrue(enteredHostB)

        releaseHostA.complete(Unit)
        advanceUntilIdle()
        hostAJobs.forEach { it.join() }
        assertTrue(queuedOnHostAEntered)
    }

    @Test
    fun permitIsReleasedWhenBlockThrows() = runTest {
        val gate = SearchConcurrencyGate()

        val failure = runCatching {
            gate.withPermit("libgen.li") { throw IllegalStateException("adapter failed") }
        }
        assertEquals("adapter failed", failure.exceptionOrNull()?.message)

        val release = CompletableDeferred<Unit>()
        val active = AtomicInteger()
        val maxActive = AtomicInteger()

        val jobs = (1..2).map {
            launch {
                gate.withPermit("libgen.li") {
                    maxActive.updateAndGet { maxOf(it, active.incrementAndGet()) }
                    release.await()
                    active.decrementAndGet()
                }
            }
        }
        advanceUntilIdle()

        assertEquals(2, maxActive.get())

        release.complete(Unit)
        advanceUntilIdle()
        jobs.forEach { it.join() }
    }

    @Test
    fun aCancelledCallerWaitingForTheGlobalPermitLeavesItsHostPermitForOthers() = runTest {
        val gate = SearchConcurrencyGate()
        val releaseGlobal = CompletableDeferred<Unit>()
        val globalHolders = AtomicInteger()

        // Four other hosts take every global permit, so the next caller queues for one while it
        // already owns a permit for its own host.
        val blockers = (1..4).map { index ->
            launch {
                gate.withPermit("host$index.example.com") {
                    globalHolders.incrementAndGet()
                    releaseGlobal.await()
                }
            }
        }
        advanceUntilIdle()
        assertEquals(4, globalHolders.get())

        var queuedEntered = false
        val queued = launch { gate.withPermit("libgen.li") { queuedEntered = true } }
        advanceUntilIdle()
        assertFalse(queuedEntered)

        queued.cancelAndJoin()
        releaseGlobal.complete(Unit)
        advanceUntilIdle()
        blockers.forEach { it.join() }

        var freshEntered = 0
        val releaseFresh = CompletableDeferred<Unit>()
        val fresh = (1..2).map {
            launch {
                gate.withPermit("libgen.li") {
                    freshEntered++
                    releaseFresh.await()
                }
            }
        }
        advanceUntilIdle()

        // Both host permits are free again: the cancelled caller gave back the one it took, and no
        // holder is left behind from the four that finished.
        assertEquals(2, freshEntered)

        releaseFresh.complete(Unit)
        advanceUntilIdle()
        fresh.forEach { it.join() }
    }

    @Test
    fun hostKeysAreCaseInsensitive() = runTest {
        val gate = SearchConcurrencyGate()
        val release = CompletableDeferred<Unit>()
        val active = AtomicInteger()
        val maxActive = AtomicInteger()

        val holders = listOf("LibGen.li", "libgen.li").map { host ->
            launch {
                gate.withPermit(host) {
                    maxActive.updateAndGet { maxOf(it, active.incrementAndGet()) }
                    release.await()
                    active.decrementAndGet()
                }
            }
        }
        advanceUntilIdle()

        var thirdEntered = false
        launch {
            gate.withPermit("LIBGEN.LI") { thirdEntered = true }
        }
        advanceUntilIdle()

        assertEquals(2, maxActive.get())
        assertFalse(thirdEntered)

        release.complete(Unit)
        advanceUntilIdle()
        holders.forEach { it.join() }

        assertTrue(thirdEntered)
    }
}
