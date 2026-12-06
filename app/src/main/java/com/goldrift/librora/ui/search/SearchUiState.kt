package com.goldrift.librora.ui.search

import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.download.DownloadRefusal
import com.goldrift.librora.domain.search.SearchResult
import com.goldrift.librora.domain.search.SourceSearchStatus

/**
 * Everything the search screen shows, with no Android type in it. [selectedSources] starts as every
 * source the registry holds, so a full chip row means "all sources" and one tap removes a source.
 * [mediaTypes] is empty until the user narrows it, and empty means no constraint.
 *
 * [page] is 0 until a search completes, so the screen can tell "nothing searched yet" from "searched
 * and found nothing".
 */
data class SearchUiState(
    val query: String = "",
    val availableSources: List<SourceId> = emptyList(),
    val selectedSources: Set<SourceId> = emptySet(),
    val mediaTypes: Set<MediaType> = emptySet(),
    val results: List<SearchResult> = emptyList(),
    val statuses: Map<SourceId, SourceSearchStatus> = emptyMap(),
    val searching: Boolean = false,
    val page: Int = 0,
    val canLoadMore: Boolean = false,
    val notice: SearchNotice? = null,
)

/** A message the screen shows inline until the user dismisses it. */
sealed interface SearchNotice {
    data object Added : SearchNotice

    data object NoSource : SearchNotice

    data object AddedRemote : SearchNotice

    data class Magnet(val magnet: String) : SearchNotice

    data object Refused : SearchNotice

    data class NotQueued(val reason: DownloadRefusal) : SearchNotice
}
