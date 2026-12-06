package com.goldrift.librora.domain.search

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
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
    fun permitIsReleasedWhenWaitingCallerIsCancelled() = runTest {
        val gate = SearchConcurrencyGate()
        val release = CompletableDeferred<Unit>()
        val entered = AtomicInteger()

        val holders = (1..2).map {
            launch {
                gate.withPermit("libgen.li") {
                    entered.incrementAndGet()
                    release.await()
                }
            }
        }
        advanceUntilIdle()
        assertEquals(2, entered.get())

        var queuedEntered = false
        val queued = launch {
            gate.withPermit("libgen.li") { queuedEntered = true }
        }
        advanceUntilIdle()
        assertFalse(queuedEntered)

        queued.cancel()
        release.complete(Unit)
        advanceUntilIdle()
        holders.forEach { it.join() }
        assertFalse(queuedEntered)

        val freshJobs = (1..2).map {
            launch {
                gate.withPermit("libgen.li") { entered.incrementAndGet() }
            }
        }
        advanceUntilIdle()
        freshJobs.forEach { it.join() }

        assertEquals(4, entered.get())
    }

    @Test
    fun permitIsReleasedWhenHolderIsCancelled() = runTest {
        val gate = SearchConcurrencyGate()
        val entered = AtomicInteger()

        val cancelledHolder = launch {
            gate.withPermit("libgen.li") {
                entered.incrementAndGet()
                awaitCancellation()
            }
        }
        advanceUntilIdle()
        assertEquals(1, entered.get())

        cancelledHolder.cancel()
        advanceUntilIdle()

        val freshJobs = (1..2).map {
            launch {
                gate.withPermit("libgen.li") { entered.incrementAndGet() }
            }
        }
        advanceUntilIdle()
        freshJobs.forEach { it.join() }

        assertEquals(3, entered.get())
    }

    @Test
    fun blankHostIsRejected() = runTest {
        val gate = SearchConcurrencyGate()

        val empty = runCatching { gate.withPermit("") { Unit } }
        val blanks = runCatching { gate.withPermit("   ") { Unit } }

        assertTrue(empty.exceptionOrNull() is IllegalArgumentException)
        assertTrue(blanks.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun nonPositiveLimitsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            SearchConcurrencyGate(globalConcurrency = 0, perHostConcurrency = 2)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SearchConcurrencyGate(globalConcurrency = 4, perHostConcurrency = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SearchConcurrencyGate(globalConcurrency = -1, perHostConcurrency = -1)
        }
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
