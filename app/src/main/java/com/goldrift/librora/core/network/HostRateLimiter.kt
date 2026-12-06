package com.goldrift.librora.core.network

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

data class HostRateLimit(
    val permitsPerSecond: Double,
    val burst: Int = DEFAULT_BURST,
) {
    init {
        require(permitsPerSecond > 0.0)
        require(burst >= 1)
    }

    companion object {
        const val DEFAULT_BURST = 2

        val Default = HostRateLimit(permitsPerSecond = 1.0)
        val Slum = HostRateLimit(permitsPerSecond = 0.2)
        val AudiobookBay = HostRateLimit(permitsPerSecond = 0.5)
        val TorBox = HostRateLimit(permitsPerSecond = 1.0)

        fun forHost(host: String): HostRateLimit {
            val normalized = host.lowercase(Locale.ROOT)
            return when {
                normalized.contains("slum") -> Slum
                normalized.contains("audiobookbay") -> AudiobookBay
                normalized.contains("torbox") -> TorBox
                else -> Default
            }
        }
    }
}

class HostRateLimiter(
    private val rateForHost: (String) -> HostRateLimit = { host -> HostRateLimit.forHost(host) },
    private val globalConcurrency: Int = DEFAULT_GLOBAL_CONCURRENCY,
    private val perHostConcurrency: Int = DEFAULT_PER_HOST_CONCURRENCY,
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    init {
        require(globalConcurrency >= 1)
        require(perHostConcurrency >= 1)
    }

    private val globalSemaphore = Semaphore(globalConcurrency)
    private val hosts = ConcurrentHashMap<String, HostState>()

    suspend fun acquire(host: String) {
        val state = stateFor(host)
        state.mutex.withLock {
            while (true) {
                val now = nowMillis()
                val cooldownWait = state.cooldownUntilMillis.get() - now
                if (cooldownWait > 0L) {
                    sleep(cooldownWait)
                    continue
                }

                refill(state, now)
                if (state.tokens >= 1.0) {
                    state.tokens -= 1.0
                    return
                }

                val waitMillis = ceil(
                    (1.0 - state.tokens) / state.rate.permitsPerSecond * MILLIS_PER_SECOND,
                ).toLong().coerceAtLeast(1L)
                sleep(waitMillis)
            }
        }
    }

    suspend fun <T> withPermit(host: String, block: suspend () -> T): T {
        acquire(host)
        return stateFor(host).semaphore.withPermit {
            globalSemaphore.withPermit {
                block()
            }
        }
    }

    fun cooldown(host: String, durationMillis: Long) {
        require(durationMillis >= 0L)
        if (durationMillis == 0L) return

        val state = stateFor(host)
        val until = nowMillis() + durationMillis
        state.cooldownUntilMillis.updateAndGet { existing -> maxOf(existing, until) }
    }

    private fun stateFor(host: String): HostState =
        hosts.computeIfAbsent(host) { key ->
            HostState(
                rate = rateForHost(key),
                startMillis = nowMillis(),
                perHostConcurrency = perHostConcurrency,
            )
        }

    private fun refill(state: HostState, now: Long) {
        val elapsed = now - state.lastRefillMillis
        if (elapsed <= 0L) return
        state.tokens = (state.tokens + elapsed * state.rate.permitsPerSecond / MILLIS_PER_SECOND)
            .coerceAtMost(state.rate.burst.toDouble())
        state.lastRefillMillis = now
    }

    private class HostState(
        val rate: HostRateLimit,
        startMillis: Long,
        perHostConcurrency: Int,
    ) {
        val mutex = Mutex()
        val semaphore = Semaphore(perHostConcurrency)
        val cooldownUntilMillis = AtomicLong(startMillis)
        var tokens = rate.burst.toDouble()
        var lastRefillMillis = startMillis
    }

    companion object {
        const val DEFAULT_GLOBAL_CONCURRENCY = 4
        const val DEFAULT_PER_HOST_CONCURRENCY = 2

        private const val MILLIS_PER_SECOND = 1_000.0
    }
}
