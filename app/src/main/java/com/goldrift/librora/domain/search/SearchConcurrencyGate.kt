package com.goldrift.librora.domain.search

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Caps how many adapter calls a search fan-out runs at once: [globalConcurrency] in total and
 * [perHostConcurrency] for one source host. Not reentrant. A block that calls [withPermit] for the
 * same host while holding a permit deadlocks behind its own limit.
 */
class SearchConcurrencyGate(
    private val globalConcurrency: Int = DEFAULT_GLOBAL_CONCURRENCY,
    private val perHostConcurrency: Int = DEFAULT_PER_HOST_CONCURRENCY,
) {
    init {
        require(globalConcurrency >= 1) { "globalConcurrency must be at least 1" }
        require(perHostConcurrency >= 1) { "perHostConcurrency must be at least 1" }
    }

    private val globalSemaphore = Semaphore(globalConcurrency)
    private val hostSemaphores = ConcurrentHashMap<String, Semaphore>()

    // Separate from HostRateLimiter on purpose: this gate caps adapter calls per source host, while
    // HostRateLimiter owns the per-request token buckets and stays unchanged.
    suspend fun <T> withPermit(host: String, block: suspend () -> T): T {
        require(host.isNotBlank()) { "host must not be blank" }
        val hostSemaphore = hostSemaphores.computeIfAbsent(host.lowercase(Locale.ROOT)) { Semaphore(perHostConcurrency) }

        // Per-host permit first, then the global one: a caller queued behind a busy host never holds
        // a global slot, so other hosts keep running while it waits.
        return hostSemaphore.withPermit {
            globalSemaphore.withPermit {
                block()
            }
        }
    }

    companion object {
        // ROADMAP sections 3.5 and 3.14: global concurrency 4, per-host concurrency 2.
        const val DEFAULT_GLOBAL_CONCURRENCY = 4
        const val DEFAULT_PER_HOST_CONCURRENCY = 2
    }
}
