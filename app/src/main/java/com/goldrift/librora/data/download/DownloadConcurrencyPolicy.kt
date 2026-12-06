package com.goldrift.librora.data.download

/** One device download holding a slot. [host] is null when the link's host is not known yet. */
data class DownloadSlot(
    val jobId: String,
    val contentKey: String,
    val host: String?,
)

/**
 * The per-device concurrency rule from ROADMAP 3.7: two downloads at once, one per host, and never
 * two jobs for one content key. It is pure so the Downloads screen, the controller and the service
 * all make the same decision from the same state.
 */
object DownloadConcurrencyPolicy {
    const val MIN_SLOTS = 1
    const val MAX_SLOTS = 3

    /** [limit] is the user's setting in 1..3; null means the candidate may start now. */
    fun refusalFor(
        candidate: DownloadSlot,
        active: List<DownloadSlot>,
        limit: Int,
    ): DownloadRefusal? {
        val others = active.filterNot { it.jobId == candidate.jobId }
        if (others.any { it.contentKey == candidate.contentKey }) {
            return DownloadRefusal.DUPLICATE_CONTENT_KEY
        }
        val host = candidate.host
        if (host != null && others.any { it.host == host }) return DownloadRefusal.HOST_BUSY
        if (others.size >= limit.coerceIn(MIN_SLOTS, MAX_SLOTS)) return DownloadRefusal.NO_SLOT
        return null
    }

    /** The host a link belongs to, which is all the one-per-host rule needs from a signed URL. */
    fun hostOf(url: String): String? =
        runCatching { java.net.URI(url).host?.lowercase(java.util.Locale.ROOT) }.getOrNull()
}
