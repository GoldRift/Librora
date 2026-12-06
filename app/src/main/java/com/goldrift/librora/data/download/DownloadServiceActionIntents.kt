package com.goldrift.librora.data.download

import android.app.PendingIntent
import android.content.Context

/**
 * The notification's Pause and Cancel buttons, delivered to the service. Each intent names its job
 * explicitly and carries immutable extras, so a stale tap cannot act on another job.
 */
class DownloadServiceActionIntents(
    private val context: Context,
) : DownloadActionIntents {
    override fun create(action: DownloadNotificationAction, jobId: String): PendingIntent =
        PendingIntent.getService(
            context,
            requestCode(action, jobId),
            DownloadService.intent(context, action.id, jobId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /** One code per job and action, so two buttons never share a slot in the pending-intent queue. */
    private fun requestCode(action: DownloadNotificationAction, jobId: String): Int =
        (action.id + ':' + jobId).hashCode()
}
