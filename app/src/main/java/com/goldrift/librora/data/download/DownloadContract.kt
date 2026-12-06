package com.goldrift.librora.data.download

import com.goldrift.librora.core.database.DownloadJob

/**
 * One device download. [link] is a signed URL and stays a secret: the engine never logs or
 * persists it and replaces it through a [DownloadLinkRefresher] when it expires.
 *
 * [fileName] comes from [com.goldrift.librora.core.model.LibraryFilename.create]. The engine only
 * validates it, so a library name is never invented at the download layer.
 */
data class DownloadRequest(
    val jobId: String,
    val link: String,
    val fileName: String,
    val expectedSize: Long? = null,
    val expectedSha256: String? = null,
    val wifiOnly: Boolean = false,
)

enum class DownloadRefusal {
    JOB_NOT_FOUND,
    ASSET_NOT_FOUND,
    ALREADY_RUNNING,
}

sealed interface DownloadOutcome {
    /** The library already held this content key, so the job finished without a network call. */
    data class Linked(val job: DownloadJob) : DownloadOutcome

    data class Completed(val job: DownloadJob) : DownloadOutcome

    data class Paused(val job: DownloadJob) : DownloadOutcome

    data class Cancelled(val job: DownloadJob) : DownloadOutcome

    /** A [retryable] failure kept the `.part` and recorded a `nextAttemptAt`. */
    data class Failed(val job: DownloadJob, val retryable: Boolean) : DownloadOutcome

    data class Refused(val reason: DownloadRefusal) : DownloadOutcome
}
