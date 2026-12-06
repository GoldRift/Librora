package com.goldrift.librora.data.download

import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.model.DownloadKind

/**
 * Sends a job to the request source its kind names: TorBox jobs to [torbox], HTTP jobs to [http].
 *
 * The dispatcher adds no behaviour of its own. Each source still turns the other kind away with a
 * null request, so a job that is asked of the wrong collaborator yields nothing instead of a
 * plausible-looking link.
 */
class DispatchDownloadRequestSource(
    private val torbox: DownloadRequestSource,
    private val http: DownloadRequestSource,
) : DownloadRequestSource {
    override suspend fun request(job: DownloadJob, size: Long?): DownloadRequest? =
        when (job.kind) {
            DownloadKind.TORBOX -> torbox.request(job, size)
            DownloadKind.HTTP -> http.request(job, size)
        }
}
