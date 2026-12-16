package com.goldrift.librora.data.download

import com.goldrift.librora.core.database.DownloadJob

/**
 * One device download. [link] is a signed URL and stays a secret: the engine never logs or
 * persists it and replaces it through a [DownloadLinkRefresher] when it expires.
 *
 * [fileName] comes from [com.goldrift.librora.core.model.LibraryFilename.forDownload]. The engine
 * only validates it, so a file name is never invented at the download layer.
 */
data class DownloadRequest(
    val jobId: String,
    val link: String,
    val fileName: String,
    val expectedSize: Long? = null,
    val expectedSha256: String? = null,
    val wifiOnly: Boolean = false,
    /** Headers the link host requires (e.g. a solved challenge cookie). In-memory only. */
    val headers: Map<String, String> = emptyMap(),
)

enum class DownloadRefusal {
    JOB_NOT_FOUND,
    ASSET_NOT_FOUND,
    ALREADY_RUNNING,

    /** The library already holds this content key, so a second job would write the same file. */
    DUPLICATE_CONTENT_KEY,

    /** One download per source: the device is already taking a file from it. */
    SOURCE_BUSY,

    /** One download per host: the device is already taking a file from it. */
    HOST_BUSY,

    /** Every device download slot the user allows is in use. */
    NO_SLOT,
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
