package com.goldrift.librora.data.download

import android.app.Notification

/**
 * The foreground notification of the live download service. It is not the control surface: every
 * action it offers also exists on the Downloads screen, so a denied POST_NOTIFICATIONS costs
 * nothing but the visible progress.
 */
interface DownloadForeground {
    /**
     * Enters the foreground with [notification]. False when the platform refused it: a spent
     * dataSync quota or a background start throws ForegroundServiceStartNotAllowedException, and
     * the job then waits for the user to resume it.
     */
    fun start(notification: Notification): Boolean

    fun update(notification: Notification)

    /** Removes the notification and ends the service, because nothing is left to run. */
    fun stop()
}
