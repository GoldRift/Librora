package com.goldrift.librora.data.download

import androidx.room.withTransaction
import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.network.HttpRequest
import com.goldrift.librora.core.network.ResponseAction
import com.goldrift.librora.core.network.ResponseClassifier
import com.goldrift.librora.core.network.SourceUrlValidator
import com.goldrift.librora.core.network.UrlValidation
import com.goldrift.librora.core.security.Redactor
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * One device download at a time: stream into an app-private `.part`, resume it with a range,
 * classify every response with the shared [ResponseClassifier], verify the bytes, and only then
 * write the SAF document, commit the asset and job in one Room transaction and drop the `.part`.
 *
 * It owns no loop, service or notification. The caller runs [download] in its own coroutine and
 * asks for [pause] or [cancel] at any time.
 */
class DownloadEngine(
    private val database: LibroraDatabase,
    private val transport: DownloadTransport,
    private val files: DownloadFiles,
    private val writer: SafeDocumentWriter,
    private val refresher: DownloadLinkRefresher,
    private val freeSpace: FreeSpaceProbe,
    private val network: NetworkPolicy,
    private val classifier: ResponseClassifier = ResponseClassifier(),
    private val verifier: DownloadVerifier = DownloadVerifier(),
    private val validator: SourceUrlValidator = SourceUrlValidator(),
    private val now: () -> Long = { System.currentTimeMillis() },
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    private val jobDao = database.downloadJobDao()
    private val assetDao = database.assetDao()

    /** Sound per job and per content key: two jobs for one asset would write the same file twice. */
    private val running = ConcurrentHashMap<String, RunControl>()
    private val runningContentKeys = ConcurrentHashMap<String, String>()

    /** Asks the running download to pause at the next chunk. False when nothing runs for [jobId]. */
    fun pause(jobId: String): Boolean = running[jobId].let { control ->
        control?.pauseRequested = true
        control != null
    }

    /** Asks the running download to cancel; it drops the `.part` and marks the job. */
    fun cancel(jobId: String): Boolean = running[jobId].let { control ->
        control?.cancelRequested = true
        control != null
    }

    /**
     * Runs one download. [onProgress] is called after each chunk Room has counted, so the caller
     * sees the offset a resume would use and can repaint on whole percentages only.
     */
    suspend fun download(
        request: DownloadRequest,
        onProgress: (DownloadJob) -> Unit = {},
    ): DownloadOutcome {
        val job = jobDao.getById(request.jobId)
            ?: return DownloadOutcome.Refused(DownloadRefusal.JOB_NOT_FOUND)
        val asset = assetDao.getById(job.assetId)
            ?: return DownloadOutcome.Refused(DownloadRefusal.ASSET_NOT_FOUND)
        val control = RunControl(job.resumeByte ?: 0L)
        if (runningContentKeys.putIfAbsent(asset.contentKey, job.id) != null) {
            return DownloadOutcome.Refused(DownloadRefusal.ALREADY_RUNNING)
        }
        if (running.putIfAbsent(job.id, control) != null) {
            runningContentKeys.remove(asset.contentKey, job.id)
            return DownloadOutcome.Refused(DownloadRefusal.ALREADY_RUNNING)
        }
        try {
            return run(job, asset, request, control, onProgress)
        } catch (cancelled: CancellationException) {
            // The caller stopped the coroutine. Drop the bytes Room does not count, keep the rest.
            withContext(NonCancellable) { parkAfterCancellation(job, control) }
            throw cancelled
        } finally {
            running.remove(job.id, control)
            runningContentKeys.remove(asset.contentKey, job.id)
        }
    }

    private suspend fun run(
        job: DownloadJob,
        asset: Asset,
        request: DownloadRequest,
        control: RunControl,
        onProgress: (DownloadJob) -> Unit,
    ): DownloadOutcome {
        // A content key that is already in the library is linked, never downloaded again.
        if (asset.localState == LocalState.READY && asset.localUri != null) {
            return DownloadOutcome.Linked(complete(job))
        }
        val fileName = safeFileName(request.fileName, asset.format)
            ?: return fail(job, UNSAFE_NAME, "The library file name is not usable.")
        if (request.wifiOnly && !network.isWifi()) {
            return fail(job, WIFI_ONLY, "Downloads wait for Wi-Fi.")
        }
        request.expectedSize?.let { size ->
            if (freeSpace.availableBytes() < size) {
                return fail(job, NO_SPACE, "There is not enough free space for this download.")
            }
        }

        val part = files.partFile(job.id)
        part.parentFile?.mkdirs()
        var current = save(
            job.copy(
                state = DownloadState.DEVICE_DOWNLOADING,
                errorCode = null,
                errorMessage = null,
                nextAttemptAt = null,
                updatedAt = now(),
            ),
        )
        var link = request.link
        var linkHeaders = request.headers
        var resumeByte = (current.resumeByte ?: 0L).coerceAtLeast(0L)
        var total = request.expectedSize ?: current.bytesTotal
        var attempt = current.attempts.coerceAtLeast(0)
        var refreshes = 0

        while (true) {
            if (control.cancelRequested) return cancelRun(current)
            if (control.pauseRequested) return pauseRun(current)
            attempt++

            val response = try {
                open(link, resumeByte, current, linkHeaders)
            } catch (halt: DownloadHalt) {
                return fail(current.copy(attempts = attempt), halt.code, halt.detail)
            } catch (failure: IOException) {
                currentCoroutineContext().ensureActive()
                val retry = classifier.classifyTransportFailure(attempt)
                if (retry.action == ResponseAction.RETRY) {
                    val wait = retry.retryDelayMillis ?: 0L
                    current = save(retrying(current, attempt, resumeByte, total, wait))
                    sleep(wait)
                    continue
                }
                return fail(
                    current.copy(attempts = attempt),
                    NETWORK,
                    "The download kept failing. Try again.",
                    nextAttemptAt = now() + RETRY_AFTER_FAILURE_MILLIS,
                )
            }

            // 416 is read before the classifier: it means the bytes are already complete.
            if (response.status == HTTP_RANGE_NOT_SATISFIABLE) {
                closeQuietly(response.body)
                if (resumeByte <= 0L) {
                    return fail(
                        current.copy(attempts = attempt),
                        RANGE_REFUSED,
                        "The download host refused the range request.",
                    )
                }
                return verifyAndStore(current.copy(attempts = attempt), asset, request, part, fileName, total)
            }

            val decision = classifier.classify(
                status = response.status,
                headers = response.headers,
                body = challengeProbe(response),
                attempt = attempt,
            )
            when (decision.action) {
                ResponseAction.SUCCESS -> {
                    // A 200 answer to a ranged request means the host ignored the range: start over.
                    val startAt = if (response.status == HTTP_PARTIAL) resumeByte else 0L
                    val contentLength = response.header("content-length")?.trim()?.toLongOrNull()
                    total = request.expectedSize ?: contentLength?.let { it + startAt } ?: total
                    current = save(
                        current.copy(
                            attempts = attempt,
                            etag = response.header("etag")?.let { Redactor.redactText(it) } ?: current.etag,
                            lastModified = response.header("last-modified")?.let { Redactor.redactText(it) }
                                ?: current.lastModified,
                            bytesTotal = total,
                            resumeByte = startAt,
                            nextAttemptAt = null,
                            updatedAt = now(),
                        ),
                    )
                    when (val stop = stream(response.body, part, startAt, control) { written ->
                        current = save(
                            current.copy(
                                bytesDownloaded = written,
                                resumeByte = written,
                                bytesTotal = total,
                                progress = progressOf(written, total),
                                updatedAt = now(),
                            ),
                        )
                        onProgress(current)
                    }) {
                        StreamStop.EOF -> return verifyAndStore(
                            current.copy(attempts = attempt),
                            asset,
                            request,
                            part,
                            fileName,
                            total,
                        )

                        StreamStop.PAUSED -> return pauseRun(current)
                        StreamStop.CANCELLED -> return cancelRun(current)
                        StreamStop.TRUNCATED -> {
                            // A body that broke off resumes from the last chunk Room counted.
                            resumeByte = control.persistedOffset
                            val retry = classifier.classifyTransportFailure(attempt)
                            if (retry.action == ResponseAction.RETRY) {
                                val wait = retry.retryDelayMillis ?: 0L
                                current = save(retrying(current, attempt, resumeByte, total, wait))
                                sleep(wait)
                                continue
                            }
                            return fail(
                                current.copy(attempts = attempt),
                                NETWORK,
                                "The download kept breaking off. Try again.",
                                nextAttemptAt = now() + RETRY_AFTER_FAILURE_MILLIS,
                            )
                        }
                    }
                }

                ResponseAction.CHALLENGE -> {
                    closeQuietly(response.body)
                    return fail(
                        current.copy(attempts = attempt),
                        CHALLENGE,
                        "The download host asked for a human check.",
                    )
                }

                ResponseAction.PERMANENT -> {
                    closeQuietly(response.body)
                    if (response.status !in REFRESHABLE_STATUSES || refreshes >= MAX_LINK_REFRESHES) {
                        return fail(
                            current.copy(attempts = attempt),
                            "DOWNLOAD_HTTP_${response.status}",
                            "The download host refused the file.",
                        )
                    }
                    refreshes++
                    when (val refresh = refresher.refresh(current)) {
                        is DownloadLinkRefresh.Refreshed -> {
                            link = refresh.link
                            linkHeaders = refresh.headers
                        }
                        is DownloadLinkRefresh.Unavailable -> return fail(
                            current.copy(attempts = attempt),
                            LINK_EXPIRED,
                            refresh.message,
                        )
                    }
                }

                ResponseAction.COOLDOWN, ResponseAction.RETRY -> {
                    closeQuietly(response.body)
                    val wait = decision.retryAfterMillis ?: decision.retryDelayMillis ?: 0L
                    current = save(retrying(current, attempt, resumeByte, total, wait))
                    sleep(wait)
                }

                ResponseAction.EXHAUSTED -> {
                    closeQuietly(response.body)
                    val wait = decision.retryAfterMillis ?: RETRY_AFTER_FAILURE_MILLIS
                    return fail(
                        current.copy(attempts = attempt),
                        NETWORK,
                        "The download host kept refusing. Try again.",
                        nextAttemptAt = now() + wait,
                    )
                }
            }
        }
    }

    /**
     * Streams the body into the `.part`, starting at [startAt]. The file is cut back to [startAt]
     * on open, and every chunk is persisted before the next read, so the row is always the
     * authority on how much of the file counts.
     */
    private suspend fun stream(
        body: InputStream,
        part: File,
        startAt: Long,
        control: RunControl,
        onProgress: suspend (Long) -> Unit,
    ): StreamStop {
        val out = RandomAccessFile(part, "rw")
        var stop = StreamStop.TRUNCATED
        try {
            out.setLength(startAt)
            out.seek(startAt)
            var written = startAt
            control.persistedOffset = startAt
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val read = try {
                    body.read(buffer)
                } catch (failure: IOException) {
                    currentCoroutineContext().ensureActive()
                    return StreamStop.TRUNCATED
                }
                if (read == -1) {
                    stop = StreamStop.EOF
                    return StreamStop.EOF
                }
                out.write(buffer, 0, read)
                written += read
                onProgress(written)
                control.persistedOffset = written
                if (control.cancelRequested) {
                    stop = StreamStop.CANCELLED
                    return StreamStop.CANCELLED
                }
                if (control.pauseRequested) {
                    stop = StreamStop.PAUSED
                    return StreamStop.PAUSED
                }
            }
        } finally {
            // A coroutine that dies mid-chunk must not leave bytes the row does not count.
            if (stop == StreamStop.TRUNCATED) {
                runCatching { out.setLength(control.persistedOffset) }
            }
            closeQuietly(out)
            closeQuietly(body)
        }
    }

    private suspend fun verifyAndStore(
        job: DownloadJob,
        asset: Asset,
        request: DownloadRequest,
        part: File,
        fileName: String,
        total: Long?,
    ): DownloadOutcome {
        val current = save(
            job.copy(
                state = DownloadState.VERIFYING,
                bytesTotal = total,
                updatedAt = now(),
            ),
        )
        val expectedSize = request.expectedSize ?: total
        val verified = when (
            val result = verifier.verify(part, asset.format, expectedSize, request.expectedSha256)
        ) {
            is VerificationResult.Verified -> result.file
            is VerificationResult.Failed -> return fail(
                current,
                verificationCode(result.reason),
                verificationMessage(result.reason),
            )
        }
        val document = writer.write(
            part,
            SafeDocumentRequest(
                fileName = fileName,
                sizeBytes = verified.sizeBytes,
                mimeType = DownloadMimeTypes.of(asset.format),
            ),
        )
        val uri = when (document) {
            is SafeDocumentResult.Failed -> return fail(
                current,
                SAF_WRITE_FAILED,
                document.message,
                nextAttemptAt = now() + SAF_RETRY_MILLIS,
            )

            // A revoked folder is not a retry: the user has to grant a folder again.
            is SafeDocumentResult.Revoked -> return fail(current, SAF_FOLDER_REVOKED, document.message)

            is SafeDocumentResult.Written -> document.uri
        }
        return commit(current, asset, uri, verified)
    }

    private suspend fun commit(
        job: DownloadJob,
        asset: Asset,
        uri: String,
        verified: VerifiedFile,
    ): DownloadOutcome {
        val failure = try {
            val stamp = now()
            database.withTransaction {
                val stored = assetDao.getById(asset.id)
                    ?: error("The asset vanished while its download finished.")
                assetDao.update(
                    stored.copy(
                        localUri = uri,
                        localState = LocalState.READY,
                        fileMd5 = verified.md5,
                        fileSha256 = verified.sha256,
                        sizeBytes = verified.sizeBytes,
                        updatedAt = stamp,
                    ),
                )
                jobDao.upsert(
                    job.copy(
                        state = DownloadState.COMPLETE,
                        progress = 1f,
                        bytesDownloaded = verified.sizeBytes,
                        bytesTotal = verified.sizeBytes,
                        resumeByte = null,
                        errorCode = null,
                        errorMessage = null,
                        nextAttemptAt = null,
                        updatedAt = stamp,
                    ),
                )
            }
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            failure
        }
        if (failure != null) {
            // Write order: a document the library never learned about would be an orphan.
            writer.delete(uri)
            return fail(job, COMMIT_FAILED, "The download could not be saved to the library.")
        }
        // The `.part` goes away only once the document and the rows agree.
        files.delete(job.id)
        return DownloadOutcome.Completed(jobDao.getById(job.id) ?: job.copy(state = DownloadState.COMPLETE))
    }

    /** One request plus the redirect hops in front of the bytes. The link itself is never logged. */
    private suspend fun open(
        link: String,
        resumeByte: Long,
        job: DownloadJob,
        linkHeaders: Map<String, String> = emptyMap(),
    ): DownloadStreamResponse {
        // Fully validate the first hop incl. DNS resolution: a signed link must not be plaintext,
        // carry user info, or resolve to a private/loopback/link-local address.
        var url = when (val validation = withContext(Dispatchers.IO) { validator.validate(link) }) {
            is UrlValidation.Valid -> validation.url.toString()
            is UrlValidation.Refused -> throw DownloadHalt(UNSAFE_LINK, UNSAFE_LINK_MESSAGE)
        }
        val visited = mutableSetOf(url)
        var hops = 0
        while (true) {
            // Link headers (a solved challenge cookie) ride the first request only. After any
            // redirect they are dropped: following hops go to hosts that never issued them.
            val hopHeaders = if (hops == 0) {
                linkHeaders + rangeHeaders(resumeByte, job)
            } else {
                rangeHeaders(resumeByte, job)
            }
            val response = transport.open(HttpRequest(url = url, headers = hopHeaders))
            if (response.status !in REDIRECT_STATUSES) return response
            closeQuietly(response.body)
            val location = response.header("location")
                ?: throw DownloadHalt(REDIRECT, "The download link redirected without a target.")
            if (hops >= MAX_REDIRECTS) {
                throw DownloadHalt(REDIRECT, "The download link redirected too often.")
            }
            val resolved = url.toHttpUrlOrNull()?.resolve(location)?.toString()
                ?: throw DownloadHalt(REDIRECT, "The download link redirected to a bad target.")
            // Every hop is revalidated: a redirect must not reach a private host or drop TLS.
            url = when (val validation = withContext(Dispatchers.IO) { validator.validate(resolved) }) {
                is UrlValidation.Valid -> validation.url.toString()
                is UrlValidation.Refused -> throw DownloadHalt(UNSAFE_LINK, UNSAFE_LINK_MESSAGE)
            }
            if (!visited.add(url)) throw DownloadHalt(REDIRECT, "The download link redirected in a loop.")
            hops++
        }
    }

    private fun rangeHeaders(resumeByte: Long, job: DownloadJob): Map<String, String> {
        if (resumeByte <= 0L) return emptyMap()
        val headers = mutableMapOf("Range" to "bytes=$resumeByte-")
        // If-Range drops the range when the remote file changed, so a stale part is not appended to.
        (job.etag ?: job.lastModified)?.let { headers["If-Range"] = it }
        return headers
    }

    /** The detector reads body markers and this body is a stream, so only a bounded prefix is read. */
    private suspend fun challengeProbe(response: DownloadStreamResponse): String? {
        if (response.status !in CHALLENGE_STATUSES) return null
        val head = ByteArray(CHALLENGE_PROBE_BYTES)
        var read = 0
        try {
            // A network stream may return short reads; loop until the prefix is full or EOF.
            while (read < head.size) {
                val chunk = response.body.read(head, read, head.size - read)
                if (chunk <= 0) break
                read += chunk
            }
        } catch (failure: IOException) {
            currentCoroutineContext().ensureActive()
        }
        return if (read > 0) String(head, 0, read, Charsets.UTF_8) else null
    }

    private suspend fun parkAfterCancellation(job: DownloadJob, control: RunControl) {
        val part = files.partFile(job.id)
        if (!part.exists()) return
        runCatching { RandomAccessFile(part, "rw").use { it.setLength(control.persistedOffset) } }
        val current = jobDao.getById(job.id) ?: return
        if (current.state == DownloadState.CANCELLED || current.state == DownloadState.COMPLETE) return
        jobDao.upsert(
            current.copy(
                state = DownloadState.PAUSED,
                resumeByte = control.persistedOffset,
                bytesDownloaded = control.persistedOffset,
                updatedAt = now(),
            ),
        )
    }

    private suspend fun pauseRun(job: DownloadJob): DownloadOutcome.Paused =
        DownloadOutcome.Paused(
            save(
                job.copy(
                    state = DownloadState.PAUSED,
                    resumeByte = job.resumeByte ?: 0L,
                    bytesDownloaded = job.resumeByte ?: 0L,
                    updatedAt = now(),
                ),
            ),
        )

    /** Only cancel and success remove the `.part`; everything else keeps it for a resume. */
    private suspend fun cancelRun(job: DownloadJob): DownloadOutcome.Cancelled {
        files.delete(job.id)
        return DownloadOutcome.Cancelled(
            save(
                job.copy(
                    state = DownloadState.CANCELLED,
                    resumeByte = null,
                    progress = null,
                    errorCode = null,
                    errorMessage = null,
                    nextAttemptAt = null,
                    updatedAt = now(),
                ),
            ),
        )
    }

    private suspend fun complete(job: DownloadJob): DownloadJob = save(
        job.copy(
            state = DownloadState.COMPLETE,
            progress = 1f,
            resumeByte = null,
            errorCode = null,
            errorMessage = null,
            nextAttemptAt = null,
            updatedAt = now(),
        ),
    )

    private suspend fun fail(
        job: DownloadJob,
        code: String,
        message: String,
        nextAttemptAt: Long? = null,
    ): DownloadOutcome.Failed {
        val failed = save(
            job.copy(
                state = DownloadState.FAILED,
                errorCode = code,
                errorMessage = Redactor.redactText(message),
                nextAttemptAt = nextAttemptAt,
                updatedAt = now(),
            ),
        )
        return DownloadOutcome.Failed(failed, retryable = nextAttemptAt != null)
    }

    private fun retrying(
        job: DownloadJob,
        attempt: Int,
        resumeByte: Long,
        total: Long?,
        waitMillis: Long,
    ): DownloadJob = job.copy(
        attempts = attempt,
        nextAttemptAt = now() + waitMillis,
        resumeByte = resumeByte,
        bytesDownloaded = resumeByte,
        bytesTotal = total,
        updatedAt = now(),
    )

    private suspend fun save(job: DownloadJob): DownloadJob {
        jobDao.upsert(job)
        return job
    }

    private fun progressOf(written: Long, total: Long?): Float? =
        total?.takeIf { it > 0L }?.let { (written.toFloat() / it).coerceIn(0f, 1f) }

    private fun safeFileName(requested: String, format: AssetFormat): String? {
        val name = requested.trim()
        if (name.isEmpty() || name.startsWith('.')) return null
        if (name.any { it == '/' || it == '\\' || it.code < 0x20 }) return null
        if (name.contains("..")) return null
        val extension = name.substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.ROOT)
        if (extension != format.storageValue.lowercase(Locale.ROOT)) return null
        return name
    }

    private fun verificationCode(reason: VerificationFailure): String = when (reason) {
        VerificationFailure.SIZE_MISMATCH -> SIZE_MISMATCH
        VerificationFailure.FORMAT_MISMATCH -> FORMAT_MISMATCH
        VerificationFailure.CHECKSUM_MISMATCH -> CHECKSUM_MISMATCH
        VerificationFailure.UNREADABLE -> UNREADABLE
    }

    private fun verificationMessage(reason: VerificationFailure): String = when (reason) {
        VerificationFailure.SIZE_MISMATCH -> "The downloaded file has the wrong size."
        VerificationFailure.FORMAT_MISMATCH -> "The downloaded file is not the promised format."
        VerificationFailure.CHECKSUM_MISMATCH -> "The downloaded file does not match its checksum."
        VerificationFailure.UNREADABLE -> "The downloaded file could not be read."
    }

    private fun closeQuietly(closeable: Closeable?) {
        runCatching { closeable?.close() }
    }

    /** Room's offsets are the only record of the part that counts, so a run carries them along. */
    private class RunControl(offset: Long) {
        @Volatile
        var pauseRequested: Boolean = false

        @Volatile
        var cancelRequested: Boolean = false

        @Volatile
        var persistedOffset: Long = offset
    }

    private enum class StreamStop {
        EOF,
        TRUNCATED,
        PAUSED,
        CANCELLED,
    }

    /** A permanent refusal that ends the run without touching the shared classifier. */
    private class DownloadHalt(val code: String, val detail: String) : Exception(detail)

    private companion object {
        const val BUFFER_BYTES = 64 * 1024
        // Challenge markers can sit past 6 KB into a proof-of-work page (the c_token=/c_time=
        // strings live deep in its config array), so the probe must reach them.
        const val CHALLENGE_PROBE_BYTES = 8 * 1024
        const val MAX_LINK_REFRESHES = 2
        const val MAX_REDIRECTS = 5
        const val HTTP_PARTIAL = 206
        const val HTTP_RANGE_NOT_SATISFIABLE = 416
        const val RETRY_AFTER_FAILURE_MILLIS = 60_000L
        const val SAF_RETRY_MILLIS = 5_000L

        val CHALLENGE_STATUSES = setOf(403, 429, 503)
        val REFRESHABLE_STATUSES = setOf(401, 403, 410)
        val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)

        const val UNSAFE_NAME = "DOWNLOAD_UNSAFE_NAME"
        const val WIFI_ONLY = "DOWNLOAD_WIFI_ONLY"
        const val NO_SPACE = "DOWNLOAD_NO_SPACE"
        const val CHALLENGE = "DOWNLOAD_CHALLENGE"
        const val LINK_EXPIRED = "DOWNLOAD_LINK_EXPIRED"
        const val NETWORK = "DOWNLOAD_NETWORK"
        const val REDIRECT = "DOWNLOAD_REDIRECT"
        const val UNSAFE_LINK = "DOWNLOAD_UNSAFE_LINK"
        const val RANGE_REFUSED = "DOWNLOAD_RANGE_REFUSED"
        const val SIZE_MISMATCH = "DOWNLOAD_SIZE_MISMATCH"
        const val FORMAT_MISMATCH = "DOWNLOAD_FORMAT_MISMATCH"
        const val CHECKSUM_MISMATCH = "DOWNLOAD_CHECKSUM_MISMATCH"
        const val UNREADABLE = "DOWNLOAD_UNREADABLE"
        const val SAF_WRITE_FAILED = "DOWNLOAD_SAF_WRITE_FAILED"
        const val SAF_FOLDER_REVOKED = "DOWNLOAD_SAF_FOLDER_REVOKED"
        const val COMMIT_FAILED = "DOWNLOAD_COMMIT_FAILED"

        const val UNSAFE_LINK_MESSAGE = "The download link is not safe to open."
    }
}
