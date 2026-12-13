package com.goldrift.librora.domain.search

import java.time.Clock
import java.time.Duration
import java.time.Instant
import javax.inject.Singleton

/** The clear-cache action Settings needs, separable so its ViewModel tests can count calls. */
fun interface ClearSearchCache {
    fun clearSearchCache()
}

/**
 * In-memory cache for one search request. The injected [clock] is the only time source, so expiry
 * is provable on the JVM without waiting. An entry expires at exactly [ttl], not after it.
 */
@Singleton
class SearchCache(
    private val clock: Clock,
    private val ttl: Duration = Duration.ofMinutes(10),
    private val maxEntries: Int = 20,
) {
    init {
        require(ttl.isPositive) { "ttl must be positive" }
        require(maxEntries >= 1) { "maxEntries must be at least 1" }
    }

    // Access order, so the eldest entry is the least recently used one and a read refreshes it.
    private val entries = LinkedHashMap<SearchCacheKey, Entry>(maxEntries, LOAD_FACTOR, true)

    val size: Int
        get() = synchronized(entries) { entries.size }

    fun get(key: SearchCacheKey): List<SearchResult>? = synchronized(entries) {
        pruneExpired()
        entries[key]?.results
    }

    fun put(key: SearchCacheKey, results: List<SearchResult>) {
        synchronized(entries) {
            pruneExpired()
            // Assigning an existing key replaces its value without adding an entry.
            entries[key] = Entry(results.toList(), clock.instant())
            while (entries.size > maxEntries) {
                val eldest = entries.entries.iterator()
                eldest.next()
                eldest.remove()
            }
        }
    }

    fun clear() {
        synchronized(entries) { entries.clear() }
    }

    private fun pruneExpired() {
        val now = clock.instant()
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val storedAt = iterator.next().value.storedAt
            if (!now.isBefore(storedAt.plus(ttl))) iterator.remove()
        }
    }

    private class Entry(val results: List<SearchResult>, val storedAt: Instant)

    private companion object {
        const val LOAD_FACTOR = 0.75f
    }
}
