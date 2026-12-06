package com.goldrift.librora.domain.search

import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.SearchFilters
import com.goldrift.librora.data.sources.SourceHealth
import com.goldrift.librora.data.sources.SourceRegistry
import com.goldrift.librora.data.sources.SourceSearchRequest
import com.goldrift.librora.data.sources.SourceStateRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

data class SearchRequest(
    val query: String,
    val filters: SearchFilters = SearchFilters.NONE,
    val refresh: Boolean = false,
) {
    init {
        require(query.isNotBlank()) { "A search query must not be blank" }
    }
}

sealed interface SearchUpdate {
    /** Every result merged so far, in first-seen order. */
    data class Results(val results: List<SearchResult>) : SearchUpdate

    data class SourceStatus(val sourceId: SourceId, val status: SourceSearchStatus) : SearchUpdate

    data object Complete : SearchUpdate
}

/**
 * Turns one [SearchRequest] into streamed updates: a cache hit answers from memory, a miss fans out
 * to the enabled sources and caches the merged outcome once the fan-out finishes. Only a completed
 * search reaches the cache, so a cancelled search stores nothing.
 *
 * [page] pages through every source. [seed] carries the results of an earlier page and pre-loads the
 * merge, so a later page adds to the same content keys. [only] reruns one source, which is the retry
 * a caller offers for a blocked source.
 */
@Singleton
class SearchPipeline @Inject constructor(
    private val registry: SourceRegistry,
    private val orchestrator: SearchOrchestrator,
    private val cache: SearchCache,
    private val sourceStateRepository: SourceStateRepository,
) {
    fun search(
        request: SearchRequest,
        page: Int = 1,
        only: SourceId? = null,
        seed: List<SearchResult> = emptyList(),
    ): Flow<SearchUpdate> = flow {
        require(page >= 1) { "A search page must be at least 1" }

        val sources = effectiveSources(request.filters)
        val sourceIds = sources.map { it.sourceId }
        // The key always names the source set of the request's own filters, so a retry replaces the
        // entry a plain search reads instead of storing a narrower entry beside it.
        val key = SearchCacheKey.of(request.query, request.filters, sourceIds.toSet())

        // A retry or a later page must reach the adapters, so only a plain first page reads the cache.
        val mayReadCache = page == 1 && only == null && seed.isEmpty() && !request.refresh
        val cached = if (mayReadCache) cache.get(key) else null
        if (cached != null) {
            // The entry outlives the statuses of the search that wrote it, so a replay reports no
            // status: a source that was blocked then must not read as Done for the rest of the window.
            emit(SearchUpdate.Results(cached))
            emit(SearchUpdate.Complete)
            return@flow
        }

        val accumulator = SearchResultAccumulator(sourceIds, seed)
        val fanOut = SourceSearchRequest(query = request.query, page = page, filters = request.filters)
        // A retry names its source directly, so it still reaches a source the request's filters exclude.
        val fanOutSources = if (only == null) sourceIds.toSet() else setOf(only)

        orchestrator.search(fanOut, only = fanOutSources).collect { event ->
            when (event) {
                is SearchEvent.SourceItems -> emit(SearchUpdate.Results(accumulator.merge(event.items)))

                is SearchEvent.SourceStarted -> emit(
                    SearchUpdate.SourceStatus(event.sourceId, SourceSearchStatus.Searching),
                )

                is SearchEvent.SourceFailed -> emit(
                    SearchUpdate.SourceStatus(event.sourceId, SourceSearchStatus.Failed(event.reason)),
                )

                is SearchEvent.SourceDegraded -> {
                    // Z-Library records the same state from its own parser, and both writes are
                    // idempotent upserts to the same row.
                    sourceStateRepository.recordError(event.sourceId, EMPTY_PAGE, SourceHealth.DEGRADED)
                    emit(SearchUpdate.SourceStatus(event.sourceId, SourceSearchStatus.Degraded))
                }

                is SearchEvent.SourceDone -> emit(
                    SearchUpdate.SourceStatus(event.sourceId, SourceSearchStatus.Done),
                )

                SearchEvent.AllDone -> Unit
            }
        }

        // A single-source rerun that carries no seed would replace the full-set entry with one
        // source's results, so it stores nothing.
        if (only == null || seed.isNotEmpty()) cache.put(key, accumulator.results())
        emit(SearchUpdate.Complete)
    }

    /** A source filter may only ever narrow the enabled set, never widen it. */
    private suspend fun effectiveSources(filters: SearchFilters) = registry.enabled()
        .filter { filters.sourceIds.isEmpty() || it.sourceId in filters.sourceIds }

    private companion object {
        // No URL and no query text, because this message is persisted.
        const val EMPTY_PAGE = "The source returned an empty search page"
    }
}
