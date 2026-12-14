package com.goldrift.librora.data.download

import android.app.Notification
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.torbox.TorBoxJobManager
import com.goldrift.librora.data.torbox.TorBoxPollOutcome
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The body of the foreground download service. It fills the device slots with the jobs the policy
 * allows and keeps the foreground notification on the job it started first.
 *
 * The notification is not the control surface (ROADMAP 3.7): every action here also exists on the
 * Downloads screen, so a denied POST_NOTIFICATIONS or a refused foreground costs no download.
 */
class DownloadServiceRunner(
    private val database: LibroraDatabase,
    private val controller: DownloadController,
    private val engine: DownloadEngine,
    private val torbox: TorBoxJobManager,
    private val requests: DownloadRequestSource,
    private val settings: LibroraSettings,
    private val notifications: DownloadNotifications,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    private val jobs = database.downloadJobDao()
    private val assets = database.assetDao()
    private val sources = database.assetSourceDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** One drain at a time, so two start intents cannot both hand out the same slot. */
    private val drainLock = Mutex()

    /**
     * Guards the host check and the slot it publishes, so two runs cannot both claim one host. A
     * run's host is only known once its link is resolved, which happens after the drain decided.
     */
    private val slotLock = Mutex()

    /** One entry per running job: the holder of a device slot. */
    private val runs = ConcurrentHashMap<String, Run>()

    /** The whole percent the notification last showed, so a chunk never repaints it. */
    private val shownPercent = ConcurrentHashMap<String, Int>()

    @Volatile
    private var primaryJobId: String? = null

    @Volatile
    private var foreground: DownloadForeground? = null

    @Volatile
    private var foregroundStarted: Boolean = false

    /** The service attaches itself before any action so the runner can draw its notification. */
    fun attach(foreground: DownloadForeground) {
        this.foreground = foreground
    }

    suspend fun handle(action: DownloadServiceAction) {
        when (action) {
            is DownloadServiceAction.Start -> {
                action.jobId?.let { controller.resume(it) }
                drain()
            }

            is DownloadServiceAction.Pause -> {
                runs[action.jobId]?.task?.cancel()
                controller.pause(action.jobId)
                stopWhenIdle()
            }

            is DownloadServiceAction.Cancel -> {
                runs[action.jobId]?.task?.cancel()
                controller.cancel(action.jobId)
                stopWhenIdle()
            }

            is DownloadServiceAction.Retry -> {
                controller.retry(action.jobId)
                drain()
            }
        }
    }

    /**
     * `Service.onTimeout()`: the dataSync quota is spent, so every run parks its offset and the
     * service ends. The jobs stay resumable and the Downloads screen offers Resume.
     */
    suspend fun timeout() {
        runs.values.toList().forEach { run ->
            controller.pause(run.slot.jobId)
            run.task.cancel()
        }
        foreground?.stop()
    }

    /** The service is going away: runs stop and keep their offsets for the next start. */
    fun shutdown() {
        runs.values.toList().forEach { it.task.cancel() }
        scope.cancel()
    }

    private suspend fun drain() = drainLock.withLock {
        val finished = Channel<String>(Channel.UNLIMITED)
        val blocked = ConcurrentHashMap.newKeySet<String>()
        try {
            while (true) {
                val snapshot = settings.snapshot.first()
                val eink = snapshot.einkEnabled
                var filled = true
                for (job in runnableJobs()) {
                    if (runs.size >= snapshot.downloadConcurrency) break
                    if (runs.containsKey(job.id) || job.id in blocked) continue
                    val slot = slotOf(job) ?: continue
                    val busy = DownloadConcurrencyPolicy.refusalFor(
                        candidate = slot,
                        active = activeSlots(),
                        limit = snapshot.downloadConcurrency,
                    )
                    if (busy != null) continue
                    if (!startRun(job, slot, eink, finished, blocked)) {
                        // The platform refused the foreground, so this job waits for a manual resume.
                        controller.pause(job.id)
                        blocked += job.id
                        filled = false
                        break
                    }
                }
                if (!filled) break
                if (runs.isEmpty()) break
                finished.receive()
                val shown = primaryJobId
                if (shown != null && !runs.containsKey(shown)) {
                    primaryJobId = runs.keys.firstOrNull()
                    primaryJobId?.let { id -> jobs.getById(id) }?.let { repaint(it, eink) }
                }
            }
        } finally {
            foreground?.stop()
            foregroundStarted = false
            primaryJobId = null
            shownPercent.clear()
        }
    }

    /**
     * Starts one run and puts it on the foreground notification when it is the first. False means
     * the platform refused the foreground, which only a spent dataSync quota or a background start
     * can do.
     */
    private fun startRun(
        job: DownloadJob,
        slot: DownloadSlot,
        eink: Boolean,
        finished: Channel<String>,
        blocked: MutableSet<String>,
    ): Boolean {
        if (primaryJobId == null && !showPrimary(job, eink)) return false
        controller.occupy(slot)
        val run = Run(slot)
        run.task = scope.launch(start = CoroutineStart.LAZY) {
            runJob(job, eink, finished, blocked)
        }
        runs[job.id] = run
        run.task.start()
        return true
    }

    private suspend fun runJob(
        job: DownloadJob,
        eink: Boolean,
        finished: Channel<String>,
        blocked: MutableSet<String>,
    ) {
        try {
            if (job.kind == DownloadKind.TORBOX && job.state != DownloadState.READY) {
                pollTorBox(job, eink, blocked)
            } else {
                download(job, size = null, eink = eink, blocked = blocked)
            }
        } finally {
            withContext(NonCancellable) {
                runs.remove(job.id)
                shownPercent.remove(job.id)
                val latest = jobs.getById(job.id)
                if (latest == null || latest.state in FINISHED_STATES) controller.release(job.id)
                finished.trySend(job.id)
            }
        }
    }

    /**
     * One mylist walk per poll. The first wait is 30 s and doubles to a 120 s ceiling, so a torrent
     * that finishes late never waits long. A cancelled run stops the loop with no further walk.
     */
    private suspend fun pollTorBox(job: DownloadJob, eink: Boolean, blocked: MutableSet<String>) {
        var current = job
        var waitMillis: Long? = null
        while (true) {
            when (val outcome = torbox.poll(current.id, now())) {
                is TorBoxPollOutcome.Downloading -> current = outcome.job
                is TorBoxPollOutcome.Queued -> current = outcome.job
                is TorBoxPollOutcome.Ready -> {
                    repaint(outcome.job, eink)
                    // A done torrent hands its selected audio file to the device path.
                    val fileSize = outcome.selection.candidate(outcome.job.torboxFileId ?: 0L)?.size
                    download(outcome.job, size = fileSize, eink = eink, blocked = blocked)
                    return
                }
                // A torrent with several audio files waits for the picker on the Downloads screen.
                is TorBoxPollOutcome.ChoiceRequired -> {
                    finish(outcome.job, eink)
                    return
                }
                is TorBoxPollOutcome.Failed -> {
                    finish(outcome.job, eink)
                    return
                }
                TorBoxPollOutcome.Gone -> return
            }
            repaint(current, eink)
            waitMillis = TorBoxJobManager.nextPollDelayMillis(waitMillis)
            sleep(waitMillis)
        }
    }

    private suspend fun download(
        job: DownloadJob,
        size: Long?,
        eink: Boolean,
        blocked: MutableSet<String>,
    ) {
        val request = requests.request(job, size) ?: run {
            // Nothing can serve this job yet, so it stays queued and a later start asks again. A run
            // that streams nothing holds no device slot, so the controller drops it.
            controller.release(job.id)
            blocked += job.id
            return
        }
        val contentKey = assets.getById(job.assetId)?.contentKey ?: run {
            controller.release(job.id)
            blocked += job.id
            return
        }
        val snapshot = settings.snapshot.first()
        // A TorBox link is resolved per run, so its host is only known now: the one-per-source
        // and one-per-host rules are re-checked under the same lock that publishes the slot, and
        // a job whose source or host is busy parks until the next start.
        val slot = DownloadSlot(
            jobId = job.id,
            contentKey = contentKey,
            host = DownloadConcurrencyPolicy.hostOf(request.link),
            sourceId = runs[job.id]?.slot?.sourceId,
        )
        val reserved = slotLock.withLock {
            val busy = DownloadConcurrencyPolicy.refusalFor(
                candidate = slot,
                active = activeSlots(),
                limit = snapshot.downloadConcurrency,
            )
            if (busy != null) return@withLock false
            runs[job.id]?.slot = slot
            controller.occupy(slot)
            true
        }
        if (!reserved) {
            // The job parks without streaming, so its slot goes back to the queue for a later start.
            controller.release(job.id)
            blocked += job.id
            return
        }
        val outcome = engine.download(request.copy(wifiOnly = snapshot.downloadWifiOnly)) { updated ->
            // The engine persists every chunk; only a whole percentage may touch the notification.
            runCatching { repaint(updated, eink) }
        }
        val done = when (outcome) {
            is DownloadOutcome.Linked -> outcome.job
            is DownloadOutcome.Completed -> outcome.job
            is DownloadOutcome.Paused -> outcome.job
            is DownloadOutcome.Cancelled -> outcome.job
            is DownloadOutcome.Failed -> outcome.job
            is DownloadOutcome.Refused -> jobs.getById(job.id)
        }
        if (done != null) finish(done, eink)
    }

    /** A run that ended keeps its own notification: the foreground one goes away with the service. */
    private fun finish(job: DownloadJob, eink: Boolean) {
        shownPercent.remove(job.id)
        notifications.update(job, eink)
        if (job.id == primaryJobId) notificationFor(job, eink)?.let { foreground?.update(it) }
    }

    /** Repaints only when the whole percentage moved: a chunk must not reach the notification. */
    private fun repaint(job: DownloadJob, eink: Boolean) {
        val percent = DownloadNotificationContent.of(job).percent
        if (shownPercent.put(job.id, percent) == percent) return
        if (job.id == primaryJobId) {
            notificationFor(job, eink)?.let { foreground?.update(it) }
        } else {
            notifications.update(job, eink)
        }
    }

    /** False only when the platform refused the foreground for this start. */
    private fun showPrimary(job: DownloadJob, eink: Boolean): Boolean {
        val notification = notificationFor(job, eink) ?: return true
        shownPercent[job.id] = DownloadNotificationContent.of(job).percent
        val service = foreground
        if (foregroundStarted || service == null) {
            service?.update(notification)
            primaryJobId = job.id
            return true
        }
        if (!service.start(notification)) return false
        foregroundStarted = true
        primaryJobId = job.id
        return true
    }

    private fun notificationFor(job: DownloadJob, eink: Boolean): Notification? =
        runCatching { notifications.build(job, eink) }.getOrNull()

    private suspend fun runnableJobs(): List<DownloadJob> =
        jobs.getAll()
            .filter { it.state in RUNNABLE_STATES }
            .sortedBy { it.createdAt }

    private suspend fun slotOf(job: DownloadJob): DownloadSlot? {
        val asset = assets.getById(job.assetId) ?: return null
        // A signed link is never persisted, so the host comes from a slot the screen or a run holds.
        // The source is the asset's primary source row, the same one link resolution serves from.
        val hint = controller.activeSlots().firstOrNull { it.jobId == job.id }
        val sourceId = sources.getByAssetId(job.assetId).firstOrNull { it.isPrimary }?.sourceId
            ?: hint?.sourceId
        return DownloadSlot(job.id, asset.contentKey, hint?.host, sourceId)
    }

    private fun activeSlots(): List<DownloadSlot> = runs.values.map { it.slot }

    private fun stopWhenIdle() {
        if (runs.isEmpty() && !drainLock.isLocked) foreground?.stop()
    }

    private class Run(var slot: DownloadSlot) {
        lateinit var task: Job
    }

    private companion object {
        val RUNNABLE_STATES = setOf(
            DownloadState.QUEUED,
            DownloadState.READY,
            DownloadState.TORBOX_CREATING,
            DownloadState.TORBOX_DOWNLOADING,
        )

        val FINISHED_STATES = setOf(
            DownloadState.COMPLETE,
            DownloadState.CANCELLED,
            DownloadState.FAILED,
        )
    }
}
