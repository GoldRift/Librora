package com.goldrift.librora.data.download

import com.goldrift.librora.core.database.DownloadJob

/**
 * A fresh signed link for a job. TorBox calls `requestdl` again; a source with an expiring link
 * resolves the book page again. The URL is a secret, so [Refreshed.link] is never logged or
 * persisted by the engine.
 */
fun interface DownloadLinkRefresher {
    suspend fun refresh(job: DownloadJob): DownloadLinkRefresh

    companion object {
        /** For a link that does not expire: a permanent refusal is reported without a refresh. */
        val None: DownloadLinkRefresher = DownloadLinkRefresher {
            DownloadLinkRefresh.Unavailable("The download link stopped working.")
        }
    }
}

sealed interface DownloadLinkRefresh {
    data class Refreshed(
        val link: String,
        /** Headers the fresh link host requires, in-memory only; empty when it needs none. */
        val headers: Map<String, String> = emptyMap(),
    ) : DownloadLinkRefresh

    /** [message] must already be safe to persist; the engine redacts it anyway. */
    data class Unavailable(val message: String) : DownloadLinkRefresh
}
