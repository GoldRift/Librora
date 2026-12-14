package com.goldrift.librora.data.download

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.AssetSource
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.HttpRequest
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.torbox.TorBoxJobManager
import com.goldrift.librora.data.torbox.BOOK_HASH
import com.goldrift.librora.data.torbox.TorBoxServer
import com.goldrift.librora.data.torbox.fileJson
import com.goldrift.librora.data.torbox.filesJson
import com.goldrift.librora.data.torbox.torBoxClient
import com.goldrift.librora.data.torbox.torrentArray
import com.goldrift.librora.data.torbox.torrentJson
import com.goldrift.librora.domain.library.AssetMergeRepository
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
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
class DownloadServiceRunnerTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var database: LibroraDatabase
    private lateinit var files: FileSystemDownloadFiles
    private lateinit var settings: LibroraSettings
    private lateinit var settingsScope: CoroutineScope
    private lateinit var notifications: DownloadNotifications
    private lateinit var manager: NotificationManager
    private lateinit var controller: DownloadController
    private lateinit var foreground: RecordingForeground

    private val sleeps = CopyOnWriteArrayList<Long>()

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
        shadowOf(manager).setNotificationsEnabled(true)
        manager.cancelAll()
        notifications = DownloadNotifications(context, DownloadActionIntents { _, _ -> null })
        controller = DownloadController(
            database = database,
            settings = settings,
            engine = DownloadEngine(
                database = database,
                transport = object : DownloadTransport {
                    override suspend fun open(request: HttpRequest): DownloadStreamResponse =
                        error("the controller never streams")
                },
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
        foreground = RecordingForeground()
    }

    @After
    fun tearDown() {
        database.close()
        settingsScope.cancel()
        runBlocking { settingsScope.coroutineContext.job.join() }
    }

    @Test
    fun aStartShowsTheJobsPercentOnTheForegroundAndRunsIt() = runBlocking {
        seedDeviceJob(
            jobId = "job-1",
            hash = BOOK_MD5,
            host = "download.test",
            progress = 0.42f,
            bytesDownloaded = 4_404_019L,
            bytesTotal = 10_485_760L,
        )
        val transport = ServiceTransport { streamResponse(status = 200) }
        val runner = runner(transport) { job, _ -> requestFor(job) }
        runner.attach(foreground)

        runner.handle(DownloadServiceAction.Start())

        val shown = foreground.started.single()
        assertEquals(
            "Waiting to download",
            shown.extras.getCharSequence(Notification.EXTRA_TITLE).toString(),
        )
        assertEquals(
            "42 percent, 4.2 MB of 10.0 MB",
            shown.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
        )
        assertEquals(DownloadState.COMPLETE, job("job-1").state)
        assertEquals(1, foreground.stops)
        assertFalse(files.partFile("job-1").exists())
    }

    @Test
    fun aSecondStartForTheSameJobStartsOneRun() = runBlocking {
        seedDeviceJob(jobId = "job-1", hash = BOOK_MD5, host = "download.test")
        val transport = ServiceTransport { streamResponse(status = 200) }
        transport.hold(LINK_OF_JOB_1)
        val runner = runner(transport) { job, _ -> requestFor(job) }
        runner.attach(foreground)

        val first = launch { runner.handle(DownloadServiceAction.Start()) }
        val arrival = withTimeout(5_000) { transport.arrivals.receive() }
        assertEquals(LINK_OF_JOB_1, arrival.url)
        val second = launch { runner.handle(DownloadServiceAction.Start()) }
        transport.release(arrival.url)
        first.join()
        second.join()

        assertEquals(1, transport.requests.size)
        assertEquals(1, foreground.started.size)
        assertEquals(DownloadState.COMPLETE, job("job-1").state)
    }

    @Test
    fun twoJobsOnDifferentHostsRunAtOnceAndAThirdWaits() = runBlocking {
        settings.setDownloadConcurrency(2)
        seedDeviceJob(jobId = "job-a", hash = hash(1), host = A_HOST)
        seedDeviceJob(jobId = "job-b", hash = hash(2), host = B_HOST)
        seedDeviceJob(jobId = "job-c", hash = hash(3), host = C_HOST)
        val transport = ServiceTransport { streamResponse(status = 200) }
        listOf(LINK_A, LINK_B, LINK_C).forEach { transport.hold(it) }
        val runner = runner(transport) { job, _ -> requestFor(job) }
        runner.attach(foreground)

        val drain = launch { runner.handle(DownloadServiceAction.Start()) }
        val first = withTimeout(5_000) { transport.arrivals.receive() }
        val second = withTimeout(5_000) { transport.arrivals.receive() }

        assertEquals(setOf(LINK_A, LINK_B), setOf(first.url, second.url))
        assertNull(withTimeoutOrNull(200) { transport.arrivals.receive() })

        transport.release(first.url)
        transport.release(second.url)
        val third = withTimeout(5_000) { transport.arrivals.receive() }
        assertEquals(LINK_C, third.url)
        transport.release(third.url)
        drain.join()

        assertEquals(3, transport.requests.size)
    }

    @Test
    fun twoJobsOnOneHostDoNotRunTogether() = runBlocking {
        settings.setDownloadConcurrency(2)
        seedDeviceJob(jobId = "job-a", hash = hash(1), host = A_HOST)
        seedDeviceJob(jobId = "job-b", hash = hash(2), host = A_HOST)
        val transport = ServiceTransport { streamResponse(status = 200) }
        listOf(LINK_A, LINK_B).forEach { transport.hold(it) }
        val runner = runner(transport) { job, _ -> requestFor(job) }
        runner.attach(foreground)

        val drain = launch { runner.handle(DownloadServiceAction.Start()) }
        val first = withTimeout(5_000) { transport.arrivals.receive() }
        assertEquals(LINK_A, first.url)
        assertNull(withTimeoutOrNull(200) { transport.arrivals.receive() })

        transport.release(LINK_A)
        val second = withTimeout(5_000) { transport.arrivals.receive() }
        assertEquals(LINK_B, second.url)
        transport.release(LINK_B)
        drain.join()

        assertEquals(2, transport.requests.size)
    }

    @Test
    fun twoJobsFromOneSourceOnDifferentHostsDoNotRunTogether() = runBlocking {
        settings.setDownloadConcurrency(2)
        seedDeviceJob(jobId = "job-a", hash = hash(1), host = A_HOST, sourceId = SourceId.LIBGEN)
        seedDeviceJob(jobId = "job-b", hash = hash(2), host = B_HOST, sourceId = SourceId.LIBGEN)
        val transport = ServiceTransport { streamResponse(status = 200) }
        listOf(LINK_A, LINK_B).forEach { transport.hold(it) }
        val runner = runner(transport) { job, _ -> requestFor(job) }
        runner.attach(foreground)

        val drain = launch { runner.handle(DownloadServiceAction.Start()) }
        val first = withTimeout(5_000) { transport.arrivals.receive() }
        assertEquals(LINK_A, first.url)
        assertNull(withTimeoutOrNull(200) { transport.arrivals.receive() })

        transport.release(LINK_A)
        val second = withTimeout(5_000) { transport.arrivals.receive() }
        assertEquals(LINK_B, second.url)
        transport.release(LINK_B)
        drain.join()

        assertEquals(2, transport.requests.size)
        assertEquals(DownloadState.COMPLETE, job("job-a").state)
        assertEquals(DownloadState.COMPLETE, job("job-b").state)
    }

    @Test
    fun theTimeoutKeepsTheOffsetAndALaterResumeContinues() = runBlocking {
        seedDeviceJob(jobId = "job-1", hash = BOOK_MD5, host = "download.test")
        val body = BlockingBody(BOOK_BYTES, blockAfter = 12)
        val transport = ServiceTransport { request ->
            if (request.headers["Range"] == null) {
                streamResponse(
                    status = 200,
                    headers = mapOf("Content-Length" to BOOK_BYTES.size.toString()),
                    body = body,
                )
            } else {
                streamResponse(
                    status = 206,
                    headers = mapOf("Content-Length" to (BOOK_BYTES.size - 12).toString()),
                    body = BOOK_BYTES.copyOfRange(12, BOOK_BYTES.size).inputStream(),
                )
            }
        }
        val runner = runner(transport) { job, _ -> requestFor(job) }
        runner.attach(foreground)

        val drain = launch { runner.handle(DownloadServiceAction.Start()) }
        awaitJob("job-1") { (it.bytesDownloaded ?: 0L) == 12L }

        runner.timeout()

        assertEquals(DownloadState.PAUSED, job("job-1").state)
        assertEquals(12L, job("job-1").resumeByte)
        assertEquals(12L, files.partFile("job-1").length())
        assertEquals(1, foreground.stops)
        body.release()
        drain.join()

        runner.handle(DownloadServiceAction.Start("job-1"))

        assertEquals("bytes=12-", transport.requests.last().headers["Range"])
        assertEquals(DownloadState.COMPLETE, job("job-1").state)
        assertFalse(files.partFile("job-1").exists())
    }

    @Test
    fun aSpentQuotaParksTheJobForALaterResume() = runBlocking {
        seedDeviceJob(
            jobId = "job-1",
            hash = BOOK_MD5,
            host = "download.test",
            bytesDownloaded = 12L,
            resumeByte = 12L,
        )
        foreground.refuse = true
        val transport = ServiceTransport { streamResponse(status = 200) }
        val runner = runner(transport) { job, _ -> requestFor(job) }
        runner.attach(foreground)

        runner.handle(DownloadServiceAction.Start())

        assertEquals(1, foreground.started.size)
        assertEquals(DownloadState.PAUSED, job("job-1").state)
        assertEquals(12L, job("job-1").resumeByte)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun aPauseActsOnItsOwnJobOnly() = runBlocking {
        seedDeviceJob(jobId = "job-a", hash = hash(1), host = A_HOST)
        seedDeviceJob(jobId = "job-b", hash = hash(2), host = B_HOST)
        val transport = ServiceTransport { streamResponse(status = 200) }
        listOf(LINK_A, LINK_B).forEach { transport.hold(it) }
        val runner = runner(transport) { job, _ -> requestFor(job) }
        runner.attach(foreground)

        val drain = launch { runner.handle(DownloadServiceAction.Start()) }
        withTimeout(5_000) { transport.arrivals.receive() }
        withTimeout(5_000) { transport.arrivals.receive() }

        runner.handle(DownloadServiceAction.Pause("job-a"))

        assertEquals(DownloadState.PAUSED, job("job-a").state)
        assertEquals(DownloadState.DEVICE_DOWNLOADING, job("job-b").state)
        transport.release(LINK_A)
        transport.release(LINK_B)
        drain.join()
    }

    @Test
    fun aCancelDropsTheJobAndItsPart() = runBlocking {
        seedDeviceJob(jobId = "job-a", hash = hash(1), host = A_HOST)
        seedDeviceJob(jobId = "job-b", hash = hash(2), host = B_HOST)
        val transport = ServiceTransport { streamResponse(status = 200) }
        listOf(LINK_A, LINK_B).forEach { transport.hold(it) }
        val runner = runner(transport) { job, _ -> requestFor(job) }
        runner.attach(foreground)

        val drain = launch { runner.handle(DownloadServiceAction.Start()) }
        withTimeout(5_000) { transport.arrivals.receive() }
        withTimeout(5_000) { transport.arrivals.receive() }

        runner.handle(DownloadServiceAction.Cancel("job-a"))

        assertEquals(DownloadState.CANCELLED, job("job-a").state)
        assertFalse(files.partFile("job-a").exists())
        assertEquals(DownloadState.DEVICE_DOWNLOADING, job("job-b").state)
        transport.release(LINK_A)
        transport.release(LINK_B)
        drain.join()
    }

    @Test
    fun aRetryQueuesOnlyTheFailedJobItNames() = runBlocking {
        seedDeviceJob(jobId = "job-a", hash = hash(1), host = A_HOST, state = DownloadState.FAILED)
        seedDeviceJob(jobId = "job-b", hash = hash(2), host = B_HOST, state = DownloadState.FAILED)
        val transport = ServiceTransport { streamResponse(status = 200) }
        val runner = runner(transport) { job, _ -> requestFor(job) }
        runner.attach(foreground)

        runner.handle(DownloadServiceAction.Retry("job-a"))

        assertEquals(DownloadState.COMPLETE, job("job-a").state)
        assertEquals(DownloadState.FAILED, job("job-b").state)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun aDeniedNotificationPermissionStillStartsAndCancels() = runBlocking {
        shadowOf(manager).setNotificationsEnabled(false)
        seedDeviceJob(jobId = "job-a", hash = hash(1), host = A_HOST)
        seedDeviceJob(jobId = "job-b", hash = hash(2), host = B_HOST)
        val transport = ServiceTransport { streamResponse(status = 200) }
        listOf(LINK_A, LINK_B).forEach { transport.hold(it) }
        val runner = runner(transport) { job, _ -> requestFor(job) }
        runner.attach(foreground)

        val drain = launch { runner.handle(DownloadServiceAction.Start()) }
        withTimeout(5_000) { transport.arrivals.receive() }
        withTimeout(5_000) { transport.arrivals.receive() }
        assertTrue(shadowOf(manager).allNotifications.isEmpty())

        runner.handle(DownloadServiceAction.Cancel("job-b"))
        assertEquals(DownloadState.CANCELLED, job("job-b").state)

        transport.release(LINK_A)
        transport.release(LINK_B)
        drain.join()
        assertEquals(DownloadState.COMPLETE, job("job-a").state)
        assertTrue(shadowOf(manager).allNotifications.isEmpty())
    }

    @Test
    fun aTorrentIsPolledOnTheBackoffScheduleThenHandedToTheDevicePath() = runBlocking {
        seedTorBoxAsset(database)
        seedTorBoxJob(database, state = DownloadState.TORBOX_DOWNLOADING)
        val server = TorBoxServer(torrents = downloadingTorrents())
        val transport = ServiceTransport {
            streamResponse(
                status = 200,
                headers = mapOf("Content-Length" to AUDIO_SIZE.toString()),
                body = AUDIO_BYTES.inputStream(),
            )
        }
        val asked = CopyOnWriteArrayList<Long?>()
        val runner = runner(
            transport = transport,
            server = server,
            sleep = { millis ->
                sleeps += millis
                if (sleeps.size == 4) server.torrents = doneTorrents()
            },
        ) { job, size ->
            asked += size
            DownloadRequest(job.id, TORBOX_LINK, TORBOX_FILE_NAME, size)
        }
        runner.attach(foreground)

        runner.handle(DownloadServiceAction.Start())

        assertEquals(listOf(30_000L, 60_000L, 120_000L, 120_000L), sleeps)
        assertEquals(5, server.calls("mylist"))
        assertEquals(listOf(AUDIO_SIZE), asked)
        assertEquals("41 percent", foreground.updated.first().extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(DownloadState.COMPLETE, job(TORBOX_JOB_ID).state)
        assertEquals(TORBOX_LINK, transport.requests.single().url)
    }

    @Test
    fun pollingStopsWhenTheTorrentFailed() = runBlocking {
        seedTorBoxAsset(database)
        seedTorBoxJob(database, state = DownloadState.TORBOX_DOWNLOADING)
        val server = TorBoxServer(torrents = failedTorrents())
        val transport = ServiceTransport { streamResponse(status = 200) }
        val runner = runner(transport, server) { job, size ->
            DownloadRequest(job.id, TORBOX_LINK, TORBOX_FILE_NAME, size)
        }
        runner.attach(foreground)

        runner.handle(DownloadServiceAction.Start())

        assertEquals(1, server.calls("mylist"))
        assertEquals(1, server.calls("controltorrent"))
        assertTrue(sleeps.isEmpty())
        assertTrue(transport.requests.isEmpty())
        val failed = job(TORBOX_JOB_ID)
        assertEquals(DownloadState.FAILED, failed.state)
        assertEquals("TORBOX_DOWNLOAD_ERROR", failed.errorCode)
    }

    @Test
    fun aCancelStopsThePolling() = runBlocking {
        seedTorBoxAsset(database)
        seedTorBoxJob(database, state = DownloadState.TORBOX_DOWNLOADING)
        val server = TorBoxServer(torrents = downloadingTorrents())
        val transport = ServiceTransport { streamResponse(status = 200) }
        val polling = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val runner = runner(
            transport = transport,
            server = server,
            sleep = { millis ->
                sleeps += millis
                polling.complete(Unit)
                release.await()
            },
        ) { job, size -> DownloadRequest(job.id, TORBOX_LINK, TORBOX_FILE_NAME, size) }
        runner.attach(foreground)

        val drain = launch { runner.handle(DownloadServiceAction.Start()) }
        withTimeout(5_000) { polling.await() }

        runner.handle(DownloadServiceAction.Cancel(TORBOX_JOB_ID))
        release.complete(Unit)
        drain.join()

        assertEquals(1, server.calls("mylist"))
        assertTrue(transport.requests.isEmpty())
        assertEquals(DownloadState.CANCELLED, job(TORBOX_JOB_ID).state)
    }

    @Test
    fun twoTorBoxJobsOnTheSameResolvedHostDoNotStreamTogether() = runBlocking {
        settings.setDownloadConcurrency(2)
        seedReadyTorBoxJob(jobId = TORBOX_JOB_A, workId = "work-torbox-a", file = "a")
        seedReadyTorBoxJob(jobId = TORBOX_JOB_B, workId = "work-torbox-b", file = "b")
        val links = mapOf(TORBOX_JOB_A to LINK_TORBOX_A, TORBOX_JOB_B to LINK_TORBOX_B)
        val transport = ServiceTransport { audioResponse() }
        links.values.forEach { transport.hold(it) }
        val runner = runner(transport) { job, _ -> audioRequest(job, links.getValue(job.id)) }
        runner.attach(foreground)

        val drain = launch { runner.handle(DownloadServiceAction.Start()) }
        val first = withTimeout(5_000) { transport.arrivals.receive() }
        assertEquals(CDN_HOST, DownloadConcurrencyPolicy.hostOf(first.url))
        assertNull(withTimeoutOrNull(300) { transport.arrivals.receive() })

        transport.release(first.url)
        drain.join()

        assertEquals(1, transport.requests.size)
        val streamed = links.entries.single { it.value == first.url }.key
        val parked = if (streamed == TORBOX_JOB_A) TORBOX_JOB_B else TORBOX_JOB_A
        assertEquals(DownloadState.COMPLETE, job(streamed).state)
        assertEquals(DownloadState.READY, job(parked).state)
    }

    @Test
    fun twoJobsThatResolveOneHostTogetherStreamOneAtATime() = runBlocking {
        settings.setDownloadConcurrency(2)
        seedReadyTorBoxJob(jobId = TORBOX_JOB_A, workId = "work-torbox-a", file = "a")
        seedReadyTorBoxJob(jobId = TORBOX_JOB_B, workId = "work-torbox-b", file = "b")
        val links = mapOf(TORBOX_JOB_A to LINK_TORBOX_A, TORBOX_JOB_B to LINK_TORBOX_B)
        val transport = ServiceTransport { audioResponse() }
        links.values.forEach { transport.hold(it) }
        // Both runs must stand at the host check at the same moment, or the race cannot happen at
        // all: spin instead of suspending, so neither run waits for the other.
        val resolved = AtomicInteger()
        val runner = runner(transport) { job, _ ->
            resolved.incrementAndGet()
            val deadline = System.nanoTime() + SPIN_MILLIS * 1_000_000L
            while (resolved.get() < links.size && System.nanoTime() < deadline) Thread.onSpinWait()
            audioRequest(job, links.getValue(job.id))
        }
        runner.attach(foreground)

        val drain = launch { runner.handle(DownloadServiceAction.Start()) }
        val streamed = withTimeout(5_000) { transport.arrivals.receive() }
        links.values.forEach { transport.release(it) }
        drain.join()

        assertEquals(CDN_HOST, DownloadConcurrencyPolicy.hostOf(streamed.url))
        assertEquals(listOf(streamed.url), transport.requests.map { it.url })
        val streamedJob = links.entries.single { it.value == streamed.url }.key
        val parkedJob = if (streamedJob == TORBOX_JOB_A) TORBOX_JOB_B else TORBOX_JOB_A
        assertEquals(DownloadState.COMPLETE, job(streamedJob).state)
        assertEquals(DownloadState.READY, job(parkedJob).state)
    }

    @Test
    fun aParkedRunFreesItsSlotForTheNextDownload() = runBlocking {
        settings.setDownloadConcurrency(2)
        seedReadyTorBoxJob(jobId = TORBOX_JOB_A, workId = "work-torbox-a", file = "a")
        seedReadyTorBoxJob(jobId = TORBOX_JOB_B, workId = "work-torbox-b", file = "b")
        val links = mapOf(TORBOX_JOB_A to LINK_TORBOX_A, TORBOX_JOB_B to LINK_TORBOX_B)
        seedQueueAsset(database, assetId = FRESH_ASSET_ID, contentKey = "EBOOK:MD5:${hash(9)}")
        val transport = ServiceTransport { audioResponse() }
        links.values.forEach { transport.hold(it) }
        val resolved = AtomicInteger()
        val runner = runner(transport) { job, _ ->
            resolved.incrementAndGet()
            val deadline = System.nanoTime() + SPIN_MILLIS * 1_000_000L
            while (resolved.get() < links.size && System.nanoTime() < deadline) Thread.onSpinWait()
            links[job.id]?.let { audioRequest(job, it) }
        }
        runner.attach(foreground)

        val drain = launch { runner.handle(DownloadServiceAction.Start()) }
        val streamed = withTimeout(5_000) { transport.arrivals.receive() }
        val streamedJob = links.entries.single { it.value == streamed.url }.key
        val parkedJob = if (streamedJob == TORBOX_JOB_A) TORBOX_JOB_B else TORBOX_JOB_A
        awaitSlotCount(1)

        val fresh = controller.start(DownloadStart(assetId = FRESH_ASSET_ID, host = FRESH_HOST))
        assertTrue("a parked run must not hold a slot: $fresh", fresh is DownloadStartResult.Queued)
        assertEquals(DownloadState.READY, job(parkedJob).state)

        links.values.forEach { transport.release(it) }
        drain.join()

        runner.handle(DownloadServiceAction.Start())
        assertEquals(DownloadState.COMPLETE, job(parkedJob).state)
    }

    @Test
    fun aRunWithoutARequestFreesItsSlot() = runBlocking {
        settings.setDownloadConcurrency(1)
        seedDeviceJob(jobId = "job-a", hash = hash(1), host = null)
        seedQueueAsset(database, assetId = FRESH_ASSET_ID, contentKey = "EBOOK:MD5:${hash(9)}")
        val transport = ServiceTransport { streamResponse(status = 200) }
        val runner = runner(transport) { _, _ -> null }
        runner.attach(foreground)

        runner.handle(DownloadServiceAction.Start())

        assertEquals(emptyList<DownloadSlot>(), controller.activeSlots())
        val fresh = controller.start(DownloadStart(assetId = FRESH_ASSET_ID, host = FRESH_HOST))
        assertTrue("a queued run must not hold a slot: $fresh", fresh is DownloadStartResult.Queued)
        assertEquals(DownloadState.QUEUED, job("job-a").state)
    }

    @Test
    fun twoTorBoxJobsOnDifferentResolvedHostsStreamAtOnce() = runBlocking {
        settings.setDownloadConcurrency(2)
        seedReadyTorBoxJob(jobId = TORBOX_JOB_A, workId = "work-torbox-a", file = "a")
        seedReadyTorBoxJob(jobId = TORBOX_JOB_B, workId = "work-torbox-b", file = "b")
        val links = mapOf(TORBOX_JOB_A to LINK_TORBOX_A, TORBOX_JOB_B to LINK_TORBOX_C)
        val transport = ServiceTransport { audioResponse() }
        links.values.forEach { transport.hold(it) }
        val runner = runner(transport) { job, _ -> audioRequest(job, links.getValue(job.id)) }
        runner.attach(foreground)

        val drain = launch { runner.handle(DownloadServiceAction.Start()) }
        val first = withTimeout(5_000) { transport.arrivals.receive() }
        val second = withTimeout(5_000) { transport.arrivals.receive() }

        assertEquals(
            setOf(CDN_HOST, STORE_HOST),
            setOfNotNull(
                DownloadConcurrencyPolicy.hostOf(first.url),
                DownloadConcurrencyPolicy.hostOf(second.url),
            ),
        )
        transport.release(first.url)
        transport.release(second.url)
        drain.join()

        assertEquals(DownloadState.COMPLETE, job(TORBOX_JOB_A).state)
        assertEquals(DownloadState.COMPLETE, job(TORBOX_JOB_B).state)
    }

    @Test
    fun aReadyTorBoxJobChecksTheBodyAgainstTheFileListSize() = runBlocking {
        seedTorBoxAsset(database)
        seedTorBoxJob(database, state = DownloadState.READY)
        val server = TorBoxServer(
            torrents = torrentArray(
                torrentJson(
                    id = TORBOX_TORRENT_ID,
                    hash = BOOK_HASH,
                    state = "completed",
                    downloadFinished = true,
                    progress = "1",
                    files = filesJson(fileJson(TORBOX_FILE_ID, "Dune.m4b", FILE_LIST_SIZE)),
                ),
            ),
        )
        // The body carries the MP4 box an M4B starts with, so only the file-list size can reject it.
        val transport = ServiceTransport { audioResponse() }
        val runner = runner(transport, server)
        runner.attach(foreground)

        runner.handle(DownloadServiceAction.Start())

        val failed = job(TORBOX_JOB_ID)
        assertEquals(DownloadState.FAILED, failed.state)
        assertEquals("DOWNLOAD_SIZE_MISMATCH", failed.errorCode)
        assertEquals(1, server.calls("requestdl"))
    }

    private suspend fun seedReadyTorBoxJob(jobId: String, workId: String, file: String) {
        seedTorBoxAsset(
            database = database,
            assetId = "asset-$jobId",
            contentKey = "AUDIOBOOK:BTIH:$BOOK_HASH:$file",
            workId = workId,
        )
        seedTorBoxJob(
            database = database,
            jobId = jobId,
            assetId = "asset-$jobId",
            state = DownloadState.READY,
        )
    }

    private fun audioRequest(job: DownloadJob, link: String): DownloadRequest = DownloadRequest(
        jobId = job.id,
        link = link,
        fileName = TORBOX_FILE_NAME,
        expectedSize = AUDIO_SIZE,
    )

    private fun audioResponse(): DownloadStreamResponse = streamResponse(
        status = 200,
        headers = mapOf("Content-Length" to AUDIO_SIZE.toString()),
        body = AUDIO_BYTES.inputStream(),
    )

    private fun downloadingTorrents(): String = torrentArray(
        torrentJson(
            id = TORBOX_TORRENT_ID,
            hash = BOOK_HASH,
            state = "downloading",
            progress = "0.41",
            files = filesJson(fileJson(TORBOX_FILE_ID, "Dune.m4b", AUDIO_SIZE)),
        ),
    )

    private fun doneTorrents(): String = torrentArray(
        torrentJson(
            id = TORBOX_TORRENT_ID,
            hash = BOOK_HASH,
            state = "completed",
            downloadFinished = true,
            progress = "1",
            files = filesJson(fileJson(TORBOX_FILE_ID, "Dune.m4b", AUDIO_SIZE)),
        ),
    )

    private fun failedTorrents(): String = torrentArray(
        torrentJson(id = TORBOX_TORRENT_ID, hash = BOOK_HASH, state = "error"),
    )

    private fun runner(
        transport: ServiceTransport,
        server: TorBoxServer = TorBoxServer(),
        sleep: (suspend (Long) -> Unit)? = null,
        requests: (suspend (DownloadJob, Long?) -> DownloadRequest?)? = null,
    ): DownloadServiceRunner {
        val engine = DownloadEngine(
            database = database,
            transport = transport,
            files = files,
            writer = FakeDocumentWriter(),
            refresher = DownloadLinkRefresher.None,
            freeSpace = FreeSpaceProbe { 1_000_000L },
            network = NetworkPolicy { true },
            classifier = testClassifier(),
            validator = publicDnsValidator(),
            now = { NOW },
            sleep = { millis -> sleeps += millis },
        )
        // No lambda means the real TorBox request source, sizes and links included.
        val source = requests
            ?.let { given -> DownloadRequestSource { job, size -> given(job, size) } }
            ?: TorBoxDownloadRequestSource(torBoxClient(server), database)
        return DownloadServiceRunner(
            database = database,
            controller = controller,
            engine = engine,
            torbox = TorBoxJobManager(torBoxClient(server), database, AssetMergeRepository(database)),
            requests = source,
            settings = settings,
            notifications = notifications,
            now = { NOW },
            sleep = sleep ?: { millis -> sleeps += millis },
        )
    }

    private suspend fun seedDeviceJob(
        jobId: String,
        hash: String,
        host: String?,
        state: DownloadState = DownloadState.QUEUED,
        progress: Float? = null,
        bytesDownloaded: Long? = null,
        bytesTotal: Long? = null,
        resumeByte: Long? = null,
        sourceId: SourceId? = null,
    ): DownloadJob {
        val assetId = "asset-$jobId"
        database.workDao().insert(
            Work(
                id = "work-$jobId",
                title = "Dune $jobId",
                author = "Frank Herbert",
                createdAt = NOW,
                updatedAt = NOW,
            ),
        )
        database.assetDao().insert(
            Asset(
                id = assetId,
                workId = "work-$jobId",
                mediaType = MediaType.EBOOK,
                format = AssetFormat.EPUB,
                canonicalHashType = HashType.MD5,
                canonicalHashValue = hash,
                contentKey = "EBOOK:MD5:$hash",
                createdAt = NOW,
                updatedAt = NOW,
            ),
        )
        if (sourceId != null) {
            database.assetSourceDao().insert(
                AssetSource(
                    id = "source-$assetId",
                    assetId = assetId,
                    sourceId = sourceId,
                    sourceRef = "ref-$jobId",
                    hashType = HashType.MD5,
                    firstSeenAt = NOW,
                    lastSeenAt = NOW,
                    hashValue = hash,
                    isPrimary = true,
                ),
            )
        }
        val job = DownloadJob(
            id = jobId,
            assetId = assetId,
            kind = DownloadKind.HTTP,
            createdAt = NOW,
            updatedAt = NOW,
            state = state,
            progress = progress,
            bytesDownloaded = bytesDownloaded,
            bytesTotal = bytesTotal,
            resumeByte = resumeByte,
        )
        database.downloadJobDao().insert(job)
        if (host != null) controller.occupy(DownloadSlot(jobId, "EBOOK:MD5:$hash", host))
        return job
    }

    private fun requestFor(job: DownloadJob): DownloadRequest = DownloadRequest(
        jobId = job.id,
        link = linkOf(job.id),
        fileName = "${job.id}.epub",
        expectedSize = BOOK_BYTES.size.toLong(),
    )

    private fun linkOf(jobId: String): String = when (jobId) {
        "job-a" -> LINK_A
        "job-b" -> LINK_B
        "job-c" -> LINK_C
        else -> LINK_OF_JOB_1
    }

    private suspend fun job(jobId: String): DownloadJob =
        database.downloadJobDao().getById(jobId) ?: error("job $jobId is gone")

    private suspend fun awaitJob(
        jobId: String,
        timeoutMillis: Long = 5_000,
        expected: (DownloadJob) -> Boolean,
    ): DownloadJob {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            val job = database.downloadJobDao().getById(jobId)
            if (job != null && expected(job)) return job
            delay(10)
        }
        throw AssertionError("job $jobId never reached the expected state")
    }

    /** Waits until the controller holds [count] slots, so a park has let go of its own. */
    private suspend fun awaitSlotCount(count: Int, timeoutMillis: Long = 5_000) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (controller.activeSlots().size != count) {
            if (System.currentTimeMillis() > deadline) {
                throw AssertionError(
                    "the controller holds ${controller.activeSlots()} instead of $count slots",
                )
            }
            delay(10)
        }
    }

    private class RecordingForeground : DownloadForeground {
        var refuse: Boolean = false
        val started: MutableList<Notification> = CopyOnWriteArrayList()
        val updated: MutableList<Notification> = CopyOnWriteArrayList()
        var stops: Int = 0

        override fun start(notification: Notification): Boolean {
            started += notification
            return !refuse
        }

        override fun update(notification: Notification) {
            updated += notification
        }

        override fun stop() {
            stops++
        }
    }

    /** Answers by URL, records every request, and can hold a URL until the test releases it. */
    private class ServiceTransport(
        private val respond: suspend (HttpRequest) -> DownloadStreamResponse,
    ) : DownloadTransport {
        val requests: MutableList<HttpRequest> = CopyOnWriteArrayList()
        val arrivals: Channel<HttpRequest> = Channel(Channel.UNLIMITED)
        private val gates = ConcurrentHashMap<String, CountDownLatch>()

        fun hold(url: String) {
            gates[url] = CountDownLatch(1)
        }

        fun release(url: String) {
            gates[url]?.countDown()
        }

        override suspend fun open(request: HttpRequest): DownloadStreamResponse {
            requests += request
            arrivals.send(request)
            gates[request.url]?.await()
            return respond(request)
        }
    }

    /** Delivers [blockAfter] bytes and then waits, like a transfer that stalls mid-file. */
    private class BlockingBody(
        private val bytes: ByteArray,
        private val blockAfter: Int,
    ) : InputStream() {
        private val release = CountDownLatch(1)
        private var position = 0

        fun release() {
            release.countDown()
        }

        override fun read(): Int {
            if (position >= bytes.size) return -1
            awaitRoom()
            return bytes[position++].toInt() and 0xFF
        }

        override fun read(target: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (position >= bytes.size) return -1
            awaitRoom()
            target[offset] = bytes[position++]
            return 1
        }

        private fun awaitRoom() {
            if (position >= blockAfter) release.await()
        }
    }

    private companion object {
        const val A_HOST = "a.test"
        const val B_HOST = "b.test"
        const val C_HOST = "c.test"
        const val LINK_OF_JOB_1 = "https://download.test/job-1.epub"
        const val LINK_A = "https://$A_HOST/job-a.epub"
        const val LINK_B = "https://$B_HOST/job-b.epub"
        const val LINK_C = "https://$C_HOST/job-c.epub"

        const val TORBOX_JOB_A = "job-torbox-a"
        const val TORBOX_JOB_B = "job-torbox-b"

        /** Above the twelve-byte body and below the free-space probe, so only size verification fails. */
        const val FILE_LIST_SIZE = 500_000L
        const val CDN_HOST = "cdn.test"
        const val STORE_HOST = "store.test"
        const val LINK_TORBOX_A = "https://$CDN_HOST/Dune.m4b"
        const val LINK_TORBOX_B = "https://$CDN_HOST/Other.m4b"
        const val LINK_TORBOX_C = "https://$STORE_HOST/Other.m4b"

        const val FRESH_ASSET_ID = "asset-fresh"
        const val FRESH_HOST = "fresh.test"

        /** A spin long enough for a second run to arrive, short enough to never hang a test. */
        const val SPIN_MILLIS = 2_000L

        fun hash(index: Int): String = "%032x".format(index)
    }
}
