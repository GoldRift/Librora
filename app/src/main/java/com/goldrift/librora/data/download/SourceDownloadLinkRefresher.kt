package com.goldrift.librora.data.download

import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.model.DownloadKind

/**
 * Re-resolves an expired HTTP link by reading its source page again, through the same
 * [SourceDownloadResolver] the request source uses, so the asset, primary occurrence and adapter
 * lookup happen in one place and an adapter's reason never reaches `DownloadJob.errorMessage`.
 *
 * There is no counter here: [DownloadEngine] owns the per-run refresh cap.
 */
class SourceDownloadLinkRefresher internal constructor(
    private val resolver: SourceDownloadResolver,
) : DownloadLinkRefresher {
    override suspend fun refresh(job: DownloadJob): DownloadLinkRefresh {
        // The dispatcher routes by kind, so this only guards a job asked of the wrong refresher.
        if (job.kind != DownloadKind.HTTP) return DownloadLinkRefresh.Unavailable(NOT_HTTP_MESSAGE)
        return when (val resolution = resolver.resolve(job)) {
            is SourceDownloadResolution.Resolved ->
                DownloadLinkRefresh.Refreshed(resolution.download.url, resolution.download.headers)

            // A torrent has no expiring HTTP link to refresh.
            is SourceDownloadResolution.Torrent ->
                DownloadLinkRefresh.Unavailable(SourceDownloadResolver.UNEXPECTED_MESSAGE)

            is SourceDownloadResolution.Unavailable ->
                DownloadLinkRefresh.Unavailable(resolution.message)
        }
    }

    private companion object {
        const val NOT_HTTP_MESSAGE = "This download does not come from a source page."
    }
}
