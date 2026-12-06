package com.goldrift.librora.data.sources

import com.goldrift.librora.core.model.SourceId

data class SourceSearchRequest(
    val query: String,
    val page: Int = 1,
) {
    init {
        require(query.isNotBlank()) { "A source search query must not be blank" }
        require(page >= 1) { "A source search page must be at least 1" }
    }
}

/**
 * The one contract every source implements. Download, torrent and challenge resolution are
 * declared as capabilities here; their APIs arrive with the adapters that support them.
 */
interface SourceAdapter {
    val sourceId: SourceId
    val capabilities: Set<SourceCapability>

    fun supports(capability: SourceCapability): Boolean = capability in capabilities

    suspend fun search(request: SourceSearchRequest): SourceResult

    suspend fun detail(sourceRef: String): SourceResult
}
