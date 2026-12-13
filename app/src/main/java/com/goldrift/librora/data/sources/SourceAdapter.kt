package com.goldrift.librora.data.sources

import com.goldrift.librora.core.model.SourceId

data class SourceSearchRequest(
    val query: String,
    val page: Int = 1,
    val filters: SearchFilters = SearchFilters.NONE,
) {
    init {
        require(query.isNotBlank()) { "A source search query must not be blank" }
        require(page >= 1) { "A source search page must be at least 1" }
    }
}

/**
 * The one contract every source implements. Capabilities describe what the adapter declares;
 * the resolution methods carry the typed outcome of a download or torrent lookup. Every failure
 * stays in the existing [SourceResult] taxonomy, so search and resolution callers handle Blocked,
 * RateLimited, Refused and Error the same way.
 */
interface SourceAdapter {
    val sourceId: SourceId
    val capabilities: Set<SourceCapability>

    /**
     * The filter dimensions this adapter maps onto its own search parameters. A dimension it does
     * not declare is stripped from its request and applied to its items client-side instead.
     */
    val searchFilterDimensions: Set<FilterDimension> get() = emptySet()

    fun supports(capability: SourceCapability): Boolean = capability in capabilities

    suspend fun search(request: SourceSearchRequest): SourceResult

    /**
     * Fetches the detail document for [item] and returns one canonical [SourceItem].
     *
     * The item is the handle because only its page URL identifies a fetchable detail document: an
     * ABB info hash or a LibGen MD5 alone is not a URL. Adapters that cannot re-fetch a detail page
     * refuse instead of inventing metadata.
     */
    suspend fun detail(item: SourceItem): SourceResult

    /**
     * Resolves [target] to a direct file URL. The URL is a download handle, never a file download;
     * the caller owns fetching and persistence. Failures use the [SourceResult] taxonomy and
     * adapters that do not support this refuse.
     */
    suspend fun resolveDownload(target: SourceResolutionTarget): SourceResult =
        SourceResult.Refused("${sourceId.value} does not resolve downloads")

    /**
     * Resolves [target] to an info hash and a magnet URI. The caller builds the torrent with TorBox.
     * Failures use the [SourceResult] taxonomy and adapters that do not support this refuse.
     */
    suspend fun resolveTorrent(target: SourceResolutionTarget): SourceResult =
        SourceResult.Refused("${sourceId.value} does not resolve torrents")
}
