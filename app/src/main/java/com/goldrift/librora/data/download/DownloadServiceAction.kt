package com.goldrift.librora.data.download

/**
 * What a start intent asks the download service to do. Pause and cancel reuse the notification
 * action ids, so one tapped button and one Downloads-screen button reach the same code.
 */
sealed interface DownloadServiceAction {
    /** Starts the queue; with a [jobId], that paused job is resumed first. */
    data class Start(val jobId: String? = null) : DownloadServiceAction

    data class Pause(val jobId: String) : DownloadServiceAction

    data class Cancel(val jobId: String) : DownloadServiceAction

    /** A failed job keeps its `.part`, so retry only puts it back in the queue. */
    data class Retry(val jobId: String) : DownloadServiceAction

    companion object {
        const val ACTION_START = "com.goldrift.librora.action.START_DOWNLOAD"
        const val ACTION_RETRY = "com.goldrift.librora.action.RETRY_DOWNLOAD"

        /** Null for an unknown action or a missing job id: the service refuses the intent. */
        fun from(action: String?, jobId: String?): DownloadServiceAction? {
            val id = jobId?.takeIf { it.isNotBlank() }
            return when (action) {
                ACTION_START -> Start(id)
                DownloadNotificationAction.PAUSE.id -> id?.let(::Pause)
                DownloadNotificationAction.CANCEL.id -> id?.let(::Cancel)
                ACTION_RETRY -> id?.let(::Retry)
                else -> null
            }
        }
    }
}
