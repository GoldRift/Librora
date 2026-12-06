package com.goldrift.librora.domain.search

import com.goldrift.librora.core.network.ChallengeSignal
import java.time.Duration

/**
 * Why a source produced no search page. A challenge stays a challenge so the UI can offer
 * verification instead of claiming that the source found nothing.
 */
sealed interface SourceFailureReason {
    data class Blocked(val challenge: ChallengeSignal) : SourceFailureReason

    data class RateLimited(val retryAfter: Duration?) : SourceFailureReason

    data class Refused(val reason: String) : SourceFailureReason

    data class Error(val cause: Throwable) : SourceFailureReason

    data object Timeout : SourceFailureReason
}
