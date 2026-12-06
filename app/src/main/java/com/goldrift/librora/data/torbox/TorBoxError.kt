package com.goldrift.librora.data.torbox

import com.goldrift.librora.core.security.Redactor

/**
 * A failure TorBox itself causes, so callers can recover instead of crashing: a rejected request,
 * an unexpected reply, an HTTP failure, the rate limit or the account's plan and slot limits.
 *
 * Messages never carry the API key, the Authorization header, the requestdl token or a presigned
 * URL, and no cause is chained because a transport failure quotes its request URL.
 */
sealed class TorBoxError(message: String) : Exception(message) {
    /** The envelope said `success: false`; the message is its `detail`, then `error`. */
    class Rejected(message: String) : TorBoxError(message)

    /** The body is not a JSON envelope or lacks a field the reply cannot work without. */
    class Malformed(message: String) : TorBoxError(message)

    /** The envelope carried a `data` value of the wrong type for the call. */
    class WrongPayload(message: String) : TorBoxError(message)

    /** A non-2xx reply, or no reply at all when [status] is [NO_RESPONSE]. */
    class Http(val status: Int, detail: String? = null) : TorBoxError(
        detail ?: if (status == NO_RESPONSE) UNREACHABLE else "HTTP $status",
    )

    /** 429, or a retried 5xx, survived the shared backoff. */
    class RateLimited(val retryAfterMillis: Long?) : TorBoxError("TorBox is rate limiting requests")

    /** 402: the account's plan or download slots cannot take this torrent. */
    class PaymentRequired(detail: String? = null) : TorBoxError(detail ?: "HTTP 402")

    companion object {
        const val NO_RESPONSE = 0

        internal const val UNREACHABLE = "TorBox could not be reached"
    }
}

/** Scrubs a TorBox-supplied message of the key and of any URL before it reaches a log or a screen. */
internal fun redactTorBoxText(text: String, apiKey: String): String {
    val withoutKey = if (apiKey.isBlank()) text else text.replace(apiKey, Redactor.REDACTED)
    return Redactor.redactText(withoutKey)
}
