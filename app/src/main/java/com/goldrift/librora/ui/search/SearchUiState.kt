package com.goldrift.librora.ui.search

import com.goldrift.librora.core.model.ContentKey
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.download.DownloadRefusal
import com.goldrift.librora.data.sources.SourceItem
import com.goldrift.librora.domain.search.SearchOccurrence
import com.goldrift.librora.domain.search.SearchResult
import com.goldrift.librora.domain.search.SourceSearchStatus
import java.net.URI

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
    val sourceLabels: Map<SourceId, String> = emptyMap(),
    val mediaTypes: Set<MediaType> = emptySet(),
    val results: List<SearchResult> = emptyList(),
    val statuses: Map<SourceId, SourceSearchStatus> = emptyMap(),
    val searching: Boolean = false,
    val page: Int = 0,
    val canLoadMore: Boolean = false,
    val notice: SearchNotice? = null,
    // Results queued this session: their button shows "Added" in place, where the tap happened,
    // instead of a notice pinned to the top of a scrolled list.
    val addedContentKeys: Set<ContentKey> = emptySet(),
    val detail: SearchDetailUiState? = null,
    val einkGrayscaleCovers: Boolean = true,
    val updateBadgeVisible: Boolean = false,
    val recentQueries: List<String> = emptyList(),
)

/**
 * Results narrowed to [selectedSources] for instant show/hide on a source-chip tap: a result stays
 * while a selected source has it, and its first selected occurrence becomes primary, so the badge
 * and Add name a shown source. The caller's full list is untouched, so re-selecting restores hidden
 * results without a new search.
 */
internal fun List<SearchResult>.visibleForSources(selectedSources: Set<SourceId>): List<SearchResult> =
    mapNotNull { result ->
        val occurrences = result.occurrences.filter { it.item.sourceId in selectedSources }
        when {
            occurrences.isEmpty() -> null
            occurrences.size == result.occurrences.size -> result
            else -> SearchResult(
                contentKey = result.contentKey,
                occurrences = occurrences.mapIndexed { index, occurrence ->
                    SearchOccurrence(occurrence.item, isPrimary = index == 0)
                },
            )
        }
    }

/** Manifest name when the view model resolved one, else the literal id (uninstalled/removed source). */
fun Map<SourceId, String>.labelFor(sourceId: SourceId): String = this[sourceId] ?: sourceId.value

sealed interface SearchDetailUiState {
    data class Loading(val result: SearchResult) : SearchDetailUiState

    data class Ready(
        val result: SearchResult,
        val displayedItem: SourceItem,
        val detailsUnavailable: Boolean,
        val storedCoverUri: String?,
        val magnetUri: String?,
    ) : SearchDetailUiState

    data class Unavailable(val contentKey: String) : SearchDetailUiState
}

internal fun sourceItemDetailLine(item: SourceItem): String = listOfNotNull(
    item.format?.name,
    item.year?.toString(),
    item.sizeBytes?.let(::sizeLabel),
).joinToString(separator = " · ")

private fun sizeLabel(bytes: Long): String = when {
    bytes >= MEGABYTE -> "${bytes / MEGABYTE} MB"
    else -> "${bytes / KILOBYTE} KB"
}

private const val KILOBYTE = 1024L
private const val MEGABYTE = 1024L * KILOBYTE

/** Occurrence source URLs that are strict HTTPS, in occurrence order. */
fun httpsSourceUrls(result: SearchResult): List<String> =
    result.occurrences.map { it.item.sourceUrl }.filter { url ->
        val uri = runCatching { URI(url) }.getOrNull()
        uri?.scheme.equals("https", ignoreCase = true) && uri?.host != null
    }

/** A message the screen shows inline until the user dismisses it. */
sealed interface SearchNotice {
    data object NoSource : SearchNotice

    data object AddedRemote : SearchNotice

    data class Magnet(val magnet: String) : SearchNotice

    data object Refused : SearchNotice

    data class NotQueued(val reason: DownloadRefusal) : SearchNotice
}
