package com.goldrift.librora.data.download

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.network.DnsResolver
import com.goldrift.librora.core.network.SourceUrlValidator
import java.io.File
import java.net.InetAddress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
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
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class DownloadEngineTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var database: LibroraDatabase
    private val sleeps = mutableListOf<Long>()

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
    fun aResumeSendsTheRestOfTheRangeAndAppendsIt() = runBlocking {
        seedJob(database, resumeByte = 12L, etag = "\"v1\"")
        partFile().writeBytes(BOOK_BYTES.copyOf(12))
        val transport = FakeDownloadTransport {
            streamResponse(
                status = 206,
                headers = mapOf("ETag" to "\"v1\"", "Content-Length" to "23"),
                body = bodyStream(BOOK_BYTES.copyOfRange(12, BOOK_BYTES.size)),
            )
        }
        val writer = FakeDocumentWriter()

        val outcome = engine(transport, writer).download(downloadRequest(expectedSize = 35L))

        val request = transport.requests.single()
        assertEquals("bytes=12-", request.headers["Range"])
        assertEquals("\"v1\"", request.headers["If-Range"])
        assertTrue(outcome is DownloadOutcome.Completed)
        assertTrue(BOOK_BYTES.contentEquals(writer.writtenBytes))
        assertEquals(BOOK_NAME, writer.requests.single().fileName)
        assertFalse(partFile().exists())
        val asset = database.assetDao().getById(ASSET_ID)!!
        assertEquals(DOC_URI, asset.localUri)
        assertEquals(LocalState.READY, asset.localState)
        assertEquals(BOOK_MD5, asset.fileMd5)
        assertEquals(BOOK_SHA256, asset.fileSha256)
        assertEquals(35L, asset.sizeBytes)
        val job = job(JOB_ID)
        assertEquals(DownloadState.COMPLETE, job.state)
        assertNull(job.resumeByte)
    }

    @Test
    fun responseValidatorsAreRedactedBeforeTheyArePersisted() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport {
            streamResponse(
                headers = mapOf(
                    "ETag" to "\"https://dl.test/requestdl?token=SECRETR\"",
                    "Last-Modified" to "Bearer SECRETB c_token=SECRETC",
                ),
            )
        }

        val outcome = engine(transport).download(downloadRequest())

        assertTrue(outcome is DownloadOutcome.Completed)
        val job = job(JOB_ID)
        assertEquals("\"https://dl.test/requestdl?token=[redacted]\"", job.etag)
        assertEquals("Bearer [redacted] c_token=[redacted]", job.lastModified)
    }

    @Test
    fun a416MeansThePartIsAlreadyComplete() = runBlocking {
        seedJob(database, resumeByte = 35L)
        partFile().writeBytes(BOOK_BYTES)
        val transport = FakeDownloadTransport { streamResponse(status = 416) }
        val writer = FakeDocumentWriter()

        val outcome = engine(transport, writer).download(downloadRequest(expectedSize = 35L))

        assertTrue(outcome is DownloadOutcome.Completed)
        assertTrue(BOOK_BYTES.contentEquals(writer.writtenBytes))
        assertFalse(partFile().exists())
    }

    @Test
    fun a200AnswerToARangedRequestRestartsFromZero() = runBlocking {
        seedJob(database, resumeByte = 10L)
        partFile().writeBytes(BOOK_BYTES.copyOf(10))
        val transport = FakeDownloadTransport { streamResponse(status = 200) }
        val writer = FakeDocumentWriter()

        val outcome = engine(transport, writer).download(downloadRequest(expectedSize = 35L))

        assertTrue(outcome is DownloadOutcome.Completed)
        assertEquals("bytes=10-", transport.requests.single().headers["Range"])
        assertTrue(BOOK_BYTES.contentEquals(writer.writtenBytes))
    }

    @Test
    fun aStaleTailFromAKilledProcessIsDroppedOnResume() = runBlocking {
        seedJob(database, resumeByte = 12L)
        // A process that died mid-chunk leaves bytes Room does not count.
        partFile().writeBytes(BOOK_BYTES + byteArrayOf(1, 2, 3, 4, 5))
        val transport = FakeDownloadTransport {
            streamResponse(
                status = 206,
                body = bodyStream(BOOK_BYTES.copyOfRange(12, BOOK_BYTES.size)),
            )
        }
        val writer = FakeDocumentWriter()

        val outcome = engine(transport, writer).download(downloadRequest(expectedSize = 35L))

        assertTrue(outcome is DownloadOutcome.Completed)
        assertTrue(BOOK_BYTES.contentEquals(writer.writtenBytes))
    }

    @Test
    fun aTruncatedBodyIsRetriedFromTheLastCountedByte() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport { request ->
            if (request.headers["Range"] == null) {
                streamResponse(status = 200, body = truncatingStream(BOOK_BYTES, keep = 12))
            } else {
                streamResponse(
                    status = 206,
                    body = bodyStream(BOOK_BYTES.copyOfRange(12, BOOK_BYTES.size)),
                )
            }
        }
        val writer = FakeDocumentWriter()

        val outcome = engine(transport, writer).download(downloadRequest(expectedSize = 35L))

        assertTrue(outcome is DownloadOutcome.Completed)
        assertEquals("bytes=12-", transport.requests[1].headers["Range"])
        assertEquals(listOf(100L), sleeps)
        assertTrue(BOOK_BYTES.contentEquals(writer.writtenBytes))
    }

    @Test
    fun a429WithRetryAfterBacksOffAndRecordsTheNextAttempt() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport {
            streamResponse(
                status = 429,
                headers = mapOf("Retry-After" to "60"),
                body = bodyStream("slow down".toByteArray()),
            )
        }

        val outcome = engine(transport).download(downloadRequest(expectedSize = 35L))

        assertTrue(outcome is DownloadOutcome.Failed)
        assertEquals(listOf(60_000L, 60_000L, 60_000L, 60_000L), sleeps)
        assertEquals(5, transport.requests.size)
        val job = job(JOB_ID)
        assertEquals(5, job.attempts)
        assertEquals(NOW + 60_000L, job.nextAttemptAt)
        assertEquals("DOWNLOAD_NETWORK", job.errorCode)
    }

    @Test
    fun a503WithoutAChallengeMarkerIsRetried() = runBlocking {
        seedJob(database)
        var calls = 0
        val transport = FakeDownloadTransport {
            calls++
            if (calls == 1) {
                streamResponse(status = 503, body = bodyStream("busy".toByteArray()))
            } else {
                streamResponse(status = 200)
            }
        }

        val outcome = engine(transport).download(downloadRequest(expectedSize = 35L))

        assertTrue(outcome is DownloadOutcome.Completed)
        assertEquals(listOf(100L), sleeps)
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun a503WithAChallengeMarkerIsAChallenge() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport {
            streamResponse(status = 503, body = bodyStream("<title>Just a moment...</title>".toByteArray()))
        }

        val outcome = engine(transport).download(downloadRequest(expectedSize = 35L))

        assertEquals("DOWNLOAD_CHALLENGE", (outcome as DownloadOutcome.Failed).job.errorCode)
        assertEquals(emptyList<Long>(), sleeps)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun a403ThatIsAChallengeIsNotAPermanentFailure() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport {
            streamResponse(status = 403, body = bodyStream("<title>Just a moment...</title>".toByteArray()))
        }
        val refresher = RecordingRefresher(DownloadLinkRefresh.Unavailable("The download link stopped working."))

        val outcome = engine(transport, refresher = refresher).download(downloadRequest())

        assertEquals("DOWNLOAD_CHALLENGE", (outcome as DownloadOutcome.Failed).job.errorCode)
        assertEquals(0, refresher.calls)
    }

    @Test
    fun aPermanent403ReplacesTheExpiredLink() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport { streamResponse(status = 403) }
        val refresher = RecordingRefresher(
            DownloadLinkRefresh.Unavailable("The download link stopped working."),
        )

        val outcome = engine(transport, refresher = refresher).download(downloadRequest())

        val failed = outcome as DownloadOutcome.Failed
        assertEquals("DOWNLOAD_LINK_EXPIRED", failed.job.errorCode)
        assertFalse(failed.retryable)
        assertEquals(1, refresher.calls)
    }

    @Test
    fun theLinkIsRefreshedAtMostTwice() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport { streamResponse(status = 403) }
        val refresher = RecordingRefresher(DownloadLinkRefresh.Refreshed("$LINK?refreshed=1"))

        val outcome = engine(transport, refresher = refresher).download(downloadRequest())

        assertEquals("DOWNLOAD_HTTP_403", (outcome as DownloadOutcome.Failed).job.errorCode)
        assertEquals(2, refresher.calls)
        assertEquals(3, transport.requests.size)
    }

    @Test
    fun a404IsPermanentAndNotRefreshed() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport { streamResponse(status = 404) }
        val refresher = RecordingRefresher(DownloadLinkRefresh.Refreshed("$LINK?refreshed=1"))

        val outcome = engine(transport, refresher = refresher).download(downloadRequest())

        val failed = outcome as DownloadOutcome.Failed
        assertEquals("DOWNLOAD_HTTP_404", failed.job.errorCode)
        assertEquals(0, refresher.calls)
        assertEquals(1, transport.requests.size)
        assertEquals(emptyList<Long>(), sleeps)
        assertEquals(1, job(JOB_ID).attempts)
    }

    @Test
    fun aChecksumMismatchFailsAndKeepsThePart() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport { streamResponse(status = 200) }
        val writer = FakeDocumentWriter()

        val outcome = engine(transport, writer)
            .download(downloadRequest(expectedSha256 = "00".repeat(32)))

        assertEquals("DOWNLOAD_CHECKSUM_MISMATCH", (outcome as DownloadOutcome.Failed).job.errorCode)
        assertTrue(partFile().exists())
        assertTrue(writer.requests.isEmpty())
    }

    @Test
    fun aSizeMismatchFailsAndKeepsThePart() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport { streamResponse(status = 200) }

        val outcome = engine(transport).download(downloadRequest(expectedSize = 4_096L))

        assertEquals("DOWNLOAD_SIZE_MISMATCH", (outcome as DownloadOutcome.Failed).job.errorCode)
        assertTrue(partFile().exists())
    }

    @Test
    fun cancelDropsThePart() = runBlocking {
        seedJob(database)
        lateinit var subject: DownloadEngine
        val transport = FakeDownloadTransport {
            streamResponse(
                status = 200,
                body = trickleStream(BOOK_BYTES) { count -> if (count == 7) subject.cancel(JOB_ID) },
            )
        }
        subject = engine(transport)

        val outcome = subject.download(downloadRequest(expectedSize = 35L))

        assertTrue(outcome is DownloadOutcome.Cancelled)
        assertFalse(partFile().exists())
        assertEquals(DownloadState.CANCELLED, job(JOB_ID).state)
    }

    @Test
    fun pauseKeepsThePartAndARestartResumesIt() = runBlocking {
        seedJob(database)
        lateinit var subject: DownloadEngine
        var pausedAt = 0L
        val transport = FakeDownloadTransport { request ->
            if (request.headers["Range"] == null) {
                streamResponse(
                    status = 200,
                    body = trickleStream(BOOK_BYTES) { count ->
                        if (count == 10) {
                            pausedAt = count.toLong()
                            subject.pause(JOB_ID)
                        }
                    },
                )
            } else {
                streamResponse(
                    status = 206,
                    body = bodyStream(BOOK_BYTES.copyOfRange(pausedAt.toInt(), BOOK_BYTES.size)),
                )
            }
        }
        val writer = FakeDocumentWriter()
        subject = engine(transport, writer)

        val paused = subject.download(downloadRequest(expectedSize = 35L))

        assertTrue(paused is DownloadOutcome.Paused)
        assertEquals(10L, partFile().length())
        assertEquals(10L, job(JOB_ID).resumeByte)

        val resumed = subject.download(downloadRequest(expectedSize = 35L))

        assertTrue(resumed is DownloadOutcome.Completed)
        assertEquals("bytes=$pausedAt-", transport.requests[1].headers["Range"])
        assertTrue(BOOK_BYTES.contentEquals(writer.writtenBytes))
    }

    @Test
    fun aSafeWriteThenAFailedRoomCommitRemovesTheDocument() = runBlocking {
        seedJob(database)
        database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_asset_update BEFORE UPDATE ON asset " +
                "BEGIN SELECT RAISE(ABORT, 'disk full'); END",
        )
        val transport = FakeDownloadTransport { streamResponse(status = 200) }
        val writer = FakeDocumentWriter()

        val outcome = engine(transport, writer).download(downloadRequest(expectedSize = 35L))

        assertEquals("DOWNLOAD_COMMIT_FAILED", (outcome as DownloadOutcome.Failed).job.errorCode)
        assertEquals("The download could not be saved to the library.", job(JOB_ID).errorMessage)
        assertEquals(listOf(DOC_URI), writer.deleted)
        assertTrue(partFile().exists())
        val asset = database.assetDao().getById(ASSET_ID)!!
        assertNull(asset.localUri)
        assertEquals(LocalState.REMOTE, asset.localState)
        assertEquals(DownloadState.FAILED, job(JOB_ID).state)
    }

    @Test
    fun aFailedSafeWriteKeepsThePartForARetry() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport { streamResponse(status = 200) }
        val writer = FakeDocumentWriter { SafeDocumentResult.Failed("The download folder is gone.") }

        val outcome = engine(transport, writer).download(downloadRequest(expectedSize = 35L))

        val failed = outcome as DownloadOutcome.Failed
        assertEquals("DOWNLOAD_SAF_WRITE_FAILED", failed.job.errorCode)
        assertTrue(failed.retryable)
        assertEquals(NOW + 5_000L, failed.job.nextAttemptAt)
        assertTrue(partFile().exists())
        assertTrue(writer.deleted.isEmpty())
        assertNull(database.assetDao().getById(ASSET_ID)!!.localUri)
    }

    @Test
    fun aRevokedLibraryFolderFailsTheJobAndKeepsThePart() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport { streamResponse(status = 200) }
        val writer = FakeDocumentWriter {
            SafeDocumentResult.Revoked("The library folder is not available. Choose it again in Settings.")
        }

        val outcome = engine(transport, writer).download(downloadRequest(expectedSize = 35L))

        val failed = outcome as DownloadOutcome.Failed
        assertEquals("DOWNLOAD_SAF_FOLDER_REVOKED", failed.job.errorCode)
        assertFalse(failed.retryable)
        assertTrue(partFile().exists())
        assertEquals(DownloadState.FAILED, job(JOB_ID).state)
        assertNull(database.assetDao().getById(ASSET_ID)!!.localUri)
    }

    @Test
    fun alreadyReadyContentIsLinkedWithoutTheNetwork() = runBlocking {
        seedJob(database, localUri = DOC_URI, localState = LocalState.READY)
        val transport = FakeDownloadTransport { error("no network expected") }

        val outcome = engine(transport).download(downloadRequest(expectedSize = 35L))

        assertTrue(outcome is DownloadOutcome.Linked)
        assertTrue(transport.requests.isEmpty())
        assertFalse(partFile().exists())
        assertEquals(DownloadState.COMPLETE, job(JOB_ID).state)
    }

    @Test
    fun aSecondCallForTheSameContentKeyIsRefused() = runTest {
        seedJob(database)
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val transport = FakeDownloadTransport {
            entered.complete(Unit)
            gate.await()
            streamResponse(status = 200)
        }
        val subject = engine(transport)

        val first = async { subject.download(downloadRequest(expectedSize = 35L)) }
        entered.await()

        assertEquals(
            DownloadOutcome.Refused(DownloadRefusal.ALREADY_RUNNING),
            subject.download(downloadRequest(expectedSize = 35L)),
        )

        gate.complete(Unit)
        assertTrue(first.await() is DownloadOutcome.Completed)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun notEnoughFreeSpaceStartsNoDownload() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport { error("no network expected") }

        val outcome = engine(transport, availableBytes = 34L)
            .download(downloadRequest(expectedSize = 35L))

        assertEquals("DOWNLOAD_NO_SPACE", (outcome as DownloadOutcome.Failed).job.errorCode)
        assertTrue(transport.requests.isEmpty())
        assertFalse(partFile().exists())
    }

    @Test
    fun theWifiOnlySettingRefusesToStartOnAnotherNetwork() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport { error("no network expected") }

        val outcome = engine(transport, wifi = false)
            .download(downloadRequest(expectedSize = 35L, wifiOnly = true))

        assertEquals("DOWNLOAD_WIFI_ONLY", (outcome as DownloadOutcome.Failed).job.errorCode)
        assertTrue(transport.requests.isEmpty())
        assertFalse(partFile().exists())
    }

    @Test
    fun anUnsafeOrMismatchedFileNameIsRejectedBeforeAnyRequest() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport { error("no network expected") }

        val outcomes = listOf("../escape.epub", "Dune.zip", "Dune").map { name ->
            engine(transport).download(downloadRequest(fileName = name)).let {
                (it as DownloadOutcome.Failed).job.errorCode
            }
        }

        assertEquals(
            listOf("DOWNLOAD_UNSAFE_NAME", "DOWNLOAD_UNSAFE_NAME", "DOWNLOAD_UNSAFE_NAME"),
            outcomes,
        )
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun aRedirectOnTheSameHostIsFollowed() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport { request ->
            if (request.url == LINK) {
                streamResponse(
                    status = 302,
                    headers = mapOf("Location" to "https://mirror.test/book.epub"),
                )
            } else {
                streamResponse(status = 200)
            }
        }

        val outcome = engine(transport, validator = publicDnsValidator())
            .download(downloadRequest(expectedSize = 35L))

        assertTrue(outcome is DownloadOutcome.Completed)
        assertEquals("https://mirror.test/book.epub", transport.requests[1].url)
    }

    @Test
    fun linkHeadersRideTheFirstHopOnlyNotARedirectToAnotherHost() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport { request ->
            if (request.url == LINK) {
                streamResponse(
                    status = 302,
                    headers = mapOf("Location" to "https://mirror.test/book.epub"),
                )
            } else {
                streamResponse(status = 200)
            }
        }
        val cookie = mapOf("Cookie" to "c_token=abc123; c_time=1")

        val outcome = engine(transport, validator = publicDnsValidator())
            .download(downloadRequest(expectedSize = 35L, headers = cookie))

        assertTrue(outcome is DownloadOutcome.Completed)
        assertEquals(cookie, transport.requests[0].headers)
        assertEquals(emptyMap<String, String>(), transport.requests[1].headers)
    }

    @Test
    fun aChallengeMarkerDeepInTheBodyIsStillAChallenge() = runBlocking {
        seedJob(database)
        // Proof-of-work markers can sit past 6 KB into the page (config-array strings), beyond
        // a shallow probe. Padding puts c_token=/c_time= there on purpose.
        val body = "<title>Checking your browser ...</title>" +
            "x".repeat(6_000) +
            "c_token= c_time= js_sha1_no_node_js"
        val transport = FakeDownloadTransport {
            streamResponse(status = 503, body = bodyStream(body.toByteArray()))
        }

        val outcome = engine(transport).download(downloadRequest(expectedSize = 35L))

        assertEquals("DOWNLOAD_CHALLENGE", (outcome as DownloadOutcome.Failed).job.errorCode)
        assertEquals(emptyList<Long>(), sleeps)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun refreshedLinkHeadersRideTheNewFirstHop() = runBlocking {
        seedJob(database)
        var calls = 0
        val transport = FakeDownloadTransport {
            calls++
            if (calls == 1) streamResponse(status = 403) else streamResponse(status = 200)
        }
        val refreshedHeaders = mapOf("Cookie" to "c_token=fresh; c_time=2")
        val refresher = RecordingRefresher(
            DownloadLinkRefresh.Refreshed("$LINK?refreshed=1", refreshedHeaders),
        )

        val outcome = engine(transport, refresher = refresher)
            .download(downloadRequest(expectedSize = 35L, headers = mapOf("Cookie" to "c_token=stale; c_time=1")))

        assertTrue(outcome is DownloadOutcome.Completed)
        assertEquals(mapOf("Cookie" to "c_token=stale; c_time=1"), transport.requests[0].headers)
        assertEquals(refreshedHeaders, transport.requests[1].headers)
    }

    @Test
    fun aChallengeMarkerSpreadAcrossShortReadsIsStillAChallenge() = runBlocking {
        seedJob(database)
        val body = "<title>Checking your browser ...</title>" +
            "x".repeat(6_000) +
            "c_token= c_time= js_sha1_no_node_js"
        val transport = FakeDownloadTransport {
            streamResponse(status = 503, body = shortReadStream(body.toByteArray()))
        }

        val outcome = engine(transport).download(downloadRequest(expectedSize = 35L))

        assertEquals("DOWNLOAD_CHALLENGE", (outcome as DownloadOutcome.Failed).job.errorCode)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun aRedirectToAPrivateHostIsRefused() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport {
            streamResponse(
                status = 302,
                headers = mapOf("Location" to "https://private.test/book.epub"),
            )
        }
        val validator = SourceUrlValidator(
            DnsResolver { host ->
                if (host == "private.test") listOf(InetAddress.getByName("10.0.0.5")) else listOf(PUBLIC_ADDRESS)
            },
        )

        val outcome = engine(transport, validator = validator).download(downloadRequest())

        assertEquals("DOWNLOAD_UNSAFE_LINK", (outcome as DownloadOutcome.Failed).job.errorCode)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun aFirstHopHostResolvingToAPrivateAddressIsRefusedBeforeAnyRequest() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport { streamResponse(status = 200) }
        val validator = SourceUrlValidator(DnsResolver { listOf(InetAddress.getByName("10.0.0.5")) })

        val outcome = engine(transport, validator = validator).download(downloadRequest())

        assertEquals("DOWNLOAD_UNSAFE_LINK", (outcome as DownloadOutcome.Failed).job.errorCode)
        assertEquals(0, transport.requests.size)
    }

    @Test
    fun aFirstHopHttpLinkIsRefusedBeforeAnyRequest() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport { streamResponse(status = 200) }

        val outcome = engine(transport, validator = publicDnsValidator())
            .download(downloadRequest(link = "http://download.test/book.epub"))

        assertEquals("DOWNLOAD_UNSAFE_LINK", (outcome as DownloadOutcome.Failed).job.errorCode)
        assertEquals(0, transport.requests.size)
    }

    @Test
    fun aTokenInAFailureMessageNeverReachesTheRow() = runBlocking {
        seedJob(database)
        val presigned = "https://store.torbox.test/requestdl?token=SECRET-TOKEN&torrent_id=42"
        val transport = FakeDownloadTransport { streamResponse(status = 403) }
        val refresher = RecordingRefresher(
            DownloadLinkRefresh.Unavailable("The link $presigned is no longer valid."),
        )

        val outcome = engine(transport, refresher = refresher).download(downloadRequest())

        val failed = outcome as DownloadOutcome.Failed
        val stored = job(JOB_ID)
        assertFalse(stored.toString().contains("SECRET-TOKEN"))
        assertFalse(failed.job.errorMessage.orEmpty().contains("SECRET-TOKEN"))
        assertTrue(stored.errorMessage.orEmpty().contains("[redacted]"))
    }

    @Test
    fun aCancelledCoroutineLeavesAPartRoomStillAgreesWith() = runTest {
        seedJob(database)
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val transport = FakeDownloadTransport {
            streamResponse(status = 200, body = truncatingStream(BOOK_BYTES, keep = 12))
        }
        val subject = engine(transport, sleep = {
            entered.complete(Unit)
            gate.await()
        })

        val download = launch { subject.download(downloadRequest(expectedSize = 35L)) }
        entered.await()
        download.cancel()
        download.join()

        assertEquals(12L, partFile().length())
        val job = job(JOB_ID)
        assertEquals(DownloadState.PAUSED, job.state)
        assertEquals(12L, job.resumeByte)
    }

    @Test
    fun eachPersistedChunkIsReportedToTheCaller() = runBlocking {
        seedJob(database)
        val reported = mutableListOf<Pair<Long, DownloadState>>()

        val outcome = engine(FakeDownloadTransport { streamResponse(status = 200) })
            .download(downloadRequest(expectedSize = 35L)) { job ->
                reported += (job.bytesDownloaded ?: 0L) to job.state
            }

        assertTrue(outcome is DownloadOutcome.Completed)
        assertEquals(listOf(35L to DownloadState.DEVICE_DOWNLOADING), reported)
    }

    private fun engine(
        transport: DownloadTransport,
        writer: SafeDocumentWriter = FakeDocumentWriter(),
        refresher: DownloadLinkRefresher = DownloadLinkRefresher.None,
        availableBytes: Long = 1_000_000L,
        wifi: Boolean = true,
        validator: SourceUrlValidator = publicDnsValidator(),
        sleep: (suspend (Long) -> Unit)? = null,
    ): DownloadEngine = DownloadEngine(
        database = database,
        transport = transport,
        files = FileSystemDownloadFiles(temporaryFolder.root),
        writer = writer,
        refresher = refresher,
        freeSpace = FreeSpaceProbe { availableBytes },
        network = NetworkPolicy { wifi },
        classifier = testClassifier(),
        validator = validator,
        now = { NOW },
        sleep = sleep ?: { millis -> sleeps += millis },
    )

    private fun partFile(): File = partFileOf(temporaryFolder.root)

    private suspend fun job(jobId: String): DownloadJob =
        database.downloadJobDao().getById(jobId) ?: error("job $jobId is gone")

    private class RecordingRefresher(
        private val outcome: DownloadLinkRefresh,
    ) : DownloadLinkRefresher {
        var calls = 0

        override suspend fun refresh(job: DownloadJob): DownloadLinkRefresh {
            calls++
            return outcome
        }
    }
}
