package com.goldrift.librora.data.download

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.AssetSource
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.SourceAdapter
import com.goldrift.librora.data.sources.SourceCapability
import com.goldrift.librora.data.sources.SourceResolution
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.core.network.HttpResponse
import com.goldrift.librora.data.extensions.FakeSeedTransport
import com.goldrift.librora.data.extensions.seedFixtureText
import com.goldrift.librora.data.torbox.TORBOX_KEY
import com.goldrift.librora.data.torbox.TorBoxJobManager
import com.goldrift.librora.data.torbox.TorBoxServer
import com.goldrift.librora.domain.library.AssetMergeRepository
import com.goldrift.librora.data.torbox.failureEnvelope
import com.goldrift.librora.data.torbox.successEnvelope
import com.goldrift.librora.data.torbox.torBoxClient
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
class DispatchDownloadRequestSourceTest {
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
    fun aTorBoxJobIsRequestedFromTorBoxAndNoSourceIsAsked() = runBlocking {
        val job = seedTorBoxJob(database)
        // The source branch could serve this asset, so an empty [targets] means it was never asked.
        seedPrimaryLibGenSource(database)
        val adapter = FakeDownloadSource(SourceId.LIBGEN, DOWNLOAD_CAPABILITIES) {
            SourceResult.Resolved(SourceResolution.Download("https://libgen.li/get.php?md5=wrong"))
        }
        val server = TorBoxServer(linkReply = successEnvelope("\"$TORBOX_LINK\""))

        val request = source(server, adapter).request(job, size = AUDIO_SIZE)

        assertNotNull(request)
        assertEquals(TORBOX_JOB_ID, request!!.jobId)
        assertEquals(TORBOX_LINK, request.link)
        assertEquals("Frank Herbert - Dune (1965).m4b", request.fileName)
        assertEquals(AUDIO_SIZE, request.expectedSize)
        assertTrue(adapter.targets.isEmpty())
    }

    @Test
    fun anHttpJobIsResolvedFromItsSourceAndTorBoxIsNotCalled() = runBlocking {
        val seeded = seedSourceJob(database)
        val transport = FakeSeedTransport { request ->
            HttpResponse(request.url, 200, emptyMap(), seedFixtureText("libgen/detail_li.html"))
        }
        val server = TorBoxServer()

        val request = source(server, libGenDownloadAdapter(transport)).request(seeded.job, size = null)

        assertNotNull(request)
        assertEquals(seeded.job.id, request!!.jobId)
        assertEquals(
            "https://libgen.li/get.php?md5=e0d1e178d828288622b7ee6b8dc4dfbe",
            request.link,
        )
        assertEquals("Frank Herbert - Dune (1965).epub", request.fileName)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun aRefusedTorBoxLinkFailsTheJobAndNoSourceIsAsked() = runBlocking {
        val job = seedTorBoxJob(database)
        seedPrimaryLibGenSource(database)
        val adapter = FakeDownloadSource(SourceId.LIBGEN, DOWNLOAD_CAPABILITIES) {
            SourceResult.Resolved(SourceResolution.Download("https://libgen.li/get.php?md5=wrong"))
        }
        val server = TorBoxServer(linkReply = failureEnvelope("invalid key $TORBOX_KEY"))

        assertNull(source(server, adapter).request(job, size = null))

        val failed = database.downloadJobDao().getById(job.id)!!
        assertEquals(DownloadState.FAILED, failed.state)
        assertEquals("TORBOX_REFUSED", failed.errorCode)
        assertFalse(failed.errorMessage.orEmpty().contains(TORBOX_KEY))
        assertTrue(adapter.targets.isEmpty())
    }

    /** The libgen.li occurrence the HTTP branch would read if it were handed the TorBox asset. */
    private suspend fun seedPrimaryLibGenSource(database: LibroraDatabase) {
        database.assetSourceDao().insert(
            AssetSource(
                id = "source-$TORBOX_ASSET_ID",
                assetId = TORBOX_ASSET_ID,
                sourceId = SourceId.LIBGEN,
                sourceRef = LIBGEN_MD5,
                hashType = HashType.MD5,
                firstSeenAt = NOW,
                lastSeenAt = NOW,
                sourceUrl = LIBGEN_EDITION_URL,
                hashValue = LIBGEN_MD5,
                isPrimary = true,
            ),
        )
    }

    private fun source(server: TorBoxServer, adapter: SourceAdapter): DispatchDownloadRequestSource =
        DispatchDownloadRequestSource(
            torbox = TorBoxDownloadRequestSource(torBoxClient(server), database, now = { NOW }),
            http = SourceDownloadRequestSource(
                resolver = SourceDownloadResolver(database, sourceRegistry(database, adapter)),
                database = database,
                torbox = TorBoxJobManager(
                    torBoxClient(server),
                    database,
                    AssetMergeRepository(database),
                ),
                assets = AssetMergeRepository(database),
                now = { NOW },
            ),
        )

    private companion object {
        val DOWNLOAD_CAPABILITIES = setOf(SourceCapability.SEARCH, SourceCapability.DOWNLOAD)
    }
}
