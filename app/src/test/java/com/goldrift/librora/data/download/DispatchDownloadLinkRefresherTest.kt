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
import com.goldrift.librora.data.torbox.TorBoxServer
import com.goldrift.librora.data.torbox.failureEnvelope
import com.goldrift.librora.data.torbox.query
import com.goldrift.librora.data.torbox.successEnvelope
import com.goldrift.librora.data.torbox.torBoxClient
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class DispatchDownloadLinkRefresherTest {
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
    fun aTorBoxJobIsRefreshedByTorBoxAndNoSourceIsAsked() = runBlocking {
        val job = seedTorBoxJob(database)
        // The source branch could serve this asset, so an empty [targets] means it was never asked.
        seedPrimaryLibGenSource()
        val adapter = FakeDownloadSource(SourceId.LIBGEN, DOWNLOAD_CAPABILITIES) {
            SourceResult.Resolved(SourceResolution.Download("https://libgen.li/get.php?md5=wrong"))
        }
        val server = TorBoxServer(linkReply = successEnvelope("\"$TORBOX_LINK\""))

        val refresh = refresher(server, adapter).refresh(job)

        assertEquals(DownloadLinkRefresh.Refreshed(TORBOX_LINK), refresh)
        assertEquals(TORBOX_TORRENT_ID.toString(), server.call("requestdl").query("torrent_id"))
        assertEquals(TORBOX_FILE_ID.toString(), server.call("requestdl").query("file_id"))
        assertTrue(adapter.targets.isEmpty())
    }

    @Test
    fun anHttpJobIsRefreshedFromItsSourceAndTorBoxIsNotCalled() = runBlocking {
        val seeded = seedSourceJob(database)
        val transport = FakeSeedTransport { request ->
            HttpResponse(request.url, 200, emptyMap(), seedFixtureText("libgen/detail_li.html"))
        }
        val server = TorBoxServer()

        val refresh = refresher(server, libGenDownloadAdapter(transport)).refresh(seeded.job)

        assertEquals(
            DownloadLinkRefresh.Refreshed(
                "https://libgen.li/get.php?md5=e0d1e178d828288622b7ee6b8dc4dfbe",
            ),
            refresh,
        )
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun aRefusedTorBoxLinkKeepsItsMessageAndNoSourceIsAsked() = runBlocking {
        val job = seedTorBoxJob(database)
        seedPrimaryLibGenSource()
        val adapter = FakeDownloadSource(SourceId.LIBGEN, DOWNLOAD_CAPABILITIES) {
            SourceResult.Resolved(SourceResolution.Download("https://libgen.li/get.php?md5=wrong"))
        }
        val server = TorBoxServer(linkReply = failureEnvelope("no such torrent"))

        val refresh = refresher(server, adapter).refresh(job)

        assertEquals(DownloadLinkRefresh.Unavailable("no such torrent"), refresh)
        assertTrue(adapter.targets.isEmpty())
        val reloaded = database.downloadJobDao().getById(job.id)!!
        assertEquals(DownloadState.TORBOX_DOWNLOADING, reloaded.state)
        assertEquals(job, reloaded)
    }

    /** The libgen.li occurrence the HTTP branch would read if it were handed the TorBox asset. */
    private suspend fun seedPrimaryLibGenSource() {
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

    private fun refresher(
        server: TorBoxServer,
        adapter: SourceAdapter,
    ): DispatchDownloadLinkRefresher = DispatchDownloadLinkRefresher(
        torbox = TorBoxDownloadLinkRefresher(torBoxClient(server)),
        http = SourceDownloadLinkRefresher(
            resolver = SourceDownloadResolver(database, sourceRegistry(database, adapter)),
        ),
    )

    private companion object {
        val DOWNLOAD_CAPABILITIES = setOf(SourceCapability.SEARCH, SourceCapability.DOWNLOAD)
    }
}
