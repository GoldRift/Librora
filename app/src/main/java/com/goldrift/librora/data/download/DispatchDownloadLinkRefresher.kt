package com.goldrift.librora.data.download

import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.model.DownloadKind

/**
 * Re-resolves an expired link with the refresher its kind names: TorBox jobs through
 * [torbox], HTTP jobs through [http].
 *
 * The dispatcher adds no behaviour of its own. Each refresher still turns the other kind away on
 * its own, so a job asked of the wrong collaborator reports a refusal instead of a link.
 */
class DispatchDownloadLinkRefresher(
    private val torbox: DownloadLinkRefresher,
    private val http: DownloadLinkRefresher,
) : DownloadLinkRefresher {
    override suspend fun refresh(job: DownloadJob): DownloadLinkRefresh =
        when (job.kind) {
            DownloadKind.TORBOX -> torbox.refresh(job)
            DownloadKind.HTTP -> http.refresh(job)
        }
}
