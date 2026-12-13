package com.goldrift.librora.data.download

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.ChallengeProvider
import com.goldrift.librora.core.network.ChallengeSignal
import com.goldrift.librora.data.sources.SourceAdapter
import com.goldrift.librora.data.sources.SourceCapability
import com.goldrift.librora.data.sources.SourceResolution
import com.goldrift.librora.data.sources.SourceResolutionTarget
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.core.network.HttpResponse
import com.goldrift.librora.data.extensions.FakeSeedTransport
import com.goldrift.librora.data.extensions.seedFixtureText
import java.time.Duration
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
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
class SourceDownloadRequestSourceTest {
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
    fun aLibGenJobBecomesARequestWithTheMirrorLinkAndTheLibraryName() = runBlocking {
        val seeded = seedSourceJob(database)
        val transport = FakeSeedTransport { request ->
            HttpResponse(request.url, 200, emptyMap(), seedFixtureText("libgen/detail_li.html"))
        }
        val source = source(libGenDownloadAdapter(transport))

        val request = source.request(seeded.job, size = null)

        assertNotNull(request)
        assertEquals(seeded.job.id, request!!.jobId)
        assertEquals(
            "https://libgen.li/get.php?md5=e0d1e178d828288622b7ee6b8dc4dfbe",
            request.link,
        )
        assertEquals("Frank Herbert - Dune (1965) [e0d1e178].epub", request.fileName)
        assertEquals(27_585_735L, request.expectedSize)
        assertEquals(listOf(LIBGEN_EDITION_URL), transport.urls())
        assertEquals(seeded.job, database.downloadJobDao().getById(seeded.job.id))
    }

    @Test
    fun resolutionHeadersRideTheDownloadRequest() = runBlocking {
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

        val request = source(adapter).request(seeded.job, size = null)

        assertEquals(headers, request!!.headers)
    }

    @Test
    fun aProvisionalZLibraryJobIsNamedByItsSourceReferenceAndKeepsNoExactSize() = runBlocking {
        val seeded = seedSourceJob(
            database,
            assetId = "asset-zlib-1",
            jobId = "7c9e6679-7425-40de-944b-e07fc1f90ae7",
            title = "The Left Hand of Darkness",
            author = "Ursula K Le Guin",
            year = 1969,
            hashType = HashType.NONE,
            hashValue = null,
            assetSizeBytes = 1_940_000L,
            sourceId = SourceId.ZLIBRARY,
            sourceRef = "7788108",
            sourceUrl = "https://z-library.sk/book/7788108/abcd12",
        )
        val adapter = FakeDownloadSource(SourceId.ZLIBRARY, DOWNLOAD_CAPABILITIES) {
            SourceResult.Resolved(
                SourceResolution.Download(
                    url = "https://z-library.sk/dl/7788108/epub",
                    fileName = "The Left Hand of Darkness.epub",
                ),
            )
        }

        val request = source(adapter).request(seeded.job, size = null)

        assertNotNull(request)
        assertEquals("https://z-library.sk/dl/7788108/epub", request!!.link)
        assertEquals(
            "Ursula K Le Guin - The Left Hand of Darkness (1969) [7788108].epub",
            request.fileName,
        )
        assertNull(request.expectedSize)
        assertEquals(
            listOf(
                SourceResolutionTarget("7788108", "https://z-library.sk/book/7788108/abcd12"),
            ),
            adapter.targets,
        )
    }

    @Test
    fun aRefusedLinkFailsTheJobWithoutThePageUrl() = runBlocking {
        val seeded = seedSourceJob(database)
        val adapter = FakeDownloadSource(SourceId.LIBGEN, DOWNLOAD_CAPABILITIES) {
            SourceResult.Refused(
                "request to https://libgen.li/get.php?md5=$LIBGEN_MD5&key=QQQIHBCT9YEUQDIA refused",
            )
        }

        assertNull(source(adapter).request(seeded.job, size = null))

        val failed = database.downloadJobDao().getById(seeded.job.id)!!
        assertEquals(DownloadState.FAILED, failed.state)
        assertEquals("SOURCE_REFUSED", failed.errorCode)
        assertEquals("The source refused to hand over this file.", failed.errorMessage)
        assertFalse(failed.errorMessage.orEmpty().contains("http"))
        assertFalse(failed.errorMessage.orEmpty().contains("?"))
        assertFalse(failed.errorMessage.orEmpty().contains("QQQIHBCT9YEUQDIA"))
        assertNull(failed.nextAttemptAt)
        assertEquals(NOW, failed.updatedAt)
    }

    @Test
    fun aSourceThatNeverAnswersTimesOutAndFailsTheJob() = runTest {
        val seeded = seedSourceJob(database)
        val adapter = FakeDownloadSource(SourceId.LIBGEN, DOWNLOAD_CAPABILITIES) {
            delay(Long.MAX_VALUE)
            error("unreachable")
        }

        assertNull(source(adapter).request(seeded.job, size = null))

        val failed = database.downloadJobDao().getById(seeded.job.id)!!
        assertEquals(DownloadState.FAILED, failed.state)
        assertEquals("SOURCE_TIMEOUT", failed.errorCode)
        assertEquals("The source took too long to hand over the file.", failed.errorMessage)
        assertNull(failed.nextAttemptAt)
    }

    @Test
    fun aJobWithoutAPrimarySourceFailsWithoutAskingAnySource() = runBlocking {
        val seeded = seedSourceJob(database, isPrimary = false)
        val adapter = FakeDownloadSource(SourceId.LIBGEN, DOWNLOAD_CAPABILITIES) {
            error("A source without a primary occurrence must not be asked")
        }

        assertNull(source(adapter).request(seeded.job, size = null))

        val failed = database.downloadJobDao().getById(seeded.job.id)!!
        assertEquals(DownloadState.FAILED, failed.state)
        assertEquals("SOURCE_NO_PRIMARY", failed.errorCode)
        assertEquals(
            "This download has no source to resolve the file from.",
            failed.errorMessage,
        )
        assertTrue(adapter.targets.isEmpty())
    }

    @Test
    fun aBlockedResolutionFailsTheJobForAHumanCheck() = runBlocking {
        val seeded = seedSourceJob(database)
        val adapter = FakeDownloadSource(SourceId.LIBGEN, DOWNLOAD_CAPABILITIES) {
            SourceResult.Blocked(
                ChallengeSignal(ChallengeProvider.DIAMWALL, "diamwall", solvable = true),
            )
        }
        assertFailure(
            seeded,
            adapter,
            "SOURCE_BLOCKED",
            "The source asked for a human check before it hands over the file.",
        )
    }

    @Test
    fun aRateLimitedResolutionFailsTheJobWithARetryMessage() = runBlocking {
        val seeded = seedSourceJob(database)
        val adapter = FakeDownloadSource(SourceId.LIBGEN, DOWNLOAD_CAPABILITIES) {
            SourceResult.RateLimited(Duration.ofSeconds(30))
        }
        assertFailure(
            seeded,
            adapter,
            "SOURCE_RATE_LIMITED",
            "The source is rate limiting requests. Try again later.",
        )
    }

    @Test
    fun anErrorResolutionFailsTheJobWithoutTheCauseText() = runBlocking {
        val seeded = seedSourceJob(database)
        val adapter = FakeDownloadSource(SourceId.LIBGEN, DOWNLOAD_CAPABILITIES) {
            SourceResult.Error(
                IllegalStateException("connect to https://libgen.li/index.php?req=dune"),
            )
        }

        assertFailure(
            seeded,
            adapter,
            "SOURCE_ERROR",
            "The source could not provide the file.",
        )
        val failed = database.downloadJobDao().getById(seeded.job.id)!!
        assertFalse(failed.errorMessage.orEmpty().contains("libgen.li"))
    }

    @Test
    fun aTorBoxJobIsNotResolvedFromASource() = runBlocking {
        val seeded = seedSourceJob(database, kind = DownloadKind.TORBOX)
        val adapter = FakeDownloadSource(SourceId.LIBGEN, DOWNLOAD_CAPABILITIES) {
            error("An HTTP source must not answer for a TorBox job")
        }

        assertNull(source(adapter).request(seeded.job, size = null))

        assertTrue(adapter.targets.isEmpty())
        val job = database.downloadJobDao().getById(seeded.job.id)!!
        assertEquals(seeded.job, job)
    }

    private suspend fun assertFailure(
        seeded: SeededSourceJob,
        adapter: SourceAdapter,
        code: String,
        message: String,
    ) {
        assertNull(source(adapter).request(seeded.job, size = null))
        val failed = database.downloadJobDao().getById(seeded.job.id)!!
        assertEquals(DownloadState.FAILED, failed.state)
        assertEquals(code, failed.errorCode)
        assertEquals(message, failed.errorMessage)
        assertNull(failed.nextAttemptAt)
    }

    private fun source(adapter: SourceAdapter): SourceDownloadRequestSource =
        SourceDownloadRequestSource(
            resolver = SourceDownloadResolver(database, sourceRegistry(database, adapter)),
            database = database,
            now = { NOW },
        )

    private companion object {
        val DOWNLOAD_CAPABILITIES = setOf(SourceCapability.SEARCH, SourceCapability.DOWNLOAD)
    }
}
