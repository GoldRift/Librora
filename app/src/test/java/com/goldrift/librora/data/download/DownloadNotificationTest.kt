package com.goldrift.librora.data.download

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.data.torbox.TorBoxApiResult
import com.goldrift.librora.data.torbox.TorBoxTransport
import com.goldrift.librora.data.torbox.TORBOX_KEY
import com.goldrift.librora.data.torbox.BOOK_HASH
import com.goldrift.librora.data.torbox.failureEnvelope
import com.goldrift.librora.data.torbox.torBoxClient
import com.goldrift.librora.data.torbox.torBoxResponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class DownloadNotificationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager: NotificationManager = context.getSystemService(NotificationManager::class.java)

    @Before
    fun allowNotifications() {
        shadowOf(manager).setNotificationsEnabled(true)
        manager.cancelAll()
    }

    @Test
    fun wholePercentagesNeverBecomeASpinner() {
        assertEquals("0 percent", DownloadNotificationContent.of(job(progress = 0f)).percentText)
        assertEquals("42 percent", DownloadNotificationContent.of(job(progress = 0.42f)).percentText)
        assertEquals("99 percent", DownloadNotificationContent.of(job(progress = 0.99f)).percentText)
        assertEquals("100 percent", DownloadNotificationContent.of(job(progress = 1f)).percentText)

        assertEquals(42, DownloadNotificationContent.of(job(progress = 0.42f)).percent)
        assertFalse(DownloadNotificationContent.of(job(progress = null)).indeterminate)
    }

    @Test
    fun theTextNamesTheBytesAndCarriesPauseAndCancel() {
        val content = DownloadNotificationContent.of(job(progress = 0.42f))

        assertEquals("Downloading", content.title)
        assertEquals("4.2 MB of 10.0 MB", content.bytesText)
        assertEquals("42 percent, 4.2 MB of 10.0 MB", content.text)
        assertEquals(
            listOf(DownloadNotificationAction.PAUSE, DownloadNotificationAction.CANCEL),
            content.actions,
        )
        assertEquals("Pause", content.actions.first().label)
        assertEquals("Cancel", content.actions.last().label)
        assertEquals(
            "com.goldrift.librora.action.PAUSE_DOWNLOAD",
            DownloadNotificationAction.PAUSE.id,
        )
        assertEquals(
            "com.goldrift.librora.action.CANCEL_DOWNLOAD",
            DownloadNotificationAction.CANCEL.id,
        )
    }

    @Test
    fun einkShowsTheSameTextWithoutAProgressBar() {
        val notifications = notifications()
        val job = job(progress = 0.42f)

        val phone = notifications.build(job, eink = false)
        val eink = notifications.build(job, eink = true)

        assertEquals("42 percent, 4.2 MB of 10.0 MB", phone.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals("42 percent, 4.2 MB of 10.0 MB", eink.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals("Downloading", eink.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals(42, phone.extras.getInt(Notification.EXTRA_PROGRESS))
        assertFalse(phone.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE))
        assertFalse(eink.extras.containsKey(Notification.EXTRA_PROGRESS))
    }

    @Test
    fun aDeniedNotificationPermissionPostsNothingAndThrowsNothing() {
        shadowOf(manager).setNotificationsEnabled(false)

        notifications().update(job(progress = 0.42f))
        notifications().cancel("job-1")

        assertEquals(0, shadowOf(manager).allNotifications.size)
    }

    @Test
    fun postingPutsOneNotificationOnTheLowImportanceDownloadChannel() {
        notifications().post(job(progress = 0.42f))

        val posted = shadowOf(manager).allNotifications.single()
        assertEquals(DownloadNotifications.CHANNEL_ID, posted.channelId)
        val channel = manager.getNotificationChannel(DownloadNotifications.CHANNEL_ID)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
    }

    @Test
    fun aPresignedLinkInAFailureMessageIsRedactedOnTheNotification() {
        val content = DownloadNotificationContent.of(
            job(
                state = DownloadState.FAILED,
                errorMessage =
                    "Failed at https://store-4f2.torbox.app/9b1c/requestdl?token=tbx_SECRET123&expires=1",
            ),
        )

        assertEquals(
            "42 percent, 4.2 MB of 10.0 MB, Failed at " +
                "https://store-4f2.torbox.app/9b1c/requestdl?token=[redacted]&expires=[redacted]",
            content.text,
        )
        assertFalse(content.text.contains("tbx_SECRET123"))
    }

    @Test
    fun theTorBoxKeyNeverReachesAStoredMessageOrTheNotification() = runBlocking {
        val transport = TorBoxTransport { request ->
            torBoxResponse(request, failureEnvelope("invalid key $TORBOX_KEY"))
        }
        val refused = torBoxClient(transport).findByHash(BOOK_HASH) as TorBoxApiResult.Refused

        assertFalse(refused.message.contains(TORBOX_KEY))
        val content = DownloadNotificationContent.of(job(state = DownloadState.FAILED, errorMessage = refused.message))
        assertFalse(content.text.contains(TORBOX_KEY))
        assertTrue(content.text.contains("[redacted]"))
    }

    private fun notifications(): DownloadNotifications =
        DownloadNotifications(context, DownloadActionIntents { _, _ -> null })

    private fun job(
        state: DownloadState = DownloadState.DEVICE_DOWNLOADING,
        progress: Float? = 0.42f,
        errorMessage: String? = null,
    ): DownloadJob = DownloadJob(
        id = "job-1",
        assetId = "asset-1",
        kind = DownloadKind.HTTP,
        createdAt = 0L,
        updatedAt = 0L,
        state = state,
        progress = progress,
        bytesDownloaded = 4_404_019L,
        bytesTotal = 10_485_760L,
        errorMessage = errorMessage,
    )
}
