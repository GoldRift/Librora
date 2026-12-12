package com.goldrift.librora.data.sources.mirror

import com.goldrift.librora.core.network.HttpResult
import com.goldrift.librora.core.network.SourceHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class SlumMirrorCatalogue(
    private val client: SourceHttpClient,
    private val parser: SlumMirrorParser,
    private val store: SlumMirrorStore,
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
    private val cacheTtlMillis: Long = CACHE_TTL_MILLIS,
    private val failureThrottleMillis: Long = FAILURE_THROTTLE_MILLIS,
    private val parseDispatcher: CoroutineDispatcher = Dispatchers.IO,
    // Background stale-while-revalidate refreshes. The catalogue is an app-lifetime singleton,
    // so the default scope lives for the process; tests pass their own.
    private val refreshScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    init {
        require(cacheTtlMillis > 0L)
        require(failureThrottleMillis > 0L)
    }

    private val mutex = Mutex()
    private var previous: Map<MirrorService, List<SlumMirror>>? = null

    // Reset from a finally block, which may run cancelled and therefore cannot suspend on the
    // mutex; an atomic flag always resets before the next caller looks.
    private val refreshInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
    private val lastSuccessMillis = mutableMapOf<MirrorService, Long>()
    private val lastFailureMillis = mutableMapOf<MirrorService, Long>()

    suspend fun mirrors(forceRefresh: Boolean = false): List<SlumMirror> = mutex.withLock {
        val now = nowMillis()
        val previous = loadPrevious()
        val due = MirrorService.entries.filter { service ->
            forceRefresh || isDue(service, now)
        }
        if (due.isEmpty()) return@withLock ordered(previous)

        if (!forceRefresh && previous.values.any { it.isNotEmpty() }) {
            // A stale list beats no list: the SLUM rate limit stretches a cold fetch past the
            // search budget, so a caller holding any usable list never waits on the network.
            refreshInBackground(due)
            return@withLock ordered(previous)
        }

        fetchAndMergeLocked(due, previous, now)
    }

    private fun refreshInBackground(due: List<MirrorService>) {
        if (!refreshInFlight.compareAndSet(false, true)) return
        refreshScope.launch {
            try {
                val now = nowMillis()
                val stillDue = mutex.withLock { due.filter { isDue(it, now) } }
                if (stillDue.isNotEmpty()) {
                    // Fetch outside the mutex: a caller arriving mid-refresh must still get the
                    // stale list at once, never queue behind a ten-second SLUM fetch.
                    val fetched = fetchServices(stillDue)
                    mutex.withLock { mergeFetchedLocked(fetched, loadPrevious(), now) }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                // The stale list stays; the failure throttle spaces the next attempt.
            } finally {
                refreshInFlight.set(false)
            }
        }
    }

    private suspend fun fetchAndMergeLocked(
        due: List<MirrorService>,
        previous: Map<MirrorService, List<SlumMirror>>,
        now: Long,
    ): List<SlumMirror> = mergeFetchedLocked(fetchServices(due), previous, now)

    private suspend fun mergeFetchedLocked(
        fetched: Map<MirrorService, List<SlumMirror>>,
        previous: Map<MirrorService, List<SlumMirror>>,
        now: Long,
    ): List<SlumMirror> {
        val merged = previous.toMutableMap()
        var hasFreshData = false
        for ((service, mirrors) in fetched) {
            if (mirrors.isNotEmpty()) {
                merged[service] = mirrors
                lastSuccessMillis[service] = now
                lastFailureMillis.remove(service)
                hasFreshData = true
            } else {
                lastFailureMillis[service] = now
            }
        }

        this.previous = merged
        val result = ordered(merged)
        if (hasFreshData) store.save(result)
        return result
    }

    private fun isDue(service: MirrorService, now: Long): Boolean {
        val failedAt = lastFailureMillis[service]
        if (failedAt != null) return now - failedAt >= failureThrottleMillis
        val succeededAt = lastSuccessMillis[service]
        return succeededAt == null || now - succeededAt >= cacheTtlMillis
    }

    private suspend fun loadPrevious(): Map<MirrorService, List<SlumMirror>> {
        previous?.let { return it }
        val loaded = store.load().groupBy { it.service }
        previous = loaded
        // A list persisted by an earlier process is fresh until the TTL after it was saved;
        // without this every cold start refetched it inside the first search's budget.
        val savedAt = store.savedAtMillis()
        val now = nowMillis()
        if (savedAt in 1..now) {
            loaded.keys.forEach { service -> lastSuccessMillis[service] = savedAt }
        }
        return loaded
    }

    private suspend fun fetchServices(
        services: List<MirrorService>,
    ): Map<MirrorService, List<SlumMirror>> =
        supervisorScope {
            services
                .map { service -> async { service to fetchService(service) } }
                .awaitAll()
                .toMap()
        }

    private suspend fun fetchService(service: MirrorService): List<SlumMirror> =
        try {
            when (val result = client.get(SLUM_BASE_URL + service.slumPage)) {
                is HttpResult.Success -> withContext(parseDispatcher) {
                    parser.parse(service, result.response.body)
                }
                else -> emptyList()
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // One broken page keeps that service's previous mirrors and does not cancel the rest.
            emptyList()
        }

    private fun ordered(byService: Map<MirrorService, List<SlumMirror>>?): List<SlumMirror> =
        byService.orEmpty().values
            .flatten()
            .filter { it.status != SlumStatus.DOWN }
            .sortedWith(
                compareBy<SlumMirror> { it.protection.difficultyRank }
                    .thenBy { it.status.rank }
                    .thenBy(nullsLast()) { it.latencyMs }
                    .thenBy { it.host },
            )

    companion object {
        const val SLUM_BASE_URL = "https://open-slum.org/"
        const val CACHE_TTL_MILLIS = 10 * 60 * 1_000L
        const val FAILURE_THROTTLE_MILLIS = 30 * 1_000L
    }
}
