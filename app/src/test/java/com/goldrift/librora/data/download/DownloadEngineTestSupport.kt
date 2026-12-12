package com.goldrift.librora.data.download

import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.network.HttpRequest
import com.goldrift.librora.core.network.ResponseClassifier
import com.goldrift.librora.core.network.RetryPolicy
import com.goldrift.librora.core.network.SourceUrlValidator
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.UnknownHostException

internal const val WORK_ID = "work-1"
internal const val ASSET_ID = "asset-1"
internal const val JOB_ID = "job-1"
internal const val DOC_URI = "content://com.android.providers.downloads.documents/document/42"
internal const val LINK = "https://download.test/book.epub"
internal const val NOW = 1_000_000L
internal const val BOOK_MD5 = "8982350c2a76a8a617d745b98200a544"
internal const val BOOK_SHA256 =
    "b00ed7f37fea9e2689b575598c0286740eba5ccff7594b42a57aa1db077cecc7"

/** "PK\u0003\u0004Librora download engine fixture": a 35-byte EPUB-shaped payload. */
internal val BOOK_BYTES: ByteArray = "PK\u0003\u0004Librora download engine fixture".toByteArray()

internal val BOOK_NAME = "Frank Herbert - Dune (1965) [8982350c].epub"

internal fun testClassifier(): ResponseClassifier = ResponseClassifier(
    retryPolicy = RetryPolicy(
        maxAttempts = 5,
        baseDelayMillis = 100L,
        maxDelayMillis = 1_000L,
        random = { 1.0 },
    ),
    nowMillis = { NOW },
)

internal fun downloadRequest(
    link: String = LINK,
    fileName: String = BOOK_NAME,
    expectedSize: Long? = null,
    expectedSha256: String? = null,
    wifiOnly: Boolean = false,
    headers: Map<String, String> = emptyMap(),
): DownloadRequest = DownloadRequest(
    jobId = JOB_ID,
    link = link,
    fileName = fileName,
    expectedSize = expectedSize,
    expectedSha256 = expectedSha256,
    wifiOnly = wifiOnly,
    headers = headers,
)

internal class FakeDownloadTransport(
    private val handler: suspend (HttpRequest) -> DownloadStreamResponse,
) : DownloadTransport {
    val requests: MutableList<HttpRequest> = mutableListOf()

    override suspend fun open(request: HttpRequest): DownloadStreamResponse {
        requests += request
        return handler(request)
    }
}

internal fun streamResponse(
    status: Int = 200,
    headers: Map<String, String> = emptyMap(),
    body: InputStream = BOOK_BYTES.inputStream(),
): DownloadStreamResponse = DownloadStreamResponse(
    url = LINK,
    status = status,
    headers = headers,
    body = body,
)

internal fun bodyStream(bytes: ByteArray = BOOK_BYTES): InputStream = bytes.inputStream()

/** A stream that never returns more than [chunk] bytes per read, like a network socket can. */
internal fun shortReadStream(bytes: ByteArray, chunk: Int = 257): InputStream = object : InputStream() {
    private var position = 0

    override fun read(): Int =
        if (position >= bytes.size) -1 else bytes[position++].toInt() and 0xFF

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (position >= bytes.size) return -1
        val count = minOf(chunk, length, bytes.size - position)
        bytes.copyInto(target, offset, position, position + count)
        position += count
        return count
    }
}

/** Hands out one byte per read so a test can act between the engine's chunks. */
internal fun trickleStream(
    bytes: ByteArray = BOOK_BYTES,
    afterEachRead: (Int) -> Unit = {},
): InputStream = object : InputStream() {
    private var position = 0

    override fun read(): Int {
        if (position >= bytes.size) return -1
        return bytes[position++].toInt() and 0xFF
    }

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position >= bytes.size) return -1
        target[offset] = bytes[position++]
        afterEachRead(position)
        return 1
    }
}

/** Delivers [keep] bytes and then breaks the connection, like a dropped transfer. */
internal fun truncatingStream(bytes: ByteArray = BOOK_BYTES, keep: Int): InputStream =
    object : InputStream() {
        private var position = 0

        override fun read(): Int {
            if (position >= keep) throw IOException("connection reset")
            return bytes[position++].toInt() and 0xFF
        }

        override fun read(target: ByteArray, offset: Int, length: Int): Int {
            if (position >= keep) throw IOException("connection reset")
            val count = minOf(length, keep - position)
            System.arraycopy(bytes, position, target, offset, count)
            position += count
            return count
        }
    }

internal class FakeDocumentWriter(
    private val onDelete: (String) -> Boolean = { true },
    private val outcome: () -> SafeDocumentResult = { SafeDocumentResult.Written(DOC_URI) },
) : SafeDocumentWriter {
    val requests: MutableList<SafeDocumentRequest> = mutableListOf()
    val deleted: MutableList<String> = mutableListOf()
    var writtenBytes: ByteArray? = null

    override suspend fun write(source: File, request: SafeDocumentRequest): SafeDocumentResult {
        requests += request
        writtenBytes = source.readBytes()
        return outcome()
    }

    override suspend fun delete(uri: String): Boolean {
        deleted += uri
        return onDelete(uri)
    }
}

/** A validator whose DNS answers are public addresses, so redirect tests never touch the network. */
internal fun publicDnsValidator(): SourceUrlValidator = SourceUrlValidator(
    dnsResolver = { topLevel ->
        if (topLevel.endsWith(".test")) listOf(PUBLIC_ADDRESS) else throw UnknownHostException(topLevel)
    },
)

internal val PUBLIC_ADDRESS: InetAddress = InetAddress.getByName("93.184.216.34")

internal suspend fun seedJob(
    database: LibroraDatabase,
    resumeByte: Long? = null,
    attempts: Int = 0,
    state: DownloadState = DownloadState.QUEUED,
    etag: String? = null,
    localUri: String? = null,
    localState: LocalState = LocalState.REMOTE,
    sizeBytes: Long? = null,
): DownloadJob {
    database.workDao().insert(
        Work(id = WORK_ID, title = "Dune", createdAt = NOW, updatedAt = NOW, author = "Frank Herbert", year = 1965),
    )
    database.assetDao().insert(
        Asset(
            id = ASSET_ID,
            workId = WORK_ID,
            mediaType = MediaType.EBOOK,
            format = AssetFormat.EPUB,
            canonicalHashType = HashType.MD5,
            canonicalHashValue = BOOK_MD5,
            contentKey = "EBOOK:MD5:$BOOK_MD5",
            createdAt = NOW,
            updatedAt = NOW,
            sizeBytes = sizeBytes,
            localUri = localUri,
            localState = localState,
        ),
    )
    return DownloadJob(
        id = JOB_ID,
        assetId = ASSET_ID,
        kind = DownloadKind.HTTP,
        createdAt = NOW,
        updatedAt = NOW,
        state = state,
        attempts = attempts,
        resumeByte = resumeByte,
        etag = etag,
    ).also { database.downloadJobDao().insert(it) }
}

internal fun partFileOf(directory: File, jobId: String = JOB_ID): File = File(directory, "$jobId.part")
