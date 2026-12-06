package com.goldrift.librora.data.sources

import com.goldrift.librora.core.network.ChallengeSignal
import java.time.Duration

/**
 * A source outcome is never flattened into an empty list. A challenge stays a challenge so the
 * UI can offer verification instead of claiming that the source found nothing.
 */
sealed interface SourceResult {
    data class Success(
        val items: List<SourceItem>,
        val page: Int,
    ) : SourceResult

    data object Empty : SourceResult

    data class Blocked(val challenge: ChallengeSignal) : SourceResult

    data class RateLimited(val retryAfter: Duration?) : SourceResult

    data class Refused(val reason: String) : SourceResult

    data class Error(val cause: Throwable) : SourceResult

    data class Resolved(val resolution: SourceResolution) : SourceResult
}
