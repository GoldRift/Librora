package com.goldrift.librora.domain.search

/**
 * What one source did during a search. A caller shows this per row, so a blocked source can offer a
 * retry while its siblings keep their own status.
 */
sealed interface SourceSearchStatus {
    data object Searching : SourceSearchStatus

    data object Degraded : SourceSearchStatus

    data object Done : SourceSearchStatus

    data class Failed(val reason: SourceFailureReason) : SourceSearchStatus
}
