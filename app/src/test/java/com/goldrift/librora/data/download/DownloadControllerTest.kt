package com.goldrift.librora.data.download

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.data.settings.LibroraSettings
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class DownloadControllerTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var database: LibroraDatabase
    private lateinit var files: FileSystemDownloadFiles
    private lateinit var settings: LibroraSettings
    private lateinit var notifications: DownloadNotifications
    private lateinit var manager: NotificationManager
    private lateinit var settingsScope: CoroutineScope

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, LibroraDatabase::class.java).build()
        files = FileSystemDownloadFiles(temporaryFolder.newFolder("parts"))
        settingsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        settings = LibroraSettings(
            PreferenceDataStoreFactory.create(
                scope = settingsScope,
                produceFile = { File(temporaryFolder.root, "settings.preferences_pb") },
            ),
        )
        manager = context.getSystemService(NotificationManager::class.java)
        notifications = DownloadNotifications(context, DownloadActionIntents { _, _ -> null })
    }

    @After
    fun tearDown() {
        database.close()
        settingsScope.cancel()
        runBlocking { settingsScope.coroutineContext.job.join() }
    }

    @Test
    fun pauseAndResumeKeepTheOffsetWithNotificationsDenied() = runBlocking {
        shadowOf(manager).setNotificationsEnabled(false)
        seedQueueAsset(database)
        seedQueueJob(
            database,
            state = DownloadState.DEVICE_DOWNLOADING,
            resumeByte = 12L,
            bytesDownloaded = 12L,
        )

        val paused = controller().pause(QUEUE_JOB_ID)
        assertEquals(DownloadState.PAUSED, paused?.state)
        assertEquals(12L, job().resumeByte)
        assertEquals(DownloadState.PAUSED, job().state)

        val resumed = controller().resume(QUEUE_JOB_ID)
        assertEquals(DownloadState.QUEUED, resumed?.state)
        assertEquals(12L, job().resumeByte)
        assertEquals(DownloadState.QUEUED, job().state)

        assertTrue(shadowOf(manager).allNotifications.isEmpty())
    }

    @Test
    fun cancelDropsThePartFileAndPersistsTheChoice() = runBlocking {
        seedQueueAsset(database)
        seedQueueJob(database, state = DownloadState.DEVICE_DOWNLOADING, resumeByte = 12L)
        files.partFile(QUEUE_JOB_ID).writeBytes(BOOK_BYTES)

        val cancelled = controller().cancel(QUEUE_JOB_ID)

        assertEquals(DownloadState.CANCELLED, cancelled?.state)
        assertEquals(DownloadState.CANCELLED, job().state)
        assertNull(job().resumeByte)
        assertFalse(files.partFile(QUEUE_JOB_ID).exists())
    }

    @Test
    fun retryRequeuesAFailedJobAndClearsTheMessageWithNotificationsDenied() = runBlocking {
        shadowOf(manager).setNotificationsEnabled(false)
        seedQueueAsset(database)
        seedQueueJob(
            database,
            state = DownloadState.FAILED,
            errorCode = "DOWNLOAD_NETWORK",
            errorMessage = "The download kept failing. Try again.",
            nextAttemptAt = NOW + 5_000L,
        )

        val retried = controller().retry(QUEUE_JOB_ID)

        assertEquals(DownloadState.QUEUED, retried?.state)
        assertEquals(DownloadState.QUEUED, job().state)
        assertNull(job().errorCode)
        assertNull(job().errorMessage)
        assertNull(job().nextAttemptAt)
        assertTrue(shadowOf(manager).allNotifications.isEmpty())
    }

    @Test
    fun aStartQueuesOneJobAndRefusesASecondForTheSameContentKey() = runBlocking {
        seedQueueAsset(database)
        val controller = controller()

        val first = controller.start(DownloadStart(QUEUE_ASSET_ID, host = "libgen.is"))
        val second = controller.start(DownloadStart(QUEUE_ASSET_ID, host = "annas-archive.org"))

        assertTrue(first is DownloadStartResult.Queued)
        assertEquals(
            DownloadRefusal.DUPLICATE_CONTENT_KEY,
            (second as DownloadStartResult.Refused).reason,
        )
        val queued = database.downloadJobDao().getAll().single()
        assertEquals(1, database.downloadJobDao().getAll().size)
        assertEquals(DownloadState.QUEUED, queued.state)
    }

    @Test
    fun startsQueuePastTheDeviceSlotLimitInsteadOfRefusing() = runBlocking {
        seedQueueAsset(database, assetId = "asset-a", contentKey = "EBOOK:MD5:$BOOK_MD5")
        seedQueueAsset(database, assetId = "asset-b", contentKey = "EBOOK:MD5:11111111111111111111111111111111")
        seedQueueAsset(database, assetId = "asset-c", contentKey = "EBOOK:MD5:22222222222222222222222222222222")
        settings.setDownloadConcurrency(1)
        val controller = controller()

        assertTrue(controller.start(DownloadStart("asset-a", host = "libgen.is")) is DownloadStartResult.Queued)
        assertTrue(controller.start(DownloadStart("asset-b", host = "libgen.rs")) is DownloadStartResult.Queued)
        assertTrue(controller.start(DownloadStart("asset-c", host = "libgen.rs")) is DownloadStartResult.Queued)

        val queued = database.downloadJobDao().getAll()
        assertEquals(3, queued.size)
        assertTrue(queued.all { it.state == DownloadState.QUEUED })
    }

    @Test
    fun aControllerUpdateKeepsTheProgressBarOffAnEinkDevice() = runBlocking {
        shadowOf(manager).setNotificationsEnabled(true)
        seedQueueAsset(database)
        seedQueueJob(
            database,
            state = DownloadState.DEVICE_DOWNLOADING,
            bytesDownloaded = 4_404_019L,
            progress = 0.42f,
            bytesTotal = 10_485_760L,
        )
        settings.setEinkEnabled(true)

        controller().pause(QUEUE_JOB_ID)

        val posted = shadowOf(manager).allNotifications.single()
        assertEquals(
            "Download paused",
            posted.extras.getCharSequence(Notification.EXTRA_TITLE).toString(),
        )
        assertEquals(
            "42 percent, 4.2 MB of 10.0 MB",
            posted.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
        )
        assertFalse(posted.extras.containsKey(Notification.EXTRA_PROGRESS))
    }

    @Test
    fun aControllerUpdateKeepsTheProgressBarOnAPhone() = runBlocking {
        shadowOf(manager).setNotificationsEnabled(true)
        seedQueueAsset(database)
        seedQueueJob(
            database,
            state = DownloadState.DEVICE_DOWNLOADING,
            bytesDownloaded = 4_404_019L,
            progress = 0.42f,
            bytesTotal = 10_485_760L,
        )
        settings.setEinkEnabled(false)

        controller().pause(QUEUE_JOB_ID)

        val posted = shadowOf(manager).allNotifications.single()
        assertEquals(42, posted.extras.getInt(Notification.EXTRA_PROGRESS))
        assertFalse(posted.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE))
    }

    @Test
    fun clearFinishedDeletesOnlyCompleteAndCancelledJobs() = runBlocking {
        seedQueueAsset(database, assetId = "asset-complete", contentKey = "EBOOK:MD5:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
        seedQueueAsset(database, assetId = "asset-cancelled", contentKey = "EBOOK:MD5:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb")
        seedQueueAsset(database, assetId = "asset-failed", contentKey = "EBOOK:MD5:cccccccccccccccccccccccccccccccc")
        seedQueueAsset(database, assetId = "asset-paused", contentKey = "EBOOK:MD5:dddddddddddddddddddddddddddddddd")
        seedQueueJob(database, jobId = "job-complete", assetId = "asset-complete", state = DownloadState.COMPLETE)
        seedQueueJob(database, jobId = "job-cancelled", assetId = "asset-cancelled", state = DownloadState.CANCELLED)
        val failedJob = seedQueueJob(database, jobId = "job-failed", assetId = "asset-failed", state = DownloadState.FAILED)
        val pausedJob = seedQueueJob(database, jobId = "job-paused", assetId = "asset-paused", state = DownloadState.PAUSED)
        files.partFile("job-complete").writeBytes(BOOK_BYTES)
        val controller = controller()
        controller.occupy(DownloadSlot("job-complete", "EBOOK:MD5:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "libgen.is"))

        controller.clearFinished()

        assertNull(database.downloadJobDao().getById("job-complete"))
        assertNull(database.downloadJobDao().getById("job-cancelled"))
        assertEquals(failedJob, database.downloadJobDao().getById("job-failed"))
        assertEquals(pausedJob, database.downloadJobDao().getById("job-paused"))
        assertEquals(4, database.assetDao().getAll().size)
        assertTrue(files.partFile("job-complete").exists())
        assertTrue(controller.activeSlots().none { it.jobId == "job-complete" })
    }

    private fun controller(): DownloadController = DownloadController(
        database = database,
        settings = settings,
        engine = DownloadEngine(
            database = database,
            transport = FakeDownloadTransport { error("this test starts nothing") },
            files = files,
            writer = FakeDocumentWriter(),
            refresher = DownloadLinkRefresher.None,
            freeSpace = FreeSpaceProbe { 1_000_000L },
            network = NetworkPolicy { true },
            now = { NOW },
        ),
        files = files,
        notifications = notifications,
        now = { NOW },
    )

    private suspend fun job() = database.downloadJobDao().getById(QUEUE_JOB_ID)!!
}
