package com.goldrift.librora.core.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HostRateLimiterTest {
    @Test
    fun defaultHostAllowsBurstOfTwoThenWaitsOneSecond() = runTest {
        val limiter = limiter()

        limiter.withPermit("example.com") {}
        assertEquals(0L, testScheduler.currentTime)
        limiter.withPermit("example.com") {}
        assertEquals(0L, testScheduler.currentTime)
        limiter.withPermit("example.com") {}
        assertEquals(1_000L, testScheduler.currentTime)
    }

    @Test
    fun slumAllowsTwoThenWaitsFiveSeconds() = runTest {
        val limiter = limiter()

        limiter.withPermit("open-slum.org") {}
        limiter.withPermit("open-slum.org") {}
        assertEquals(0L, testScheduler.currentTime)
        limiter.withPermit("open-slum.org") {}
        assertEquals(5_000L, testScheduler.currentTime)
    }

    @Test
    fun audiobookBayAllowsTwoThenWaitsTwoSeconds() = runTest {
        val limiter = limiter()

        limiter.withPermit("audiobookbay.lu") {}
        limiter.withPermit("audiobookbay.lu") {}
        assertEquals(0L, testScheduler.currentTime)
        limiter.withPermit("audiobookbay.lu") {}
        assertEquals(2_000L, testScheduler.currentTime)
    }

    @Test
    fun torboxAllowsTwoThenWaitsOneSecond() = runTest {
        val limiter = limiter()

        limiter.withPermit("api.torbox.app") {}
        limiter.withPermit("api.torbox.app") {}
        assertEquals(0L, testScheduler.currentTime)
        limiter.withPermit("api.torbox.app") {}
        assertEquals(1_000L, testScheduler.currentTime)
    }

    @Test
    fun bucketsAreIndependentPerHost() = runTest {
        val limiter = limiter()

        limiter.withPermit("example.com") {}
        limiter.withPermit("example.com") {}
        limiter.withPermit("other.example.com") {}

        assertEquals(0L, testScheduler.currentTime)
    }

    @Test
    fun cooldownDelaysTheNextRequest() = runTest {
        val limiter = limiter()

        limiter.cooldown("example.com", 60_000L)
        limiter.withPermit("example.com") {}

        assertEquals(60_000L, testScheduler.currentTime)
    }

    @Test
    fun perHostConcurrencyIsTwo() = runTest {
        val limiter = limiter()
        val release = CompletableDeferred<Unit>()
        var active = 0
        var maxActive = 0

        val jobs = (1..3).map {
            launch {
                limiter.withPermit("example.com") {
                    active += 1
                    maxActive = maxOf(maxActive, active)
                    release.await()
                    active -= 1
                }
            }
        }
        advanceUntilIdle()

        assertEquals(2, maxActive)
        release.complete(Unit)
        advanceUntilIdle()
        jobs.forEach { it.join() }
        assertEquals(2, maxActive)
    }

    @Test
    fun globalConcurrencyIsFour() = runTest {
        val limiter = limiter()
        val release = CompletableDeferred<Unit>()
        var active = 0
        var maxActive = 0

        val jobs = (1..5).map { index ->
            launch {
                limiter.withPermit("host$index.example.com") {
                    active += 1
                    maxActive = maxOf(maxActive, active)
                    release.await()
                    active -= 1
                }
            }
        }
        advanceUntilIdle()

        assertEquals(4, maxActive)
        release.complete(Unit)
        advanceUntilIdle()
        jobs.forEach { it.join() }
        assertEquals(4, maxActive)
    }

    private fun kotlinx.coroutines.test.TestScope.limiter() = HostRateLimiter(
        nowMillis = { testScheduler.currentTime },
        sleep = { delay(it) },
    )
}
