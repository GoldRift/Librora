package com.goldrift.librora.ui.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.data.download.DownloadController
import com.goldrift.librora.data.download.DownloadServiceStarter
import com.goldrift.librora.data.download.StorageFolder
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal class DownloadSpeedTracker {
    private data class Sample(val bytes: Long, val atMs: Long)

    private val samples = mutableMapOf<String, Sample>()

    fun retain(ids: Set<String>) {
        samples.keys.retainAll(ids)
    }

    fun speedFor(job: DownloadJob, nowMs: Long): Long? {
        val bytes = job.bytesDownloaded
        if (job.state != DownloadState.DEVICE_DOWNLOADING || bytes == null) {
            samples.remove(job.id)
            return null
        }
        val prior = samples[job.id]
        if (prior == null) {
            samples[job.id] = Sample(bytes, nowMs)
            return null
        }
        val deltaBytes = bytes - prior.bytes
        if (deltaBytes < 0L) {
            samples[job.id] = Sample(bytes, nowMs)
            return null
        }
        val elapsedMs = nowMs - prior.atMs
        if (elapsedMs < 1_000L) return null
        if (deltaBytes == 0L) {
            samples[job.id] = Sample(bytes, nowMs)
            return null
        }
        val speed = deltaBytes * 1_000L / elapsedMs
        samples[job.id] = Sample(bytes, nowMs)
        return speed
    }
}

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val controller: DownloadController,
    database: LibroraDatabase,
    private val starter: DownloadServiceStarter,
    private val folder: StorageFolder,
    private val now: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    private val tracker = DownloadSpeedTracker()

    val state: StateFlow<DownloadsUiState> = combine(
        controller.observeJobs(),
        database.assetDao().observeAll(),
        database.workDao().observeAll(),
    ) { jobs, assets, works ->
        tracker.retain(jobs.map { it.id }.toSet())
        buildDownloadsUiState(
            jobs = jobs,
            assets = assets,
            works = works,
            folderAccessible = folder.isAccessible(),
        ) { tracker.speedFor(it, now()) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadsUiState())

    fun resume(jobId: String) {
        viewModelScope.launch {
            if (!folder.isAccessible()) return@launch
            controller.resume(jobId)
            starter.start(jobId)
        }
    }

    fun retry(jobId: String) {
        viewModelScope.launch {
            if (!folder.isAccessible()) return@launch
            controller.retry(jobId)
            starter.start(jobId)
        }
    }

    fun pause(jobId: String) {
        viewModelScope.launch { controller.pause(jobId) }
    }

    fun cancel(jobId: String) {
        viewModelScope.launch { controller.cancel(jobId) }
    }

    fun clearFinished() {
        viewModelScope.launch { controller.clearFinished() }
    }
}
