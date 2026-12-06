package com.goldrift.librora.data.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.graphics.drawable.Icon
import androidx.annotation.DrawableRes
import com.goldrift.librora.R
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.security.Redactor
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * The notification action ids the foreground service delivers. They live here so the service reuses
 * them instead of re-declaring strings.
 */
enum class DownloadNotificationAction(
    val id: String,
    val label: String,
    @get:DrawableRes val iconRes: Int,
) {
    PAUSE("com.goldrift.librora.action.PAUSE_DOWNLOAD", "Pause", android.R.drawable.ic_media_pause),
    CANCEL(
        "com.goldrift.librora.action.CANCEL_DOWNLOAD",
        "Cancel",
        android.R.drawable.ic_menu_close_clear_cancel,
    ),
}

/** Builds the PendingIntent behind one action; null while no component can deliver it yet. */
fun interface DownloadActionIntents {
    fun create(action: DownloadNotificationAction, jobId: String): PendingIntent?
}

/**
 * Everything a download notification says. The same text serves the phone and the e-ink mode: the
 * percentage is a whole number, so there is never a spinner, dots or an indeterminate bar.
 */
data class DownloadNotificationContent(
    val title: String,
    val text: String,
    val percent: Int,
    val percentText: String,
    val bytesText: String,
    val indeterminate: Boolean,
    val actions: List<DownloadNotificationAction>,
) {
    companion object {
        fun of(job: DownloadJob): DownloadNotificationContent {
            val percent = percentOf(job.progress)
            val percentText = "$percent percent"
            val bytesText = bytesText(job.bytesDownloaded, job.bytesTotal)
            val detail = detailOf(job)
            return DownloadNotificationContent(
                title = titleOf(job.state),
                text = listOfNotNull(percentText, bytesText, detail)
                    .filter { it.isNotEmpty() }
                    .joinToString(", "),
                percent = percent,
                percentText = percentText,
                bytesText = bytesText,
                indeterminate = false,
                actions = actionsOf(job.state),
            )
        }

        private fun titleOf(state: DownloadState): String = when (state) {
            DownloadState.QUEUED,
            DownloadState.RESOLVING,
            DownloadState.TORBOX_CREATING,
            DownloadState.READY,
            -> "Waiting to download"

            DownloadState.TORBOX_DOWNLOADING,
            DownloadState.DEVICE_DOWNLOADING,
            DownloadState.VERIFYING,
            -> "Downloading"

            DownloadState.PAUSED -> "Download paused"
            DownloadState.COMPLETE -> "Download finished"
            DownloadState.FAILED -> "Download failed"
            DownloadState.CANCELLED -> "Download cancelled"
        }

        private fun actionsOf(state: DownloadState): List<DownloadNotificationAction> = when (state) {
            DownloadState.COMPLETE, DownloadState.CANCELLED -> emptyList()
            DownloadState.PAUSED, DownloadState.FAILED -> listOf(DownloadNotificationAction.CANCEL)
            else -> listOf(DownloadNotificationAction.PAUSE, DownloadNotificationAction.CANCEL)
        }

        /** A failure message is quoted on the notification, so it is scrubbed on the way in. */
        private fun detailOf(job: DownloadJob): String? {
            if (job.state != DownloadState.FAILED) return null
            return job.errorMessage?.let { Redactor.redactText(it).trim() }?.takeIf { it.isNotEmpty() }
        }

        private fun percentOf(progress: Float?): Int =
            ((progress ?: 0f).coerceIn(0f, 1f) * PERCENT_SCALE).roundToInt().coerceIn(0, 100)

        private fun bytesText(downloaded: Long?, total: Long?): String {
            if (downloaded == null) return ""
            val of = if (total != null && total > 0L) " of ${formatBytes(total)}" else ""
            return "${formatBytes(downloaded)}$of"
        }

        internal fun formatBytes(bytes: Long): String {
            if (bytes < KIB) return "$bytes B"
            var value = bytes.toDouble() / KIB
            var unit = 0
            while (value >= KIB && unit < UNITS.lastIndex) {
                value /= KIB
                unit++
            }
            return String.format(Locale.ROOT, "%.1f %s", value, UNITS[unit])
        }

        private const val PERCENT_SCALE = 100f
        private const val KIB = 1024.0
        private val UNITS = listOf("KB", "MB", "GB", "TB")
    }
}

/**
 * One notification per active job. Everything here is best effort: a denied POST_NOTIFICATIONS, a
 * missing channel or a provider that refuses an intent must never fail a download action, because
 * the Downloads screen is the primary control surface.
 */
@Singleton
class DownloadNotifications @Inject constructor(
    @ApplicationContext private val context: Context,
    private val actionIntents: DownloadActionIntents,
) {
    private val manager: NotificationManager? =
        context.getSystemService(NotificationManager::class.java)

    /** Low importance: progress is read at a glance and never makes a sound. */
    fun ensureChannel() {
        val manager = manager ?: return
        runCatching {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.download_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = context.getString(R.string.download_channel_description)
                    setShowBadge(false)
                },
            )
        }
    }

    fun update(job: DownloadJob, eink: Boolean = false) {
        if (job.state == DownloadState.COMPLETE || job.state == DownloadState.CANCELLED) {
            cancel(job.id)
        } else {
            post(job, eink)
        }
    }

    fun post(job: DownloadJob, eink: Boolean = false) {
        val manager = manager ?: return
        if (!notificationsAllowed(manager)) return
        ensureChannel()
        val notification = runCatching { build(job, eink) }.getOrNull() ?: return
        runCatching { manager.notify(job.id.hashCode(), notification) }
    }

    fun cancel(jobId: String) {
        runCatching { manager?.cancel(jobId.hashCode()) }
    }

    /** A determinate bar on a phone; on e-ink the same text alone, so nothing animates. */
    fun build(job: DownloadJob, eink: Boolean = false): Notification {
        val content = DownloadNotificationContent.of(job)
        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setOnlyAlertOnce(true)
            .setOngoing(job.state !in FINISHED_STATES)
            .setCategory(Notification.CATEGORY_PROGRESS)
        if (!eink) {
            builder.setProgress(PERCENT_MAX, content.percent, content.indeterminate)
        }
        content.actions.forEach { action ->
            val pending = actionIntents.create(action, job.id) ?: return@forEach
            builder.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(context, action.iconRes),
                    action.label,
                    pending,
                ).build(),
            )
        }
        return builder.build()
    }

    private fun notificationsAllowed(manager: NotificationManager): Boolean =
        runCatching { manager.areNotificationsEnabled() }.getOrDefault(false)

    companion object {
        const val CHANNEL_ID = "downloads"

        private const val PERCENT_MAX = 100

        private val FINISHED_STATES = setOf(DownloadState.COMPLETE, DownloadState.CANCELLED)
    }
}
