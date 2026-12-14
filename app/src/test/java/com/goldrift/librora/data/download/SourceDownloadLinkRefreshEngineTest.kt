package com.goldrift.librora.data.download

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.SourceAdapter
import com.goldrift.librora.data.sources.SourceCapability
import com.goldrift.librora.data.sources.SourceResolution
import com.goldrift.librora.data.sources.SourceResolutionTarget
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.torbox.TorBoxJobManager
import com.goldrift.librora.data.torbox.TorBoxServer
import com.goldrift.librora.data.torbox.torBoxClient
import com.goldrift.librora.domain.library.AssetMergeRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The source-backed refresher driven through the real engine, so the wiring is what is proven. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SourceDownloadLinkRefreshEngineTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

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
    fun anExpiredLinkIsResolvedAgainAndTheDownloadCompletes() = runBlocking {
        val seeded = seedSourceJob(database)
        val source = scriptedSource(
            SourceResult.Resolved(SourceResolution.Download(url = EXPIRED_LINK)),
            SourceResult.Resolved(SourceResolution.Download(url = FRESH_LINK)),
        )
        val transport = FakeDownloadTransport { request ->
            when (request.url) {
                EXPIRED_LINK -> streamResponse(status = 403)
                FRESH_LINK -> streamResponse(status = 200, body = bodyStream(BOOK_BYTES))
                else -> error("the engine asked for a link no source handed it")
            }
        }
        val request = requestSource(source).request(seeded.job, size = null)
            ?: error("an HTTP job with a primary occurrence must produce a request")

        val outcome = engine(transport, source).download(request)

        assertEquals(EXPIRED_LINK, request.link)
        assertEquals(DownloadState.COMPLETE, (outcome as DownloadOutcome.Completed).job.state)
        val target = SourceResolutionTarget(
            "e0d1e178d828288622b7ee6b8dc4dfbe",
            "https://libgen.li/edition.php?id=317043",
        )
        assertEquals(listOf(target, target), source.targets)
        assertEquals(listOf(EXPIRED_LINK, FRESH_LINK), transport.requests.map { it.url })
        assertEquals(DownloadState.COMPLETE, job(seeded.job.id).state)
    }

    @Test
    fun aRefreshThatCannotBeResolvedFailsTheJobWithoutThePageUrl() = runBlocking {
        val seeded = seedSourceJob(database)
        val source = scriptedSource(
            SourceResult.Resolved(SourceResolution.Download(url = EXPIRED_LINK)),
            SourceResult.Refused(
                "https://files.test/book.epub?md5=8982350c2a76a8a617d745b98200a544 expired",
            ),
        )
        val transport = FakeDownloadTransport { streamResponse(status = 403) }
        val request = requestSource(source).request(seeded.job, size = null)
            ?: error("an HTTP job with a primary occurrence must produce a request")

        val outcome = engine(transport, source).download(request)

        val failed = outcome as DownloadOutcome.Failed
        assertEquals("DOWNLOAD_LINK_EXPIRED", failed.job.errorCode)
        assertFalse(failed.retryable)
        val target = SourceResolutionTarget(
            "e0d1e178d828288622b7ee6b8dc4dfbe",
            "https://libgen.li/edition.php?id=317043",
        )
        assertEquals(listOf(target, target), source.targets)
        val message = failed.job.errorMessage.orEmpty()
        assertEquals("The source refused to hand over this file.", message)
        assertFalse(message.contains("http"))
        assertFalse(message.contains("?"))
        assertFalse(message.contains("md5="))
    }

    private fun requestSource(adapter: SourceAdapter): SourceDownloadRequestSource =
        SourceDownloadRequestSource(
            resolver = resolver(adapter),
            database = database,
            torbox = TorBoxJobManager(
                torBoxClient(TorBoxServer()),
                database,
                AssetMergeRepository(database),
            ),
            assets = AssetMergeRepository(database),
            now = { NOW },
        )

    private fun engine(transport: DownloadTransport, adapter: SourceAdapter): DownloadEngine =
        DownloadEngine(
            database = database,
            transport = transport,
            files = FileSystemDownloadFiles(temporaryFolder.root),
            writer = FakeDocumentWriter(),
            refresher = SourceDownloadLinkRefresher(resolver(adapter)),
            freeSpace = FreeSpaceProbe { 1_000_000L },
            network = NetworkPolicy { true },
            classifier = testClassifier(),
            validator = publicDnsValidator(),
            now = { NOW },
            sleep = { },
        )

    private fun resolver(adapter: SourceAdapter): SourceDownloadResolver =
        SourceDownloadResolver(database, sourceRegistry(database, adapter))

    private fun scriptedSource(vararg answers: SourceResult): FakeDownloadSource {
        val remaining = answers.toMutableList()
        return FakeDownloadSource(SourceId.LIBGEN, DOWNLOAD_CAPABILITIES) {
            remaining.removeAt(0)
        }
    }

    private suspend fun job(jobId: String) =
        database.downloadJobDao().getById(jobId) ?: error("job $jobId is gone")

    private companion object {
        const val EXPIRED_LINK = "https://files.test/book-1.epub"
        const val FRESH_LINK = "https://files.test/book-2.epub"

        val DOWNLOAD_CAPABILITIES = setOf(SourceCapability.SEARCH, SourceCapability.DOWNLOAD)
    }
}
