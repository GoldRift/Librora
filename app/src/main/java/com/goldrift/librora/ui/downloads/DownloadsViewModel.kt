package com.goldrift.librora.ui.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.data.download.DownloadController
import com.goldrift.librora.data.download.DownloadServiceStarter
import com.goldrift.librora.data.download.StorageFolder
import com.goldrift.librora.data.torbox.TorBoxFileSelection
import com.goldrift.librora.data.torbox.TorBoxJobManager
import com.goldrift.librora.data.torbox.TorBoxPollOutcome
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal class DownloadSpeedTracker {
    private data class Sample(val bytes: Long, val atMs: Long)

    private val samples = mutableMapOf<String, Sample>()
    private val lastSpeeds = mutableMapOf<String, Long>()

    fun retain(ids: Set<String>) {
        samples.keys.retainAll(ids)
        lastSpeeds.keys.retainAll(ids)
    }

    fun speedFor(job: DownloadJob, nowMs: Long): Long? {
        val bytes = job.bytesDownloaded
        if (job.state != DownloadState.DEVICE_DOWNLOADING || bytes == null) {
            samples.remove(job.id)
            lastSpeeds.remove(job.id)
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
            lastSpeeds.remove(job.id)
            return null
        }
        val elapsedMs = nowMs - prior.atMs
        if (elapsedMs < 1_000L) return lastSpeeds[job.id]
        if (deltaBytes == 0L) {
            samples[job.id] = Sample(bytes, nowMs)
            return lastSpeeds[job.id]
        }
        val speed = deltaBytes * 1_000L / elapsedMs
        samples[job.id] = Sample(bytes, nowMs)
        lastSpeeds[job.id] = speed
        return speed
    }
}

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val controller: DownloadController,
    private val database: LibroraDatabase,
    private val starter: DownloadServiceStarter,
    private val folder: StorageFolder,
    private val torbox: TorBoxJobManager,
    private val now: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    private val tracker = DownloadSpeedTracker()
    private val revision = MutableStateFlow(0)
    private val folderMessageState = MutableStateFlow<DownloadsFolderMessage?>(null)
    private val pickerState = MutableStateFlow<TorBoxPickerUiState?>(null)
    private var pendingSelection: TorBoxFileSelection? = null

    val state: StateFlow<DownloadsUiState> = combine(
        combine(
            controller.observeJobs(),
            database.assetDao().observeAll(),
            database.workDao().observeAll(),
            revision,
        ) { jobs, assets, works, _ -> Triple(jobs, assets, works) },
        combine(folderMessageState, pickerState) { folderMessage, picker -> folderMessage to picker },
    ) { (jobs, assets, works), (folderMessage, picker) ->
        tracker.retain(jobs.map { it.id }.toSet())
        buildDownloadsUiState(
            jobs = jobs,
            assets = assets,
            works = works,
            folderAccessible = folder.isAccessible(),
            speedFor = { tracker.speedFor(it, now()) },
            folderMessage = folderMessage,
            picker = picker,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadsUiState())

    fun openPicker(jobId: String, title: String = "") {
        viewModelScope.launch {
            pendingSelection = null
            pickerState.value = TorBoxPickerUiState(jobId, title, emptyList(), isLoading = true)
            when (val outcome = torbox.poll(jobId)) {
                is TorBoxPollOutcome.ChoiceRequired -> {
                    pendingSelection = outcome.selection
                    pickerState.value = torBoxPickerState(jobId, title, outcome.selection, isLoading = false)
                }

                is TorBoxPollOutcome.Ready -> {
                    pickerState.value = null
                    if (folder.isAccessible()) starter.start(jobId)
                }

                else -> {
                    pickerState.value = null
                    revision.value++
                }
            }
        }
    }

    fun pickCandidate(fileId: Long) {
        viewModelScope.launch {
            val picker = pickerState.value ?: return@launch
            val selection = pendingSelection ?: return@launch
            // Gate before selectFile: with no folder, nothing is written and the runner never starts.
            if (!folder.isAccessible()) return@launch
            when (torbox.selectFile(picker.jobId, fileId, selection)) {
                is TorBoxPollOutcome.Ready -> {
                    pickerState.value = null
                    pendingSelection = null
                    starter.start(picker.jobId)
                }

                else -> {
                    pickerState.value = null
                    pendingSelection = null
                    revision.value++
                }
            }
        }
    }

    fun closePicker() {
        pickerState.value = null
        pendingSelection = null
    }

    fun onFolderPicked(treeUri: String) {
        viewModelScope.launch {
            val granted = folder.remember(treeUri)
            folderMessageState.value = if (granted) null else DownloadsFolderMessage.REFUSED
            revision.value++
        }
    }

    fun dismissFolderMessage() {
        folderMessageState.value = null
    }

    fun resume(jobId: String) {
        viewModelScope.launch {
            if (!folder.isAccessible()) return@launch
            val job = database.downloadJobDao().getById(jobId) ?: return@launch
            if (job.state != DownloadState.PAUSED || job.errorCode == TORBOX_SELECTION_REQUIRED) return@launch
            controller.resume(jobId)
            starter.start(jobId)
        }
    }

    fun retry(jobId: String) {
        viewModelScope.launch {
            if (!folder.isAccessible()) return@launch
            val job = database.downloadJobDao().getById(jobId) ?: return@launch
            if (job.state != DownloadState.FAILED) return@launch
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
