package com.goldrift.librora.data.torbox

import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.TorBoxTorrentCache
import com.goldrift.librora.core.model.ContentKey
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.security.Redactor
import com.goldrift.librora.domain.library.AssetMergeRepository
import com.goldrift.librora.domain.library.MergeOutcome
import com.goldrift.librora.domain.library.MergeRefusal
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What a start produced. [MagnetOnly] is the zero-credential path. */
sealed interface TorBoxStartOutcome {
    data class MagnetOnly(val infoHash: String, val title: String, val magnet: String) : TorBoxStartOutcome

    /** TorBox holds the torrent; poll it for progress. */
    data class Started(val job: DownloadJob) : TorBoxStartOutcome

    /** The account is at its concurrent limit; TorBox starts the torrent itself. */
    data class Queued(val job: DownloadJob) : TorBoxStartOutcome

    data class Failed(val job: DownloadJob) : TorBoxStartOutcome
}

/** What one poll means to the foreground service, which owns the loop and the notification. */
sealed interface TorBoxPollOutcome {
    data class Downloading(val job: DownloadJob, val percent: Int) : TorBoxPollOutcome

    /** Nothing to poll yet: a queued create, or a torrent TorBox has not listed. */
    data class Queued(val job: DownloadJob) : TorBoxPollOutcome

    data class Ready(val job: DownloadJob, val selection: TorBoxFileSelection) : TorBoxPollOutcome

    /** The torrent is done but holds several audio files, so the caller picks one. */
    data class ChoiceRequired(
        val job: DownloadJob,
        val selection: TorBoxFileSelection,
    ) : TorBoxPollOutcome

    data class Failed(val job: DownloadJob) : TorBoxPollOutcome

    /** The job is gone or already finished; stop polling it. */
    data object Gone : TorBoxPollOutcome
}

/**
 * The orchestration above [TorBoxClient]: the BTIH cache, one create, polling and the file
 * selection that promotes the asset to its BTIH file key.
 *
 * It owns no loop, notification or Android service. The foreground download service calls [poll]
 * and waits [nextPollDelayMillis] between calls.
 *
 * The one-add-per-hash mutex lives on this instance, so the instance is a singleton: a second one
 * would hold its own mutex and both could reach createtorrent for the same hash.
 */
@Singleton
class TorBoxJobManager @Inject constructor(
    private val client: TorBoxClient,
    private val database: LibroraDatabase,
    private val assets: AssetMergeRepository,
) {
    private val jobDao = database.downloadJobDao()
    private val cacheDao = database.torBoxTorrentCacheDao()
    private val assetDao = database.assetDao()

    /** One add per info hash at a time: two callers must never both reach createtorrent. */
    private val creates = ConcurrentHashMap<String, Mutex>()

    /**
     * Resolves the torrent behind a BTIH and starts or reuses it. A cached, non-failed torrent id
     * costs no mylist walk at all; a cold cache reconciles with find_by_hash before any create.
     */
    suspend fun startBtihDownload(
        assetId: String,
        infoHash: String,
        title: String,
        magnet: String,
        now: Long = System.currentTimeMillis(),
    ): TorBoxStartOutcome {
        val hash = infoHash.trim().lowercase(Locale.ROOT)
        // Copying a magnet or handing it to another client needs no credential, so no call is made.
        if (!client.hasApiKey) {
            return TorBoxStartOutcome.MagnetOnly(infoHash = hash, title = title, magnet = magnet)
        }
        return creates.computeIfAbsent(hash) { Mutex() }.withLock {
            startReusing(hash, assetId, magnet, now)
        }
    }

    private suspend fun startReusing(
        hash: String,
        assetId: String,
        magnet: String,
        now: Long,
    ): TorBoxStartOutcome {
        val job = jobFor(assetId, now)
        // A queued create writes no cache entry and TorBox does not list it yet, so the row is the
        // only place it shows: a second call reuses it instead of adding the same torrent twice.
        when (job.state) {
            DownloadState.TORBOX_CREATING -> return TorBoxStartOutcome.Queued(job)
            DownloadState.TORBOX_DOWNLOADING -> return TorBoxStartOutcome.Started(job)
            else -> Unit
        }
        val cached = cacheDao.getByInfoHash(hash)
        if (cached != null && !isFailedTorrentState(cached.state)) {
            return TorBoxStartOutcome.Started(started(job, cached.torrentId, now))
        }
        if (cached != null) {
            // A failed torrent keeps holding a slot and is never reused: free it, forget it, add once.
            client.deleteTorrent(cached.torrentId)
            cacheDao.deleteByInfoHash(hash)
            return create(job, hash, magnet, now)
        }

        val found = client.findByHash(hash)
        if (found !is TorBoxApiResult.Ok) {
            return TorBoxStartOutcome.Failed(failFromApi(job, found, now))
        }
        val existing = found.value
        if (existing != null) {
            cacheDao.upsert(TorBoxTorrentCache(hash, existing.id, existing.state, now))
            return TorBoxStartOutcome.Started(started(job, existing.id, now))
        }
        return create(job, hash, magnet, now)
    }

    /**
     * One mylist walk for this job. A done torrent stops polling and hands its file selection to
     * [AssetMergeRepository.promoteBtihSelection]; a failed torrent is deleted so it stops holding
     * a slot, and its cache entry goes with it.
     */
    suspend fun poll(jobId: String, now: Long = System.currentTimeMillis()): TorBoxPollOutcome {
        val job = jobDao.getById(jobId) ?: return TorBoxPollOutcome.Gone
        if (job.state in FINISHED_STATES) return TorBoxPollOutcome.Gone
        val infoHash = infoHashOf(job)
            ?: return TorBoxPollOutcome.Failed(failJob(job, NO_INFO_HASH, now))
        val fetched = fetch(job, infoHash)
        if (fetched !is TorBoxApiResult.Ok) {
            return TorBoxPollOutcome.Failed(failFromApi(job, fetched, now))
        }
        return pollTorrent(job, infoHash, fetched.value, now)
    }

    /**
     * The caller's pick when a done torrent holds several audio files. [selection] is the list the
     * caller showed, so the choice costs no extra walk.
     */
    suspend fun selectFile(
        jobId: String,
        fileId: Long,
        selection: TorBoxFileSelection,
        now: Long = System.currentTimeMillis(),
    ): TorBoxPollOutcome {
        val job = jobDao.getById(jobId) ?: return TorBoxPollOutcome.Gone
        val torrentId = job.torboxTorrentId
            ?: return TorBoxPollOutcome.Failed(failJob(job, NO_INFO_HASH, now))
        if (selection.candidate(fileId) == null) {
            return TorBoxPollOutcome.Failed(failJob(job, NOT_AN_AUDIO_FILE, now))
        }
        return selected(job, torrentId, fileId, selection, now)
    }

    private suspend fun create(
        job: DownloadJob,
        infoHash: String,
        magnet: String,
        now: Long,
    ): TorBoxStartOutcome = when (val created = client.createTorrent(magnet)) {
        is TorBoxApiResult.Ok -> {
            val torrentId = created.value.torrentId
                ?: return TorBoxStartOutcome.Failed(failJob(job, UNEXPECTED_REPLY, now))
            // TorBox reports no state on a create; the first poll replaces this.
            cacheDao.upsert(TorBoxTorrentCache(infoHash, torrentId, CREATED_STATE, now))
            TorBoxStartOutcome.Started(started(job, torrentId, now))
        }

        is TorBoxApiResult.Queued -> {
            val queued = saved(
                job.copy(
                    state = DownloadState.TORBOX_CREATING,
                    torboxTorrentId = null,
                    torboxQueuedId = created.create.queuedId,
                    torboxActiveDownloads = created.create.currentActiveDownloads,
                    torboxActiveLimit = created.create.activeLimit,
                    errorCode = null,
                    errorMessage = null,
                    nextAttemptAt = null,
                    updatedAt = now,
                ),
            )
            TorBoxStartOutcome.Queued(queued)
        }

        else -> TorBoxStartOutcome.Failed(failFromApi(job, created, now))
    }

    private suspend fun fetch(job: DownloadJob, infoHash: String): TorBoxApiResult<TorBoxTorrent?> {
        val torrentId = job.torboxTorrentId
        // A queued create has no torrent id yet; TorBox starts it once a slot frees.
        return if (torrentId == null) {
            client.findByHash(infoHash, files = true)
        } else {
            client.findByTorrentId(torrentId, files = true)
        }
    }

    private suspend fun pollTorrent(
        job: DownloadJob,
        infoHash: String,
        torrent: TorBoxTorrent?,
        now: Long,
    ): TorBoxPollOutcome {
        if (torrent == null) {
            if (job.torboxTorrentId == null) return TorBoxPollOutcome.Queued(job)
            cacheDao.deleteByInfoHash(infoHash)
            return TorBoxPollOutcome.Failed(failJob(job, TORRENT_MISSING, now))
        }
        if (torrent.failed) {
            client.deleteTorrent(torrent.id)
            cacheDao.deleteByInfoHash(infoHash)
            val failure = if (isStalled(torrent.state)) TORRENT_STALLED else TORRENT_ERROR
            return TorBoxPollOutcome.Failed(failJob(job, failure, now))
        }
        cacheDao.upsert(TorBoxTorrentCache(infoHash, torrent.id, torrent.state, now))
        if (torrent.done) return done(job, torrent, now)

        val percent = percentOf(torrent.progress)
        val downloading = saved(
            job.copy(
                state = DownloadState.TORBOX_DOWNLOADING,
                torboxTorrentId = torrent.id,
                torboxQueuedId = null,
                torboxActiveDownloads = null,
                torboxActiveLimit = null,
                progress = percent / PERCENT_DIVISOR,
                errorCode = null,
                errorMessage = null,
                nextAttemptAt = null,
                updatedAt = now,
            ),
        )
        return TorBoxPollOutcome.Downloading(downloading, percent)
    }

    private suspend fun done(
        job: DownloadJob,
        torrent: TorBoxTorrent,
        now: Long,
    ): TorBoxPollOutcome {
        val selection = TorBoxFileSelection.of(torrent.files)
        val fileId = selection.suggestedFileId
        if (fileId != null) return selected(job, torrent.id, fileId, selection, now)
        if (selection.candidates.size > 1) {
            val waiting = saved(
                job.copy(
                    state = DownloadState.PAUSED,
                    torboxTorrentId = torrent.id,
                    errorCode = SELECTION_REQUIRED_CODE,
                    errorMessage = Redactor.redactText(SELECTION_REQUIRED.message),
                    nextAttemptAt = null,
                    updatedAt = now,
                ),
            )
            return TorBoxPollOutcome.ChoiceRequired(waiting, selection)
        }
        return TorBoxPollOutcome.Failed(failJob(job, NO_AUDIO_FILE, now))
    }

    private suspend fun selected(
        job: DownloadJob,
        torrentId: Long,
        fileId: Long,
        selection: TorBoxFileSelection,
        now: Long,
    ): TorBoxPollOutcome {
        val promotion = assets.promoteBtihSelection(
            assetId = job.assetId,
            fileId = fileId,
            multiFileTorrent = selection.multiFileTorrent,
            now = now,
        )
        if (promotion is MergeOutcome.Refused && promotion.reason != MergeRefusal.SELECTION_LOCKED) {
            return TorBoxPollOutcome.Failed(failJob(job, SELECTION_REFUSED, now))
        }
        // The promotion can fold this asset into an existing key and move the job with it.
        val current = jobDao.getById(job.id) ?: job
        if (current.state == DownloadState.CANCELLED) return TorBoxPollOutcome.Gone
        val ready = saved(
            current.copy(
                state = DownloadState.READY,
                torboxTorrentId = torrentId,
                torboxFileId = fileId,
                progress = 1f,
                errorCode = null,
                errorMessage = null,
                nextAttemptAt = null,
                updatedAt = now,
            ),
        )
        return TorBoxPollOutcome.Ready(ready, selection)
    }

    private suspend fun jobFor(assetId: String, now: Long): DownloadJob {
        val existing = jobDao.getByAssetId(assetId).firstOrNull {
            it.kind == DownloadKind.TORBOX && it.state != DownloadState.CANCELLED
        }
        if (existing != null) return existing
        val job = DownloadJob(
            id = UUID.randomUUID().toString(),
            assetId = assetId,
            kind = DownloadKind.TORBOX,
            createdAt = now,
            updatedAt = now,
        )
        jobDao.insert(job)
        return job
    }

    private suspend fun started(job: DownloadJob, torrentId: Long, now: Long): DownloadJob = saved(
        job.copy(
            state = DownloadState.TORBOX_DOWNLOADING,
            torboxTorrentId = torrentId,
            torboxQueuedId = null,
            torboxActiveDownloads = null,
            torboxActiveLimit = null,
            errorCode = null,
            errorMessage = null,
            nextAttemptAt = null,
            updatedAt = now,
        ),
    )

    private suspend fun infoHashOf(job: DownloadJob): String? =
        assetDao.getById(job.assetId)?.let { asset ->
            (ContentKey.parse(asset.contentKey) as? ContentKey.Btih)?.infoHash
        }

    /**
     * createtorrent allows 60 adds per hour per token, and 429 and 402 are the authority on it, so
     * no local counter is kept: both stop the create and carry a retry time instead.
     */
    private suspend fun failFromApi(
        job: DownloadJob,
        result: TorBoxApiResult<*>,
        now: Long,
    ): DownloadJob {
        val failure = when (result) {
            is TorBoxApiResult.RateLimited -> TorBoxFailure(
                code = RATE_LIMITED_CODE,
                message = RATE_LIMITED_MESSAGE,
                nextAttemptAt = now + (result.retryAfterMillis ?: RATE_LIMIT_RETRY_MILLIS),
            )

            TorBoxApiResult.PaymentRequired -> TorBoxFailure(
                code = PAYMENT_REQUIRED_CODE,
                message = PAYMENT_REQUIRED_MESSAGE,
                nextAttemptAt = now + PAYMENT_RETRY_MILLIS,
            )

            is TorBoxApiResult.Refused -> TorBoxFailure(
                code = REFUSED_CODE,
                message = result.message,
                nextAttemptAt = null,
            )

            is TorBoxApiResult.Ok, is TorBoxApiResult.Queued -> UNEXPECTED_REPLY
        }
        return failJob(job, failure, now)
    }

    private suspend fun failJob(job: DownloadJob, failure: TorBoxFailure, now: Long): DownloadJob =
        saved(
            job.copy(
                state = DownloadState.FAILED,
                errorCode = failure.code,
                errorMessage = Redactor.redactText(failure.message),
                nextAttemptAt = failure.nextAttemptAt,
                updatedAt = now,
            ),
        )

    private suspend fun saved(job: DownloadJob): DownloadJob {
        jobDao.upsert(job)
        return job
    }

    private data class TorBoxFailure(
        val code: String,
        val message: String,
        val nextAttemptAt: Long?,
    )

    companion object {
        /** Polling paces itself from the last wait; a 120 s ceiling keeps a finished torrent prompt. */
        fun nextPollDelayMillis(previousDelayMillis: Long?): Long =
            if (previousDelayMillis == null || previousDelayMillis <= 0L) {
                FIRST_POLL_DELAY_MILLIS
            } else {
                (previousDelayMillis * 2).coerceAtMost(MAX_POLL_DELAY_MILLIS)
            }

        const val FIRST_POLL_DELAY_MILLIS = 30_000L
        const val MAX_POLL_DELAY_MILLIS = 120_000L

        private const val PERCENT_DIVISOR = 100f
        private const val MAX_PERCENT_WHILE_RUNNING = 99
        private const val RATE_LIMIT_RETRY_MILLIS = 60_000L
        private const val PAYMENT_RETRY_MILLIS = 600_000L

        /** TorBox reports no state on a create, so a fresh cache entry says only that it exists. */
        private const val CREATED_STATE = "created"

        private const val RATE_LIMITED_CODE = "TORBOX_RATE_LIMITED"
        private const val PAYMENT_REQUIRED_CODE = "TORBOX_PAYMENT_REQUIRED"
        private const val REFUSED_CODE = "TORBOX_REFUSED"
        private const val TORRENT_MISSING_CODE = "TORBOX_TORRENT_MISSING"
        private const val TORRENT_STALLED_CODE = "TORBOX_STALLED"
        private const val TORRENT_ERROR_CODE = "TORBOX_DOWNLOAD_ERROR"
        private const val NO_AUDIO_FILE_CODE = "TORBOX_NO_AUDIO_FILE"
        private const val FILE_NOT_AUDIO_CODE = "TORBOX_FILE_NOT_AUDIO"
        private const val SELECTION_REQUIRED_CODE = "TORBOX_SELECTION_REQUIRED"
        private const val SELECTION_REFUSED_CODE = "TORBOX_SELECTION_REFUSED"
        private const val NO_INFO_HASH_CODE = "TORBOX_NO_INFO_HASH"

        private const val RATE_LIMITED_MESSAGE = "TorBox is rate limiting requests. Try again later."
        private const val PAYMENT_REQUIRED_MESSAGE =
            "TorBox needs a bigger plan or a free download slot for this book."
        private const val TORRENT_MISSING_MESSAGE = "TorBox no longer lists this torrent."
        private const val TORRENT_STALLED_MESSAGE =
            "TorBox found no seeds for this torrent and removed it."
        private const val TORRENT_ERROR_MESSAGE =
            "TorBox reported a download error and removed the torrent."
        private const val NO_AUDIO_FILE_MESSAGE = "This torrent has no audio file to download."
        private const val SELECTION_REQUIRED_MESSAGE = "Choose which file to download."
        private const val SELECTION_REFUSED_MESSAGE =
            "This asset cannot hold the TorBox file selection."
        private const val NO_INFO_HASH_MESSAGE =
            "This asset has no info hash, so TorBox cannot track it."

        private val FINISHED_STATES = setOf(
            DownloadState.COMPLETE,
            DownloadState.CANCELLED,
            DownloadState.FAILED,
        )

        private val TORRENT_MISSING = TorBoxFailure(TORRENT_MISSING_CODE, TORRENT_MISSING_MESSAGE, null)
        private val TORRENT_STALLED = TorBoxFailure(TORRENT_STALLED_CODE, TORRENT_STALLED_MESSAGE, null)
        private val TORRENT_ERROR = TorBoxFailure(TORRENT_ERROR_CODE, TORRENT_ERROR_MESSAGE, null)
        private val NO_AUDIO_FILE = TorBoxFailure(NO_AUDIO_FILE_CODE, NO_AUDIO_FILE_MESSAGE, null)
        private val SELECTION_REQUIRED = TorBoxFailure(
            SELECTION_REQUIRED_CODE,
            SELECTION_REQUIRED_MESSAGE,
            null,
        )
        private val NOT_AN_AUDIO_FILE = TorBoxFailure(
            FILE_NOT_AUDIO_CODE,
            "That file is not an audio file in this torrent.",
            null,
        )
        private val SELECTION_REFUSED = TorBoxFailure(
            SELECTION_REFUSED_CODE,
            SELECTION_REFUSED_MESSAGE,
            null,
        )
        private val NO_INFO_HASH = TorBoxFailure(NO_INFO_HASH_CODE, NO_INFO_HASH_MESSAGE, null)
        private val UNEXPECTED_REPLY = TorBoxFailure(
            REFUSED_CODE,
            "TorBox sent an unexpected reply.",
            null,
        )

        private fun percentOf(progress: Float): Int =
            (progress * PERCENT_DIVISOR).toInt().coerceIn(0, MAX_PERCENT_WHILE_RUNNING)

        private fun isStalled(state: String): Boolean =
            state.lowercase(Locale.ROOT).startsWith("stalled")
    }
}
