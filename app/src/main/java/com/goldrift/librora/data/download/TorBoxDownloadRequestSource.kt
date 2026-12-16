package com.goldrift.librora.data.download

import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.LibraryFilename
import com.goldrift.librora.core.security.Redactor
import com.goldrift.librora.data.torbox.TorBoxApiResult
import com.goldrift.librora.data.torbox.TorBoxClient
import com.goldrift.librora.data.torbox.TorBoxFileCandidate
import com.goldrift.librora.data.torbox.TorBoxFileSelection

/**
 * Turns a TorBox job whose torrent is done into one device request. `requestdl` is called here, at
 * the moment the run starts, because the link it returns is a secret with a three-hour life.
 */
class TorBoxDownloadRequestSource(
    private val client: TorBoxClient,
    private val database: LibroraDatabase,
    private val now: () -> Long = { System.currentTimeMillis() },
) : DownloadRequestSource {
    private val jobs = database.downloadJobDao()

    override suspend fun request(job: DownloadJob, size: Long?): DownloadRequest? {
        if (job.kind != DownloadKind.TORBOX) return null
        val torrentId = job.torboxTorrentId ?: return null
        val link = when (val result = client.requestDownloadLink(torrentId, job.torboxFileId)) {
            is TorBoxApiResult.Ok -> result.value.url

            is TorBoxApiResult.RateLimited -> return failed(
                job,
                RATE_LIMITED_CODE,
                "TorBox is rate limiting requests. Try again later.",
            )

            TorBoxApiResult.PaymentRequired -> return failed(
                job,
                PAYMENT_REQUIRED_CODE,
                "TorBox needs a bigger plan or a free download slot for this book.",
            )

            is TorBoxApiResult.Queued -> return failed(job, REFUSED_CODE, UNEXPECTED_REPLY)
            is TorBoxApiResult.Refused -> return failed(job, REFUSED_CODE, result.message)
        }
        val asset = database.assetDao().getById(job.assetId) ?: return null
        val work = database.workDao().getById(asset.workId) ?: return null
        // The selected file's name is only in the torrent listing: the job row never stores it.
        val torrentFile = selectedFile(job)
        val fileName = LibraryFilename.forDownload(
            sourceName = torrentFile?.name,
            author = work.author,
            title = work.title,
            year = work.year,
            extension = asset.format.storageValue,
        )
        return DownloadRequest(
            jobId = job.id,
            link = link,
            fileName = fileName,
            expectedSize = size ?: torrentFile?.size,
        )
    }

    /**
     * A job that is already READY starts without a poll, so the file-list entry that names the file
     * and gives verification its size is not in hand: read it from the torrent again. A walk that
     * fails leaves it null, and the format sniff alone then checks the bytes.
     */
    private suspend fun selectedFile(job: DownloadJob): TorBoxFileCandidate? {
        val torrentId = job.torboxTorrentId ?: return null
        val fileId = job.torboxFileId ?: return null
        val torrent = (client.findByTorrentId(torrentId, files = true) as? TorBoxApiResult.Ok)?.value
            ?: return null
        return TorBoxFileSelection.of(torrent.files).candidate(fileId)
    }

    /** A link that cannot be had is a job the user can retry, so it is recorded, not swallowed. */
    private suspend fun failed(job: DownloadJob, code: String, message: String): DownloadRequest? {
        jobs.upsert(
            job.copy(
                state = DownloadState.FAILED,
                errorCode = code,
                errorMessage = Redactor.redactText(message),
                updatedAt = now(),
            ),
        )
        return null
    }

    private companion object {
        const val RATE_LIMITED_CODE = "TORBOX_RATE_LIMITED"
        const val PAYMENT_REQUIRED_CODE = "TORBOX_PAYMENT_REQUIRED"
        const val REFUSED_CODE = "TORBOX_REFUSED"
        const val UNEXPECTED_REPLY = "TorBox sent an unexpected reply."
    }
}
