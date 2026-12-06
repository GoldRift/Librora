package com.goldrift.librora.domain.search

import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.SearchFilters
import java.util.Locale

/**
 * Identifies one cacheable search. [of] trims and lowercases the query for the key only; the query
 * an adapter receives stays as the user typed it.
 */
data class SearchCacheKey(
    val query: String,
    val filters: SearchFilters,
    val sources: Set<SourceId>,
) {
    companion object {
        fun of(query: String, filters: SearchFilters, sources: Set<SourceId>): SearchCacheKey =
            SearchCacheKey(query.trim().lowercase(Locale.ROOT), filters, sources)
    }
}
