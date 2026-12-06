package com.goldrift.librora.core.network

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

enum class ResponseAction {
    SUCCESS,
    CHALLENGE,
    COOLDOWN,
    RETRY,
    EXHAUSTED,
    PERMANENT,
}

data class ResponseDecision(
    val action: ResponseAction,
    val status: Int,
    val challenge: ChallengeSignal? = null,
    val retryAfterMillis: Long? = null,
    val hostCooldownMillis: Long? = null,
    val retryDelayMillis: Long? = null,
)

class ResponseClassifier(
    private val retryPolicy: RetryPolicy = RetryPolicy(),
    private val challengeDetector: ChallengeDetector = ChallengeDetector(),
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) {
    fun classify(
        status: Int,
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        attempt: Int = 1,
    ): ResponseDecision {
        challengeDetector.detect(status, headers, body)?.let { challenge ->
            return ResponseDecision(
                action = ResponseAction.CHALLENGE,
                status = status,
                challenge = challenge,
            )
        }

        if (status in 200..299) {
            return ResponseDecision(action = ResponseAction.SUCCESS, status = status)
        }

        val retryAfter = parseRetryAfter(header(headers, "retry-after"), nowMillis())
        if (retryAfter != null) {
            if (!isRetryable(status)) {
                return ResponseDecision(
                    action = ResponseAction.PERMANENT,
                    status = status,
                    hostCooldownMillis = retryAfter,
                )
            }
            return ResponseDecision(
                action = if (retryPolicy.canRetry(attempt)) ResponseAction.COOLDOWN else ResponseAction.EXHAUSTED,
                status = status,
                retryAfterMillis = retryAfter,
                hostCooldownMillis = retryAfter,
            )
        }
        if (!isRetryable(status)) {
            return ResponseDecision(action = ResponseAction.PERMANENT, status = status)
        }

        val hostCooldown = if (status == 429) NO_RETRY_AFTER_COOLDOWN_MILLIS else null
        if (!retryPolicy.canRetry(attempt)) {
            return ResponseDecision(
                action = ResponseAction.EXHAUSTED,
                status = status,
                hostCooldownMillis = hostCooldown,
            )
        }
        return ResponseDecision(
            action = ResponseAction.RETRY,
            status = status,
            hostCooldownMillis = hostCooldown,
            retryDelayMillis = retryPolicy.backoffDelayMillis(attempt),
        )
    }

    /** A transport failure has no status. It shares the response budget and jittered backoff. */
    fun classifyTransportFailure(attempt: Int): ResponseDecision =
        if (retryPolicy.canRetry(attempt)) {
            ResponseDecision(
                action = ResponseAction.RETRY,
                status = TRANSPORT_FAILURE_STATUS,
                retryDelayMillis = retryPolicy.backoffDelayMillis(attempt),
            )
        } else {
            ResponseDecision(
                action = ResponseAction.EXHAUSTED,
                status = TRANSPORT_FAILURE_STATUS,
            )
        }

    private fun isRetryable(status: Int): Boolean = status == 429 || status in 500..599

    private fun parseRetryAfter(value: String?, nowMillis: Long): Long? {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.isEmpty()) return null

        val seconds = trimmed.toLongOrNull()
        if (seconds != null) {
            if (seconds < 0) return null
            return seconds.coerceAtMost(Long.MAX_VALUE / 1_000L) * 1_000L
        }

        return try {
            val instant = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
            (instant.toEpochMilli() - nowMillis).coerceAtLeast(0L)
        } catch (_: DateTimeParseException) {
            null
        }
    }

    private fun header(headers: Map<String, String>, name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    private companion object {
        const val NO_RETRY_AFTER_COOLDOWN_MILLIS = 60_000L
        const val TRANSPORT_FAILURE_STATUS = 0
    }
}
