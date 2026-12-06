package com.goldrift.librora.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryPolicyTest {
    @Test
    fun fiveAttemptsAreAllowed() {
        val policy = RetryPolicy()

        assertTrue(policy.canRetry(1))
        assertTrue(policy.canRetry(2))
        assertTrue(policy.canRetry(3))
        assertTrue(policy.canRetry(4))
        assertFalse(policy.canRetry(5))
        assertFalse(policy.canRetry(6))
    }

    @Test
    fun firstBackoffIsHalfToFullOfFiveHundredMilliseconds() {
        assertEquals(250L, RetryPolicy(random = { 0.0 }).backoffDelayMillis(1))
        assertEquals(500L, RetryPolicy(random = { 1.0 }).backoffDelayMillis(1))
    }

    @Test
    fun backoffDoublesPerAttemptWithJitter() {
        assertEquals(500L, RetryPolicy(random = { 0.0 }).backoffDelayMillis(2))
        assertEquals(1000L, RetryPolicy(random = { 1.0 }).backoffDelayMillis(2))
        assertEquals(1000L, RetryPolicy(random = { 0.0 }).backoffDelayMillis(3))
        assertEquals(2000L, RetryPolicy(random = { 1.0 }).backoffDelayMillis(3))
        assertEquals(2000L, RetryPolicy(random = { 0.0 }).backoffDelayMillis(4))
        assertEquals(4000L, RetryPolicy(random = { 1.0 }).backoffDelayMillis(4))
    }

    @Test
    fun backoffIsCappedAtSixtySeconds() {
        assertEquals(30_000L, RetryPolicy(random = { 0.0 }).backoffDelayMillis(10))
        assertEquals(60_000L, RetryPolicy(random = { 1.0 }).backoffDelayMillis(10))
        assertEquals(30_000L, RetryPolicy(random = { 0.0 }).backoffDelayMillis(1_000))
        assertEquals(60_000L, RetryPolicy(random = { 1.0 }).backoffDelayMillis(1_000))
    }

    @Test
    fun jitterStaysInsideTheComputedBounds() {
        val policy = RetryPolicy(random = { 0.42 })

        assertEquals(355L, policy.backoffDelayMillis(1))
        assertEquals(710L, policy.backoffDelayMillis(2))
    }
}
