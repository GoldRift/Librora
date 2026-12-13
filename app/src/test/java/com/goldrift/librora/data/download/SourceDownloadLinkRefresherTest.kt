package com.goldrift.librora.data.download

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.SourceAdapter
import com.goldrift.librora.data.sources.SourceCapability
import com.goldrift.librora.data.sources.SourceResolution
import com.goldrift.librora.data.sources.SourceResolutionTarget
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.core.network.HttpResponse
import com.goldrift.librora.data.extensions.FakeSeedTransport
import com.goldrift.librora.data.extensions.seedFixtureText
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SourceDownloadLinkRefresherTest {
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
    fun aLibGenJobIsResolvedAgainFromTheEditionPage() = runBlocking {
        val seeded = seedSourceJob(database)
        val transport = FakeSeedTransport { request ->
            HttpResponse(request.url, 200, emptyMap(), seedFixtureText("libgen/detail_li.html"))
        }

        val refresh = refresher(libGenDownloadAdapter(transport)).refresh(seeded.job)

        assertEquals(
            DownloadLinkRefresh.Refreshed(
                "https://libgen.li/get.php?md5=e0d1e178d828288622b7ee6b8dc4dfbe",
            ),
            refresh,
        )
        assertEquals(listOf(LIBGEN_EDITION_URL), transport.urls())
    }

    @Test
    fun theRefresherAsksTheAdapterForThePrimaryOccurrenceOnly() = runBlocking {
        val seeded = seedSourceJob(database)
        val headers = mapOf("Cookie" to "c_token=abc123; c_time=1")
        val adapter = FakeDownloadSource(SourceId.LIBGEN, DOWNLOAD_CAPABILITIES) {
            SourceResult.Resolved(
                SourceResolution.Download(
                    url = "https://libgen.li/get.php?md5=e0d1e178d828288622b7ee6b8dc4dfbe",
                    headers = headers,
                ),
            )
        }

        val refresh = refresher(adapter).refresh(seeded.job)

        assertEquals(
            DownloadLinkRefresh.Refreshed(
                "https://libgen.li/get.php?md5=e0d1e178d828288622b7ee6b8dc4dfbe",
                headers,
            ),
            refresh,
        )
        assertEquals(
            listOf(
                SourceResolutionTarget(
                    "e0d1e178d828288622b7ee6b8dc4dfbe",
                    "https://libgen.li/edition.php?id=317043",
                ),
            ),
            adapter.targets,
        )
    }

    @Test
    fun aRefusedRefreshCarriesNoPageUrlOrQueryString() = runBlocking {
        val seeded = seedSourceJob(database)
        val adapter = FakeDownloadSource(SourceId.LIBGEN, DOWNLOAD_CAPABILITIES) {
            SourceResult.Refused(
                "request to https://libgen.li/get.php?md5=$LIBGEN_MD5&key=QQQIHBCT9YEUQDIA refused",
            )
        }

        val refresh = refresher(adapter).refresh(seeded.job)

        assertEquals(
            DownloadLinkRefresh.Unavailable("The source refused to hand over this file."),
            refresh,
        )
        val message = (refresh as DownloadLinkRefresh.Unavailable).message
        assertFalse(message.contains("http"))
        assertFalse(message.contains("?"))
        assertFalse(message.contains("QQQIHBCT9YEUQDIA"))
    }

    @Test
    fun aJobWithoutAPrimaryOccurrenceIsUnavailableWithoutAskingAnySource() = runBlocking {
        val seeded = seedSourceJob(database, isPrimary = false)
        val adapter = FakeDownloadSource(SourceId.LIBGEN, DOWNLOAD_CAPABILITIES) {
            error("A source without a primary occurrence must not be asked")
        }

        val refresh = refresher(adapter).refresh(seeded.job)

        assertEquals(
            DownloadLinkRefresh.Unavailable(
                "This download has no source to resolve the file from.",
            ),
            refresh,
        )
        assertTrue(adapter.targets.isEmpty())
    }

    @Test
    fun aTorBoxJobIsNotRefreshedFromASource() = runBlocking {
        val seeded = seedSourceJob(database, kind = DownloadKind.TORBOX)
        val adapter = FakeDownloadSource(SourceId.LIBGEN, DOWNLOAD_CAPABILITIES) {
            error("An HTTP source must not answer for a TorBox job")
        }

        val refresh = refresher(adapter).refresh(seeded.job)

        assertEquals(
            DownloadLinkRefresh.Unavailable("This download does not come from a source page."),
            refresh,
        )
        assertTrue(adapter.targets.isEmpty())
    }

    private fun refresher(adapter: SourceAdapter): SourceDownloadLinkRefresher =
        SourceDownloadLinkRefresher(
            resolver = SourceDownloadResolver(database, sourceRegistry(database, adapter)),
        )

    private companion object {
        val DOWNLOAD_CAPABILITIES = setOf(SourceCapability.SEARCH, SourceCapability.DOWNLOAD)
    }
}
