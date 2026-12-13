package com.goldrift.librora.domain.search

import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.SourceAdapter
import com.goldrift.librora.data.sources.SourceRegistry
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.sources.SourceSearchRequest
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Fans a search out to every enabled source and streams each event as it arrives, so a fast source
 * shows its page without waiting for the slowest one.
 */
@Singleton
class SearchOrchestrator(
    private val registry: SourceRegistry,
    private val concurrencyGate: SearchConcurrencyGate,
    private val hostResolver: SearchHostResolver,
    // Production passes Dispatchers.IO via SearchModule so parsing and PoW solving stay off Main;
    // unit tests keep EmptyCoroutineContext so runTest virtual time controls the 10-second timeout.
    private val workContext: CoroutineContext = EmptyCoroutineContext,
) {
    fun search(
        request: SourceSearchRequest,
        only: Set<SourceId>? = null,
    ): Flow<SearchEvent> = channelFlow {
        // Enabled sources are read inside the flow so nothing runs before collection starts, and
        // `only` narrows that list, so a disabled source stays unqueried even when it is listed.
        supervisorScope {
            registry.enabled()
                .filter { only == null || it.sourceId in only }
                .forEach { adapter ->
                    launch { searchOne(adapter, request) }
                }
        }
        send(SearchEvent.AllDone)
    }

    private suspend fun ProducerScope<SearchEvent>.searchOne(
        adapter: SourceAdapter,
        request: SourceSearchRequest,
    ) {
        val sourceId = adapter.sourceId
        send(SearchEvent.SourceStarted(sourceId))

        // The adapter only sees the dimensions it declares, so it can never be credited with a
        // filter it does not map.
        val requestForAdapter = request.copy(filters = request.filters.only(adapter.searchFilterDimensions))

        val result = try {
            // The gate wait counts against the ten-second budget, so a source queued behind busy
            // peers can time out without its adapter being called.
            withTimeoutOrNull(SOURCE_TIMEOUT_MILLIS) {
                concurrencyGate.withPermit(hostResolver.hostOf(adapter)) {
                    if (workContext == EmptyCoroutineContext) {
                        adapter.search(requestForAdapter)
                    } else {
                        withContext(workContext) { adapter.search(requestForAdapter) }
                    }
                }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Throwable) {
            send(SearchEvent.SourceFailed(sourceId, SourceFailureReason.Error(failure)))
            return
        }

        if (result == null) {
            send(SearchEvent.SourceFailed(sourceId, SourceFailureReason.Timeout))
            return
        }

        when (result) {
            is SourceResult.Success -> {
                // Degraded is decided before any filtering, so a filter can never fake a silent source.
                if (result.items.isEmpty()) send(SearchEvent.SourceDegraded(sourceId))
                val remaining = request.filters.except(adapter.searchFilterDimensions)
                val items = result.items.filter(remaining::matches)
                if (items.isNotEmpty()) {
                    send(SearchEvent.SourceItems(sourceId, items))
                }
                send(SearchEvent.SourceDone(sourceId))
            }

            SourceResult.Empty -> send(SearchEvent.SourceDone(sourceId))

            is SourceResult.Blocked ->
                send(SearchEvent.SourceFailed(sourceId, SourceFailureReason.Blocked(result.challenge)))

            is SourceResult.RateLimited ->
                send(SearchEvent.SourceFailed(sourceId, SourceFailureReason.RateLimited(result.retryAfter)))

            is SourceResult.Refused ->
                send(SearchEvent.SourceFailed(sourceId, SourceFailureReason.Refused(result.reason)))

            is SourceResult.Error ->
                send(SearchEvent.SourceFailed(sourceId, SourceFailureReason.Error(result.cause)))

            is SourceResult.Resolved -> send(
                SearchEvent.SourceFailed(
                    sourceId,
                    SourceFailureReason.Error(
                        IllegalStateException("${sourceId.value} resolved a download during a search"),
                    ),
                ),
            )
        }
    }

    private companion object {
        // ROADMAP section 3.5: a source that has not answered in ten seconds has failed.
        const val SOURCE_TIMEOUT_MILLIS = 10_000L
    }
}
