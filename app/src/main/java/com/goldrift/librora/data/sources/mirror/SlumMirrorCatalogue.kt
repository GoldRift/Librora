package com.goldrift.librora.data.sources.mirror

import com.goldrift.librora.core.network.HttpResult
import com.goldrift.librora.core.network.SourceHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class SlumMirrorCatalogue(
    private val client: SourceHttpClient,
    private val parser: SlumMirrorParser,
    private val store: SlumMirrorStore,
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
    private val cacheTtlMillis: Long = CACHE_TTL_MILLIS,
    private val failureThrottleMillis: Long = FAILURE_THROTTLE_MILLIS,
) {
    init {
        require(cacheTtlMillis > 0L)
        require(failureThrottleMillis > 0L)
    }

    private val mutex = Mutex()
    private var cached: List<SlumMirror>? = null
    private var fetchedAtMillis = 0L
    private var failureThrottleUntilMillis = 0L
    private var previous: Map<MirrorService, List<SlumMirror>>? = null

    suspend fun mirrors(forceRefresh: Boolean = false): List<SlumMirror> = mutex.withLock {
        val now = nowMillis()
        if (!forceRefresh) {
            val current = cached
            if (current != null && now - fetchedAtMillis < cacheTtlMillis) {
                return@withLock current
            }
            if (now < failureThrottleUntilMillis) {
                return@withLock ordered(previous)
            }
        }

        val previous = loadPrevious()
        val fetched = fetchAll()
        val merged = previous.toMutableMap()
        var hasFreshData = false
        for ((service, mirrors) in fetched) {
            if (mirrors.isNotEmpty()) {
                merged[service] = mirrors
                hasFreshData = true
            }
        }

        this.previous = merged
        val result = ordered(merged)
        if (hasFreshData) {
            cached = result
            fetchedAtMillis = now
            failureThrottleUntilMillis = 0L
            store.save(result)
        } else {
            failureThrottleUntilMillis = now + failureThrottleMillis
        }
        result
    }

    private suspend fun loadPrevious(): Map<MirrorService, List<SlumMirror>> {
        previous?.let { return it }
        val loaded = store.load().groupBy { it.service }
        previous = loaded
        return loaded
    }

    private suspend fun fetchAll(): Map<MirrorService, List<SlumMirror>> =
        supervisorScope {
            MirrorService.entries
                .map { service -> async { service to fetchService(service) } }
                .awaitAll()
                .toMap()
        }

    private suspend fun fetchService(service: MirrorService): List<SlumMirror> =
        try {
            when (val result = client.get(SLUM_BASE_URL + service.slumPage)) {
                is HttpResult.Success -> parser.parse(service, result.response.body)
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
