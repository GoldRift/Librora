package com.goldrift.librora.data.download

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.data.torbox.TORBOX_KEY
import com.goldrift.librora.data.torbox.BOOK_HASH
import com.goldrift.librora.data.torbox.TorBoxServer
import com.goldrift.librora.data.torbox.failureEnvelope
import com.goldrift.librora.data.torbox.fileJson
import com.goldrift.librora.data.torbox.filesJson
import com.goldrift.librora.data.torbox.query
import com.goldrift.librora.data.torbox.successEnvelope
import com.goldrift.librora.data.torbox.torBoxClient
import com.goldrift.librora.data.torbox.torrentArray
import com.goldrift.librora.data.torbox.torrentJson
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
class TorBoxDownloadRequestSourceTest {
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
    fun aReadyTorrentBecomesADeviceRequestWithTheSourceFileNameAndTheFileListSize() = runBlocking {
        val job = seedTorBoxJob(database)
        val server = TorBoxServer(
            torrents = torrentArray(
                torrentJson(
                    id = TORBOX_TORRENT_ID,
                    hash = BOOK_HASH,
                    state = "completed",
                    downloadFinished = true,
                    progress = "1",
                    files = filesJson(fileJson(TORBOX_FILE_ID, "Dune.m4b", 999L)),
                ),
            ),
            linkReply = successEnvelope("\"$TORBOX_LINK\""),
        )

        val request = source(server).request(job, size = 1_234L)

        assertNotNull(request)
        assertEquals(TORBOX_JOB_ID, request!!.jobId)
        assertEquals(TORBOX_LINK, request.link)
        assertEquals("Dune.m4b", request.fileName)
        assertEquals(1_234L, request.expectedSize)
        assertEquals(TORBOX_TORRENT_ID.toString(), server.call("requestdl").query("torrent_id"))
        assertEquals(TORBOX_FILE_ID.toString(), server.call("requestdl").query("file_id"))
    }

    @Test
    fun aTorrentWithNoFileListNameFallsBackToTheAuthorTitleName() = runBlocking {
        val job = seedTorBoxJob(database)
        val server = TorBoxServer(linkReply = successEnvelope("\"$TORBOX_LINK\""))

        val request = source(server).request(job, size = 1_234L)

        assertNotNull(request)
        assertEquals("Frank Herbert - Dune (1965).m4b", request!!.fileName)
    }

    @Test
    fun aMissingSizeIsReadFromTheTorrentFileList() = runBlocking {
        val job = seedTorBoxJob(database)
        val server = TorBoxServer(
            torrents = torrentArray(
                torrentJson(
                    id = TORBOX_TORRENT_ID,
                    hash = BOOK_HASH,
                    state = "completed",
                    downloadFinished = true,
                    progress = "1",
                    files = filesJson(fileJson(TORBOX_FILE_ID, "Dune.m4b", 1_234L)),
                ),
            ),
        )

        val request = source(server).request(job, size = null)

        assertNotNull(request)
        assertEquals(1_234L, request!!.expectedSize)
        assertEquals("Dune.m4b", request.fileName)
        assertEquals("true", server.call("mylist").query("files"))
    }

    @Test
    fun aRefusedLinkFailsTheJobWithACleanMessage() = runBlocking {
        val job = seedTorBoxJob(database)
        val server = TorBoxServer(linkReply = failureEnvelope("invalid key $TORBOX_KEY"))

        val request = source(server).request(job, size = null)

        assertNull(request)
        val failed = database.downloadJobDao().getById(job.id)!!
        assertEquals(DownloadState.FAILED, failed.state)
        assertEquals("TORBOX_REFUSED", failed.errorCode)
        assertEquals("invalid key [redacted]", failed.errorMessage)
        assertFalse(failed.errorMessage.orEmpty().contains(TORBOX_KEY))
    }

    @Test
    fun aJobThatIsNotTorBoxIsNotRequestedFromTorBox() = runBlocking {
        val server = TorBoxServer()
        val job = DownloadJob(
            id = "job-1",
            assetId = TORBOX_ASSET_ID,
            kind = DownloadKind.HTTP,
            createdAt = NOW,
            updatedAt = NOW,
        )

        assertNull(source(server).request(job, size = null))
        assertTrue(server.requests.isEmpty())
    }

    private fun source(server: TorBoxServer): DownloadRequestSource =
        TorBoxDownloadRequestSource(torBoxClient(server), database)
}
