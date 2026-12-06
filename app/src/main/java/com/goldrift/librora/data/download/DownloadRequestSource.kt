package com.goldrift.librora.data.download

import com.goldrift.librora.core.database.DownloadJob

/**
 * The request a job needs when its run starts: the link, the library file name and, when the source
 * knows it, the size it promised. A presigned link lives about three hours, so it is resolved here
 * and never persisted.
 *
 * [size] is what the caller already knows, such as a TorBox file-list entry. A null result means
 * nothing can serve the job yet: it stays queued and nothing fails.
 */
fun interface DownloadRequestSource {
    suspend fun request(job: DownloadJob, size: Long?): DownloadRequest?
}
