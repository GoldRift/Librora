package com.goldrift.librora.data.download

import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.data.settings.LibroraSettings
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/** What a start wants. The content key is the asset's, so it cannot be forged by the caller. */
data class DownloadStart(
    val assetId: String,
    /** Host of the link, for the one-download-per-host rule. The URL itself is never kept. */
    val host: String? = null,
    val kind: DownloadKind = DownloadKind.HTTP,
)

/** The clear-completed action Settings needs, separable so its ViewModel tests can count calls. */
fun interface ClearCompletedDownloads {
    suspend fun clearCompletedDownloads()
}

sealed interface DownloadStartResult {
    data class Queued(val job: DownloadJob) : DownloadStartResult

    data class Refused(val reason: DownloadRefusal) : DownloadStartResult
}

/**
 * The download action API the Downloads screen and the foreground service share. It owns the
 * queue: one job per content key. How many jobs stream at once is the service runner's call, so
 * a start always queues here and the runner holds the rest as QUEUED.
 *
 * Every action is durable on its own, so a denied POST_NOTIFICATIONS or a dead service cannot make
 * pause, cancel, retry or resume fail.
 */
class DownloadController(
    private val database: LibroraDatabase,
    private val settings: LibroraSettings,
    private val engine: DownloadEngine,
    private val files: DownloadFiles,
    private val notifications: DownloadNotifications,
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    private val jobs = database.downloadJobDao()
    private val assets = database.assetDao()

    /** Known host per queued or running job, so the runner can skip a busy host before resolving a link. A signed link is a secret, so only its host is remembered. */
    private val slots = ConcurrentHashMap<String, DownloadSlot>()

    fun observeJobs(): Flow<List<DownloadJob>> = jobs.observeAll()

    fun activeSlots(): List<DownloadSlot> = slots.values.toList()

    suspend fun start(request: DownloadStart): DownloadStartResult {
        val asset = assets.getById(request.assetId)
            ?: return DownloadStartResult.Refused(DownloadRefusal.ASSET_NOT_FOUND)
        val open = jobs.getByAssetId(asset.id).firstOrNull { it.state in OPEN_STATES }
        if (open != null) return DownloadStartResult.Refused(DownloadRefusal.DUPLICATE_CONTENT_KEY)

        val candidate = DownloadSlot(
            jobId = UUID.randomUUID().toString(),
            contentKey = asset.contentKey,
            host = request.host,
        )
        // No slot check here: the limit caps jobs streaming at once (the runner), not jobs queued.
        val stamp = now()
        val job = DownloadJob(
            id = candidate.jobId,
            assetId = asset.id,
            kind = request.kind,
            createdAt = stamp,
            updatedAt = stamp,
        )
        jobs.insert(job)
        markAsset(asset, LocalState.QUEUED)
        slots[job.id] = candidate
        return DownloadStartResult.Queued(saved(job))
    }

    /** The service registers the slot it just began streaming, then drops it when the run ends. */
    fun occupy(slot: DownloadSlot) {
        slots[slot.jobId] = slot
    }

    fun release(jobId: String) {
        slots.remove(jobId)
    }

    suspend fun pause(jobId: String): DownloadJob? {
        val job = jobs.getById(jobId) ?: return null
        if (job.state in FINISHED_STATES || job.state == DownloadState.PAUSED) return job
        // A running engine stops at its next chunk and keeps the offset it persisted; a job that is
        // not running has no such offset, so the row's own byte count becomes the resume point.
        engine.pause(jobId)
        release(jobId)
        val offset = job.bytesDownloaded ?: job.resumeByte
        return saved(
            job.copy(
                state = DownloadState.PAUSED,
                resumeByte = offset,
                bytesDownloaded = offset,
                updatedAt = now(),
            ),
        )
    }

    suspend fun cancel(jobId: String): DownloadJob? {
        val job = jobs.getById(jobId) ?: return null
        if (job.state == DownloadState.CANCELLED || job.state == DownloadState.COMPLETE) return job
        engine.cancel(jobId)
        release(jobId)
        // Cancel is the one action that drops the bytes: nothing will resume them.
        files.delete(jobId)
        return saved(
            job.copy(
                state = DownloadState.CANCELLED,
                progress = null,
                resumeByte = null,
                errorCode = null,
                errorMessage = null,
                nextAttemptAt = null,
                updatedAt = now(),
            ),
        )
    }

    suspend fun retry(jobId: String): DownloadJob? {
        val job = jobs.getById(jobId) ?: return null
        if (job.state != DownloadState.FAILED) return job
        return saved(
            job.copy(
                state = DownloadState.QUEUED,
                errorCode = null,
                errorMessage = null,
                nextAttemptAt = null,
                updatedAt = now(),
            ),
        )
    }

    /** Resume keeps the byte offset the engine persisted, so the host only sends what is missing. */
    suspend fun resume(jobId: String): DownloadJob? {
        val job = jobs.getById(jobId) ?: return null
        if (job.state != DownloadState.PAUSED) return job
        return saved(job.copy(state = DownloadState.QUEUED, nextAttemptAt = null, updatedAt = now()))
    }

    suspend fun clearFinished() {
        listOf(DownloadState.COMPLETE, DownloadState.CANCELLED).forEach { state ->
            jobs.getByState(state).forEach { release(it.id) }
            jobs.deleteByState(state)
        }
    }

    private suspend fun markAsset(asset: Asset, state: LocalState) {
        if (asset.localState == LocalState.READY || asset.localState == state) return
        assets.update(asset.copy(localState = state, updatedAt = now()))
    }

    private suspend fun saved(job: DownloadJob): DownloadJob {
        jobs.upsert(job)
        // The same text on either display; only the phone gets the determinate progress bar.
        notifications.update(job, eink = settings.snapshot.first().einkEnabled)
        return job
    }

    private companion object {
        val OPEN_STATES = setOf(
            DownloadState.QUEUED,
            DownloadState.RESOLVING,
            DownloadState.TORBOX_CREATING,
            DownloadState.TORBOX_DOWNLOADING,
            DownloadState.READY,
            DownloadState.DEVICE_DOWNLOADING,
            DownloadState.VERIFYING,
            DownloadState.PAUSED,
        )

        val FINISHED_STATES = setOf(
            DownloadState.COMPLETE,
            DownloadState.CANCELLED,
            DownloadState.FAILED,
        )
    }
}
