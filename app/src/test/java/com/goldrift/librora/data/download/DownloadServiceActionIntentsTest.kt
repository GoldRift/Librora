package com.goldrift.librora.data.download

import android.app.Application
import android.app.PendingIntent
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class DownloadServiceActionIntentsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun pauseAndCancelReachTheServiceForTheirOwnJob() {
        val intents = DownloadServiceActionIntents(context)

        val pause = intents.create(DownloadNotificationAction.PAUSE, "job-1")
        val cancel = intents.create(DownloadNotificationAction.CANCEL, "job-1")
        val otherJob = intents.create(DownloadNotificationAction.PAUSE, "job-2")

        assertNotNull(pause)
        val saved = shadowOf(pause!!).savedIntent
        assertEquals(DownloadService::class.java.name, saved.component?.className)
        assertEquals("com.goldrift.librora.action.PAUSE_DOWNLOAD", saved.action)
        assertEquals("job-1", saved.getStringExtra(DownloadService.EXTRA_JOB_ID))
        assertEquals(
            "com.goldrift.librora.action.CANCEL_DOWNLOAD",
            shadowOf(cancel!!).savedIntent.action,
        )
        assertTrue(shadowOf(pause).isImmutable)
        assertNotEquals(shadowOf(pause).requestCode, shadowOf(cancel).requestCode)
        assertNotEquals(shadowOf(pause).requestCode, shadowOf(otherJob!!).requestCode)
    }

    @Test
    fun theNotificationCarriesBothButtonsFromTheService() {
        val notifications = DownloadNotifications(context, DownloadServiceActionIntents(context))

        val notification = notifications.build(job())

        assertEquals(2, notification.actions.size)
        assertEquals("Pause", notification.actions[0].title.toString())
        assertEquals("Cancel", notification.actions[1].title.toString())
    }

    private fun job(): DownloadJob = DownloadJob(
        id = "job-1",
        assetId = "asset-1",
        kind = DownloadKind.HTTP,
        createdAt = 0L,
        updatedAt = 0L,
        state = DownloadState.DEVICE_DOWNLOADING,
        progress = 0.42f,
        bytesDownloaded = 4_404_019L,
        bytesTotal = 10_485_760L,
    )
}
