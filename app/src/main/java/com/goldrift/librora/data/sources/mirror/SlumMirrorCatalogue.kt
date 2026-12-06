package com.goldrift.librora.data.sources.mirror

import com.goldrift.librora.core.network.HttpResult
import com.goldrift.librora.core.network.SourceHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
) {
    init {
        require(cacheTtlMillis > 0L)
        require(failureThrottleMillis > 0L)
    }

    private val mutex = Mutex()
    private var previous: Map<MirrorService, List<SlumMirror>>? = null
    private val lastSuccessMillis = mutableMapOf<MirrorService, Long>()
    private val lastFailureMillis = mutableMapOf<MirrorService, Long>()

    suspend fun mirrors(forceRefresh: Boolean = false): List<SlumMirror> = mutex.withLock {
        val now = nowMillis()
        val previous = loadPrevious()
        val due = MirrorService.entries.filter { service ->
            forceRefresh || isDue(service, now)
        }
        if (due.isEmpty()) return@withLock ordered(previous)

        val fetched = fetchServices(due)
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
        result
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
