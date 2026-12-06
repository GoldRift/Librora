package com.goldrift.librora.core.network

import kotlin.math.pow
import kotlin.random.Random

class RetryPolicy(
    val maxAttempts: Int = DEFAULT_MAX_ATTEMPTS,
    val baseDelayMillis: Long = DEFAULT_BASE_DELAY_MILLIS,
    val maxDelayMillis: Long = DEFAULT_MAX_DELAY_MILLIS,
    private val random: () -> Double = { Random.nextDouble() },
) {
    init {
        require(maxAttempts >= 1)
        require(baseDelayMillis > 0)
        require(maxDelayMillis >= baseDelayMillis)
    }

    fun canRetry(attempt: Int): Boolean = attempt < maxAttempts

    fun backoffDelayMillis(attempt: Int): Long {
        require(attempt >= 1)
        val exponential = baseDelayMillis.toDouble() * 2.0.pow((attempt - 1).toDouble())
        val capped = exponential.coerceAtMost(maxDelayMillis.toDouble()).toLong()
        // Equal jitter: half the capped delay plus a random share of the other half.
        val floor = capped / 2
        val jitter = random().coerceIn(0.0, 1.0) * (capped - floor)
        return floor + jitter.toLong()
    }

    companion object {
        const val DEFAULT_MAX_ATTEMPTS = 5
        const val DEFAULT_BASE_DELAY_MILLIS = 500L
        const val DEFAULT_MAX_DELAY_MILLIS = 60_000L
    }
}
