package com.goldrift.librora.domain.search

import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.SourceItem

/**
 * One step of a streamed search fan-out. [SourceItems] always carries at least one item, and
 * [AllDone] is emitted once and last.
 */
sealed interface SearchEvent {
    data class SourceStarted(val sourceId: SourceId) : SearchEvent

    data class SourceItems(val sourceId: SourceId, val items: List<SourceItem>) : SearchEvent

    data class SourceFailed(val sourceId: SourceId, val reason: SourceFailureReason) : SearchEvent

    data class SourceDone(val sourceId: SourceId) : SearchEvent

    data object AllDone : SearchEvent
}
