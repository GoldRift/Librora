package com.goldrift.librora.data.torbox

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.TorBoxTorrentCache
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.domain.library.AssetMergeRepository
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class TorBoxJobManagerTest {
    private lateinit var database: LibroraDatabase

    @Before
    fun openDatabase() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LibroraDatabase::class.java,
        ).build()
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun aCachedTorrentIsReusedWithoutWalkingMylist() = runBlocking {
        seedAudiobook()
        database.torBoxTorrentCacheDao().upsert(
            TorBoxTorrentCache(infoHash = HASH, torrentId = 42L, state = "completed", updatedAt = 1_000L),
        )
        val server = TorBoxServer()

        val outcome = manager(server).startBtihDownload(ASSET_ID, HASH, TITLE, MAGNET, now = 2_000L)

        val started = outcome as TorBoxStartOutcome.Started
        assertEquals(42L, started.job.torboxTorrentId)
        assertEquals(DownloadState.TORBOX_DOWNLOADING, started.job.state)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun aColdCacheReconcilesByHashAndWritesTheCache() = runBlocking {
        seedAudiobook()
        val server = TorBoxServer(
            torrents = torrentArray(torrentJson(id = 42L, hash = HASH, state = "downloading")),
        )

        val outcome = manager(server).startBtihDownload(ASSET_ID, HASH, TITLE, MAGNET, now = 2_000L)

        val started = outcome as TorBoxStartOutcome.Started
        assertEquals(42L, started.job.torboxTorrentId)
        assertEquals(1, server.calls("mylist"))
        assertEquals(0, server.calls("createtorrent"))
        assertEquals(
            TorBoxTorrentCache(infoHash = HASH, torrentId = 42L, state = "downloading", updatedAt = 2_000L),
            database.torBoxTorrentCacheDao().getByInfoHash(HASH),
        )
    }

    @Test
    fun aCachedTorrentOnTheAccountIsReusedInsteadOfCreatedAgain() = runBlocking {
        seedAudiobook()
        val server = TorBoxServer(
            torrents = torrentArray(
                torrentJson(id = 7L, hash = HASH, state = "completed", cached = true),
            ),
        )

        val outcome = manager(server).startBtihDownload(ASSET_ID, HASH, TITLE, MAGNET, now = 2_000L)

        assertEquals(7L, (outcome as TorBoxStartOutcome.Started).job.torboxTorrentId)
        assertEquals(0, server.calls("createtorrent"))
    }

    @Test
    fun aFailedTorrentIsDeletedAndReplacedOnce() = runBlocking {
        seedAudiobook()
        database.torBoxTorrentCacheDao().upsert(
            TorBoxTorrentCache(infoHash = HASH, torrentId = 99L, state = "error", updatedAt = 1_000L),
        )
        val server = TorBoxServer(
            createReply = successEnvelope("""{"hash":"$HASH","torrent_id":100}"""),
        )

        val outcome = manager(server).startBtihDownload(ASSET_ID, HASH, TITLE, MAGNET, now = 2_000L)

        assertEquals(100L, (outcome as TorBoxStartOutcome.Started).job.torboxTorrentId)
        assertEquals(1, server.calls("controltorrent"))
        assertEquals(1, server.calls("createtorrent"))
        assertEquals(0, server.calls("mylist"))
        assertEquals("""{"torrent_id":99,"operation":"delete"}""", server.call("controltorrent").body)
        assertEquals(
            TorBoxTorrentCache(infoHash = HASH, torrentId = 100L, state = "created", updatedAt = 2_000L),
            database.torBoxTorrentCacheDao().getByInfoHash(HASH),
        )
    }

    @Test
    fun aQueuedCreateIsNotRetriedAndKeepsTheCounts() = runBlocking {
        seedAudiobook()
        val server = TorBoxServer(
            createReply = successEnvelope(
                """{"queued_id":7,"hash":"$HASH","current_active_downloads":3,"active_limit":3}""",
            ),
        )
        val manager = manager(server)

        val started = manager.startBtihDownload(ASSET_ID, HASH, TITLE, MAGNET, now = 2_000L)

        val job = (started as TorBoxStartOutcome.Queued).job
        assertEquals(DownloadState.TORBOX_CREATING, job.state)
        assertEquals(7L, job.torboxQueuedId)
        assertEquals(3, job.torboxActiveDownloads)
        assertEquals(3, job.torboxActiveLimit)

        val polled = manager.poll(job.id, now = 30_000L)

        assertTrue(polled is TorBoxPollOutcome.Queued)
        assertEquals(1, server.calls("createtorrent"))
        assertEquals(DownloadState.TORBOX_CREATING, database.downloadJobDao().getById(job.id)?.state)
    }

    @Test
    fun aSecondStartWhileTheCreateIsQueuedReusesTheSameJob() = runBlocking {
        seedAudiobook()
        val server = TorBoxServer(
            createReply = successEnvelope(
                """{"queued_id":7,"hash":"$HASH","current_active_downloads":3,"active_limit":3}""",
            ),
        )
        val manager = manager(server)

        val first = manager.startBtihDownload(ASSET_ID, HASH, TITLE, MAGNET, now = 2_000L)
        val second = manager.startBtihDownload(ASSET_ID, HASH, TITLE, MAGNET, now = 3_000L)

        val queued = first as TorBoxStartOutcome.Queued
        assertEquals(7L, queued.job.torboxQueuedId)
        val reused = second as TorBoxStartOutcome.Queued
        assertEquals(queued.job.id, reused.job.id)
        assertEquals(DownloadState.TORBOX_CREATING, reused.job.state)
        assertEquals(1, server.calls("createtorrent"))
    }

    @Test
    fun twoConcurrentStartsCreateTheTorrentOnce() = runBlocking {
        seedAudiobook()
        val server = TorBoxServer()
        val manager = manager(server)

        val outcomes = listOf(
            async(Dispatchers.Default) {
                manager.startBtihDownload(ASSET_ID, HASH, TITLE, MAGNET, now = 2_000L)
            },
            async(Dispatchers.Default) {
                manager.startBtihDownload(ASSET_ID, HASH, TITLE, MAGNET, now = 3_000L)
            },
        ).awaitAll()

        assertTrue(outcomes.all { it is TorBoxStartOutcome.Started })
        assertEquals(1, server.calls("createtorrent"))
        assertEquals(1, database.downloadJobDao().getByAssetId(ASSET_ID).size)
    }

    @Test
    fun anInFlightTorrentMapsToDownloadingWithADiscretePercent() = runBlocking {
        seedAudiobook()
        val states = listOf("downloading", "uploading", "metaDL", "checkingResumeData")

        for (state in states) {
            val job = downloadingJob(jobId = "job-$state")
            val server = TorBoxServer(
                torrents = torrentArray(
                    torrentJson(id = 42L, hash = HASH, state = state, progress = "0.42"),
                ),
            )

            val polled = manager(server).poll(job.id, now = 2_000L) as TorBoxPollOutcome.Downloading

            assertEquals(state, DownloadState.TORBOX_DOWNLOADING, polled.job.state)
            assertEquals(state, 42, polled.percent)
            assertEquals(state, 0.42f, polled.job.progress ?: 0f, 0.0001f)
            assertEquals("true", server.call("mylist").query("bypass_cache"))
            assertEquals("true", server.call("mylist").query("files"))
        }
    }

    @Test
    fun thePercentStopsAt99UntilTheTorrentIsDone() = runBlocking {
        seedAudiobook()
        val job = downloadingJob()
        val server = TorBoxServer(
            torrents = torrentArray(
                torrentJson(id = 42L, hash = HASH, state = "downloading", progress = "1"),
            ),
        )

        val polled = manager(server).poll(job.id, now = 2_000L) as TorBoxPollOutcome.Downloading

        assertEquals(99, polled.percent)
        assertEquals(0.99f, polled.job.progress ?: 0f, 0.0001f)
    }

    @Test
    fun aCompletedTorrentKeepsTheTorrentKeyForItsOnlyAudioFile() = runBlocking {
        seedAudiobook()
        val job = downloadingJob()
        val server = doneServer(
            filesJson(fileJson(id = 2L, name = "Dune.m4b", size = 1_000L)),
        )

        val polled = manager(server).poll(job.id, now = 2_000L) as TorBoxPollOutcome.Ready

        assertEquals(DownloadState.READY, polled.job.state)
        assertEquals(2L, polled.job.torboxFileId)
        assertEquals(2L, polled.selection.suggestedFileId)
        assertEquals(ASSET_KEY, database.assetDao().getById(ASSET_ID)?.contentKey)
        assertEquals(2L, database.downloadJobDao().getById(job.id)?.torboxFileId)
    }

    @Test
    fun aCompletedMultiFileTorrentPromotesTheAssetToItsFileKey() = runBlocking {
        seedAudiobook()
        database.workDao().insert(
            Work(id = OTHER_WORK_ID, title = "Dune", createdAt = 1_000L, updatedAt = 1_000L),
        )
        database.assetDao().insert(
            audiobook(
                id = CANONICAL_ASSET_ID,
                workId = OTHER_WORK_ID,
                contentKey = "$ASSET_KEY:2",
                format = AssetFormat.MP3,
            ),
        )
        val job = downloadingJob()
        val server = doneServer(
            filesJson(
                fileJson(id = 1L, name = "cover.jpg", size = 10L),
                fileJson(id = 2L, name = "Dune.mp3", size = 1_000L),
            ),
        )

        val polled = manager(server).poll(job.id, now = 2_000L) as TorBoxPollOutcome.Ready

        assertEquals(2L, polled.job.torboxFileId)
        assertEquals(CANONICAL_ASSET_ID, polled.job.assetId)
        assertNull(database.assetDao().getById(ASSET_ID))
        assertEquals(
            "$ASSET_KEY:2",
            database.assetDao().getById(CANONICAL_ASSET_ID)?.contentKey,
        )
        assertEquals(
            listOf(CANONICAL_ASSET_ID),
            database.assetDao().getByWorkId(OTHER_WORK_ID).map { it.id },
        )
    }

    @Test
    fun severalAudioFilesStopThePollForTheCallerToPick() = runBlocking {
        seedAudiobook()
        val job = downloadingJob()
        val server = doneServer(
            filesJson(
                fileJson(id = 1L, name = "part 01.mp3", size = 10L),
                fileJson(id = 2L, name = "part 02.mp3", size = 20L),
            ),
        )
        val manager = manager(server)

        val waiting = manager.poll(job.id, now = 2_000L) as TorBoxPollOutcome.ChoiceRequired

        assertEquals(listOf(1L, 2L), waiting.selection.candidates.map { it.id })
        assertNull(waiting.job.torboxFileId)
        assertEquals(DownloadState.PAUSED, database.downloadJobDao().getById(job.id)?.state)

        val picked = manager.selectFile(job.id, 2L, waiting.selection, now = 3_000L)

        val ready = picked as TorBoxPollOutcome.Ready
        assertEquals(2L, ready.job.torboxFileId)
        assertEquals(DownloadState.READY, database.downloadJobDao().getById(job.id)?.state)
        assertEquals("$ASSET_KEY:2", database.assetDao().getById(ASSET_ID)?.contentKey)
    }

    @Test
    fun aTorrentWithoutAudioFailsInsteadOfPickingACover() = runBlocking {
        seedAudiobook()
        val job = downloadingJob()
        val server = doneServer(
            filesJson(
                fileJson(id = 1L, name = "cover.jpg", size = 10L),
                fileJson(id = 2L, name = "sample.mp3", size = 20L),
                fileJson(id = 3L, name = "info.txt", size = 30L),
            ),
        )

        val polled = manager(server).poll(job.id, now = 2_000L) as TorBoxPollOutcome.Failed

        assertEquals(DownloadState.FAILED, polled.job.state)
        assertNull(polled.job.torboxFileId)
        assertEquals(ASSET_KEY, database.assetDao().getById(ASSET_ID)?.contentKey)
        assertNotNull(polled.job.errorMessage)
    }

    @Test
    fun anErroredOrStalledTorrentIsDeletedAndItsCacheEntryDropped() = runBlocking {
        seedAudiobook()
        for (state in listOf("error", "stalled")) {
            val job = downloadingJob(jobId = "job-$state")
            database.torBoxTorrentCacheDao().upsert(
                TorBoxTorrentCache(infoHash = HASH, torrentId = 42L, state = "downloading", updatedAt = 1_000L),
            )
            val server = TorBoxServer(
                torrents = torrentArray(torrentJson(id = 42L, hash = HASH, state = state)),
            )

            val polled = manager(server).poll(job.id, now = 2_000L) as TorBoxPollOutcome.Failed

            assertEquals(state, DownloadState.FAILED, polled.job.state)
            assertEquals(state, 1, server.calls("controltorrent"))
            assertNull(state, database.torBoxTorrentCacheDao().getByInfoHash(HASH))
            assertNotNull(state, polled.job.errorMessage)
        }
    }

    @Test
    fun theManagerIsASingletonSoEveryCallerSharesTheCreateMutex() {
        // The one-add-per-hash mutex lives on the instance: two instances would each reach
        // createtorrent for the same hash, so the scope is what makes the guard hold.
        assertNotNull(
            "TorBoxJobManager must be @Singleton",
            TorBoxJobManager::class.java.getAnnotation(Singleton::class.java),
        )
    }

    @Test
    fun withoutAKeyTheMagnetIsOfferedAndTorBoxIsNeverCalled() = runBlocking {
        seedAudiobook()
        val server = TorBoxServer()

        val outcome = manager(server, apiKey = null)
            .startBtihDownload(ASSET_ID, HASH, TITLE, MAGNET, now = 2_000L)

        assertEquals(
            TorBoxStartOutcome.MagnetOnly(infoHash = HASH, title = TITLE, magnet = MAGNET),
            outcome,
        )
        assertTrue(server.requests.isEmpty())
        assertTrue(database.downloadJobDao().getByAssetId(ASSET_ID).isEmpty())
    }

    @Test
    fun aRateLimitStopsTheCreateWithARetryTimeAndACleanMessage() = runBlocking {
        seedAudiobook()
        val server = TorBoxServer(
            createReply = "",
            createStatus = 429,
            createHeaders = mapOf("Retry-After" to "90"),
        )

        val outcome = manager(server).startBtihDownload(ASSET_ID, HASH, TITLE, MAGNET, now = 2_000L)

        val failed = (outcome as TorBoxStartOutcome.Failed).job
        assertEquals(DownloadState.FAILED, failed.state)
        assertEquals(92_000L, failed.nextAttemptAt)
        assertEquals(1, server.calls("createtorrent"))
        assertCleanMessage(failed.errorMessage)
    }

    @Test
    fun paymentRequiredStopsTheCreateWithARetryTimeAndACleanMessage() = runBlocking {
        seedAudiobook()
        val server = TorBoxServer(
            createReply = failureEnvelope("plan too small for $TORBOX_KEY"),
            createStatus = 402,
        )

        val outcome = manager(server).startBtihDownload(ASSET_ID, HASH, TITLE, MAGNET, now = 2_000L)

        val failed = (outcome as TorBoxStartOutcome.Failed).job
        assertEquals(DownloadState.FAILED, failed.state)
        assertEquals(602_000L, failed.nextAttemptAt)
        assertEquals(1, server.calls("createtorrent"))
        assertCleanMessage(failed.errorMessage)
    }

    @Test
    fun thePollDelayStartsAt30SecondsAndDoublesTo120() {
        assertEquals(30_000L, TorBoxJobManager.nextPollDelayMillis(null))
        assertEquals(60_000L, TorBoxJobManager.nextPollDelayMillis(30_000L))
        assertEquals(120_000L, TorBoxJobManager.nextPollDelayMillis(60_000L))
        assertEquals(120_000L, TorBoxJobManager.nextPollDelayMillis(120_000L))
        assertEquals(120_000L, TorBoxJobManager.nextPollDelayMillis(600_000L))
    }

    private fun assertCleanMessage(message: String?) {
        assertNotNull(message)
        assertFalse(message!!.contains(TORBOX_KEY))
        assertFalse(message.contains("http", ignoreCase = true))
        assertFalse(message.contains("requestdl", ignoreCase = true))
    }

    private fun manager(server: TorBoxServer, apiKey: String? = TORBOX_KEY) = TorBoxJobManager(
        client = torBoxClient(server, apiKey),
        database = database,
        assets = AssetMergeRepository(database),
    )

    private fun doneServer(files: String) = TorBoxServer(
        torrents = torrentArray(
            torrentJson(
                id = 42L,
                hash = HASH,
                state = "completed",
                downloadFinished = true,
                progress = "1",
                files = files,
            ),
        ),
    )

    private suspend fun seedAudiobook() {
        database.workDao().insert(
            Work(id = WORK_ID, title = TITLE, createdAt = 1_000L, updatedAt = 1_000L),
        )
        database.assetDao().insert(audiobook(id = ASSET_ID, workId = WORK_ID, contentKey = ASSET_KEY))
    }

    private fun audiobook(
        id: String,
        workId: String,
        contentKey: String,
        format: AssetFormat = AssetFormat.M4B,
    ) = Asset(
        id = id,
        workId = workId,
        mediaType = MediaType.AUDIOBOOK,
        format = format,
        canonicalHashType = HashType.BTIH,
        canonicalHashValue = HASH,
        contentKey = contentKey,
        createdAt = 1_000L,
        updatedAt = 1_000L,
    )

    private suspend fun downloadingJob(jobId: String = JOB_ID, torrentId: Long = 42L): DownloadJob {
        val job = DownloadJob(
            id = jobId,
            assetId = ASSET_ID,
            kind = DownloadKind.TORBOX,
            createdAt = 1_000L,
            updatedAt = 1_000L,
            state = DownloadState.TORBOX_DOWNLOADING,
            torboxTorrentId = torrentId,
        )
        database.downloadJobDao().insert(job)
        return job
    }

    private companion object {
        const val HASH = BOOK_HASH
        const val TITLE = "Dune"
        const val MAGNET = BOOK_MAGNET
        const val WORK_ID = "work-1"
        const val OTHER_WORK_ID = "work-2"
        const val ASSET_ID = "asset-1"
        const val CANONICAL_ASSET_ID = "asset-canonical"
        const val JOB_ID = "job-1"
        const val ASSET_KEY = "AUDIOBOOK:BTIH:$HASH"
    }
}
