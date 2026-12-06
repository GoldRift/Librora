package com.goldrift.librora.domain.search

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

    data object Complete : SearchUpdate
}

/**
 * Turns one [SearchRequest] into streamed updates: a cache hit answers from memory, a miss fans out
 * to the enabled sources and caches the merged outcome once the fan-out finishes. Only a completed
 * search reaches the cache, so a cancelled search stores nothing.
 */
@Singleton
class SearchPipeline @Inject constructor(
    private val registry: SourceRegistry,
    private val orchestrator: SearchOrchestrator,
    private val cache: SearchCache,
    private val sourceStateRepository: SourceStateRepository,
) {
    fun search(request: SearchRequest): Flow<SearchUpdate> = flow {
        val sources = effectiveSources(request.filters)
        val sourceIds = sources.map { it.sourceId }.toSet()
        val key = SearchCacheKey.of(request.query, request.filters, sourceIds)

        val cached = if (request.refresh) null else cache.get(key)
        if (cached != null) {
            emit(SearchUpdate.Results(cached))
            emit(SearchUpdate.Complete)
            return@flow
        }

        val accumulator = SearchResultAccumulator(sources.map { it.sourceId })
        val fanOut = SourceSearchRequest(query = request.query, filters = request.filters)

        orchestrator.search(fanOut, only = sourceIds).collect { event ->
            when (event) {
                is SearchEvent.SourceItems -> emit(SearchUpdate.Results(accumulator.merge(event.items)))

                is SearchEvent.SourceDegraded -> {
                    // Z-Library records the same state from its own parser, and both writes are
                    // idempotent upserts to the same row.
                    sourceStateRepository.recordError(event.sourceId, EMPTY_PAGE, SourceHealth.DEGRADED)
                }

                else -> Unit
            }
        }

        cache.put(key, accumulator.results())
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
