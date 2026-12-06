package com.goldrift.librora.data.download

import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.data.torbox.TorBoxApiResult
import com.goldrift.librora.data.torbox.TorBoxClient

/**
 * Re-resolves an expired TorBox link with a second `requestdl` call. The reply is a presigned URL,
 * so it goes straight to the engine and is never logged or persisted.
 */
class TorBoxDownloadLinkRefresher(
    private val client: TorBoxClient,
) : DownloadLinkRefresher {
    override suspend fun refresh(job: DownloadJob): DownloadLinkRefresh {
        val torrentId = job.torboxTorrentId
            ?: return DownloadLinkRefresh.Unavailable(NO_TORRENT_MESSAGE)
        return when (val result = client.requestDownloadLink(torrentId, job.torboxFileId)) {
            is TorBoxApiResult.Ok -> DownloadLinkRefresh.Refreshed(result.value.url)
            is TorBoxApiResult.RateLimited ->
                DownloadLinkRefresh.Unavailable("TorBox is rate limiting requests. Try again later.")

            TorBoxApiResult.PaymentRequired ->
                DownloadLinkRefresh.Unavailable(
                    "TorBox needs a bigger plan or a free download slot for this book.",
                )

            is TorBoxApiResult.Refused -> DownloadLinkRefresh.Unavailable(result.message)
            is TorBoxApiResult.Queued -> DownloadLinkRefresh.Unavailable(NO_TORRENT_MESSAGE)
        }
    }

    private companion object {
        const val NO_TORRENT_MESSAGE = "TorBox no longer tracks this download."
    }
}
