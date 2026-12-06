package com.goldrift.librora.data.torbox

import com.goldrift.librora.core.security.Redactor
import java.util.Locale

data class TorBoxFile(
    val id: Long,
    val name: String,
    val size: Long,
)

data class TorBoxTorrent(
    val id: Long,
    val infoHash: String,
    val name: String,
    val state: String,
    val downloadFinished: Boolean,
    val cached: Boolean,
    val progress: Float,
    val size: Long,
    val files: List<TorBoxFile> = emptyList(),
) {
    /** The files can be linked now, whether it just finished or came from TorBox's cache. */
    val done: Boolean
        get() = downloadFinished || cached

    /** A failed torrent holds a slot and is never reused; delete it before a fresh add. */
    val failed: Boolean
        get() = isFailedTorrentState(state)
}

/** The states that mean a torrent is dead. A cached state string has to be read the same way. */
internal fun isFailedTorrentState(state: String): Boolean =
    state.lowercase(Locale.ROOT).let { it.startsWith("error") || it.startsWith("stalled") }

/**
 * A createtorrent reply. [queuedId] with no [torrentId] means the account is at its concurrent
 * download limit and TorBox will start the torrent later, so it is a queued add, not a failure.
 */
data class TorBoxCreateResult(
    val torrentId: Long?,
    val infoHash: String,
    val queuedId: Long? = null,
    val currentActiveDownloads: Int? = null,
    val activeLimit: Int? = null,
) {
    val queued: Boolean
        get() = torrentId == null && queuedId != null
}

/** A presigned download URL. The URL is a secret, so [toString] never prints it. */
data class TorBoxDownloadLink(val url: String) {
    override fun toString(): String = "TorBoxDownloadLink(${Redactor.REDACTED})"
}
