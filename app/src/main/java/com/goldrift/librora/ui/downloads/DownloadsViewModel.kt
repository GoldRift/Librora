package com.goldrift.librora.ui.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.AssetSource
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MagnetUri
import com.goldrift.librora.data.download.DocumentProbe
import com.goldrift.librora.data.download.DownloadController
import com.goldrift.librora.data.download.DownloadMimeTypes
import com.goldrift.librora.data.download.DownloadServiceStarter
import com.goldrift.librora.data.download.EmbeddedCover
import com.goldrift.librora.data.download.EmbeddedCoverExtractor
import com.goldrift.librora.data.download.LibraryFileActions
import com.goldrift.librora.data.download.StorageFolder
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.sources.SourceLabelProvider
import com.goldrift.librora.data.torbox.TorBoxFileSelection
import com.goldrift.librora.data.torbox.TorBoxJobManager
import com.goldrift.librora.data.torbox.TorBoxPollOutcome
import com.goldrift.librora.domain.library.DeleteFromLibrary
import com.goldrift.librora.ui.library.LibraryAssetDetail
import com.goldrift.librora.ui.library.LibraryDetailUiState
import com.goldrift.librora.ui.library.LibraryMessage
import com.goldrift.librora.ui.library.LibraryWorkDetail
import com.goldrift.librora.ui.library.effectiveAssetLocalState
import com.goldrift.librora.ui.library.libraryAssetStatusText
import com.goldrift.librora.ui.library.normalizeDisplayAuthor
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

data class WorkDetailViewModelState(
    val message: LibraryMessage? = null,
    val einkGrayscaleCovers: Boolean = true,
)

private data class DownloadsData(
    val works: List<Work>,
    val assets: List<Asset>,
    val sources: List<AssetSource>,
    val jobs: List<DownloadJob>,
)

private val OPEN_JOB_STATES = setOf(
    DownloadState.QUEUED,
    DownloadState.RESOLVING,
    DownloadState.TORBOX_CREATING,
    DownloadState.TORBOX_DOWNLOADING,
    DownloadState.READY,
    DownloadState.DEVICE_DOWNLOADING,
    DownloadState.VERIFYING,
    DownloadState.PAUSED,
)

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val controller: DownloadController,
    private val database: LibroraDatabase,
    private val starter: DownloadServiceStarter,
    private val folder: StorageFolder,
    private val torbox: TorBoxJobManager,
    private val delete: DeleteFromLibrary,
    private val fileActions: LibraryFileActions,
    private val documents: DocumentProbe,
    private val embeddedCovers: EmbeddedCoverExtractor,
    private val labelProvider: SourceLabelProvider,
    settings: LibroraSettings,
    private val now: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    private val tracker = DownloadSpeedTracker()
    private val revision = MutableStateFlow(0)
    private val folderMessageState = MutableStateFlow<DownloadsFolderMessage?>(null)
    private val pickerState = MutableStateFlow<TorBoxPickerUiState?>(null)
    private val messageState = MutableStateFlow<LibraryMessage?>(null)
    private val selectedWorkId = MutableStateFlow<String?>(null)
    private val grayscaleState = MutableStateFlow(true)
    private val coverResolved = mutableSetOf<String>()
    private val embeddedCoverByWork = MutableStateFlow<Map<String, EmbeddedCover>>(emptyMap())
    private var pendingSelection: TorBoxFileSelection? = null

    init {
        viewModelScope.launch {
            settings.einkGrayscaleCovers.collect { grayscaleState.value = it }
        }
    }

    // Cold flow, not a StateFlow with an empty initial value: downstream stateIn
    // initials (Loading / empty list) then hold until the DAOs first emit for real.
    private val data: Flow<DownloadsData> = combine(
        database.workDao().observeAll(),
        database.assetDao().observeAll(),
        database.assetSourceDao().observeAll(),
        controller.observeJobs(),
    ) { works, assets, sources, jobs -> DownloadsData(works, assets, sources, jobs) }

    val state: StateFlow<DownloadsUiState> = combine(
        combine(data, revision) { d, _ -> d },
        combine(folderMessageState, pickerState) { folderMessage, picker -> folderMessage to picker },
        messageState,
    ) { d, (folderMessage, picker), message ->
        tracker.retain(d.jobs.map { it.id }.toSet())
        buildDownloadsUiState(
            jobs = d.jobs,
            assets = d.assets,
            works = d.works,
            folderAccessible = folder.isAccessible(),
            speedFor = { tracker.speedFor(it, now()) },
            folderMessage = folderMessage,
            picker = picker,
            message = message,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadsUiState())

    val detailState: StateFlow<WorkDetailViewModelState> = combine(
        messageState,
        grayscaleState,
    ) { message, grayscale -> WorkDetailViewModelState(message = message, einkGrayscaleCovers = grayscale) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WorkDetailViewModelState())

    val detail: StateFlow<LibraryDetailUiState> =
        combine(data, selectedWorkId, revision, embeddedCoverByWork) { d, workId, _, embeddedCoversByWork ->
            workId ?: return@combine LibraryDetailUiState.Loading
            val work = d.works.firstOrNull { it.id == workId }
                ?: return@combine LibraryDetailUiState.Unavailable(workId)
            val workAssets = d.assets.filter { it.workId == work.id }
            if (workAssets.isEmpty()) return@combine LibraryDetailUiState.Unavailable(workId)
            val sourcesByAsset = d.sources.groupBy { it.assetId }
            val jobsByAsset = d.jobs.groupBy { it.assetId }
            val openOrFailedAssetIds = d.jobs
                .filter { it.state in OPEN_JOB_STATES || it.state == DownloadState.FAILED }
                .map { it.assetId }
                .toSet()
            // DocumentProbe.exists is a sync resolver query; keep it off Main (see AndroidSafeDocumentWriter.delete).
            val canOpenShareByAsset = withContext(Dispatchers.IO) {
                workAssets.associate { asset ->
                    val uri = asset.localUri?.takeIf { it.isNotBlank() }
                    asset.id to (asset.localState == LocalState.READY && uri != null && documents.exists(uri))
                }
            }
            LibraryDetailUiState.Ready(LibraryWorkDetail(
                workId = work.id,
                title = work.title,
                author = normalizeDisplayAuthor(work.author),
                narrator = work.narrator,
                description = work.description,
                language = work.language,
                publisher = work.publisher,
                year = work.year,
                coverUrl = work.coverUrl,
                embeddedCover = embeddedCoversByWork[work.id],
                assets = workAssets.map { asset ->
                    val sources = sourcesByAsset[asset.id].orEmpty()
                        .sortedWith(compareByDescending<AssetSource> { it.isPrimary }.thenBy { it.firstSeenAt }.thenBy { it.id })
                    val effectiveState = effectiveAssetLocalState(asset, jobsByAsset[asset.id].orEmpty())
                    LibraryAssetDetail(
                        assetId = asset.id,
                        format = asset.format,
                        mediaType = asset.mediaType,
                        localState = effectiveState,
                        statusText = libraryAssetStatusText(effectiveState),
                        sizeBytes = asset.sizeBytes,
                        sourceLabels = sources.map { labelProvider.nameFor(it.sourceId) ?: it.sourceId.value },
                        canOpenShare = canOpenShareByAsset[asset.id] == true,
                        magnetUri = if (asset.localState == LocalState.REMOTE && asset.canonicalHashType == HashType.BTIH) {
                            asset.canonicalHashValue?.let { MagnetUri.btih(it, work.title) }
                        } else {
                            null
                        },
                        showInDownloads = asset.id in openOrFailedAssetIds,
                    )
                },
            ))
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryDetailUiState.Loading)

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

    fun dismissMessage() {
        messageState.value = null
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
        viewModelScope.launch {
            controller.cancel(jobId)
            // Cancelled rows have no section: drop them so they do not pile up unseen.
            controller.clearFinished()
        }
    }

    fun setWork(workId: String) {
        selectedWorkId.value = workId
        ensureCover(workId)
    }

    /** Resolves the work's cover once per session by extracting it live from a ready book file.
     * Nothing is written to the library folder; source cover URLs stay remote. */
    fun ensureCover(workId: String) {
        viewModelScope.launch { resolveCover(workId) }
    }

    private suspend fun resolveCover(workId: String) {
        if (!coverResolved.add(workId)) return
        val readyAssets = database.assetDao().getByWorkId(workId)
            .filter { it.localState == LocalState.READY && !it.localUri.isNullOrBlank() }
        for (asset in readyAssets) {
            val uri = asset.localUri ?: continue
            val cover = coverAttempt { embeddedCovers.extract(uri, asset.format) } ?: continue
            embeddedCoverByWork.update { it + (workId to cover) }
            return
        }
    }

    private suspend fun <T> coverAttempt(block: suspend () -> T): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        null
    }

    fun clearDownloaded() {
        viewModelScope.launch { delete.clearDownloaded() }
    }

    fun deleteAsset(assetId: String) {
        viewModelScope.launch { delete.deleteAsset(assetId) }
    }

    fun deleteWork(workId: String) {
        viewModelScope.launch {
            embeddedCoverByWork.update { it - workId }
            delete.deleteWork(workId)
        }
    }

    fun openAsset(assetId: String) {
        viewModelScope.launch {
            val asset = database.assetDao().getById(assetId) ?: return@launch
            val uri = asset.localUri?.takeIf { it.isNotBlank() }
            if (uri == null || !withContext(Dispatchers.IO) { documents.exists(uri) }) {
                messageState.value = LibraryMessage.FILE_NOT_FOUND
                return@launch
            }
            if (!fileActions.open(uri, DownloadMimeTypes.of(asset.format))) {
                messageState.value = LibraryMessage.NO_APP_CAN_OPEN
            }
        }
    }

    fun shareAsset(assetId: String) {
        viewModelScope.launch {
            val asset = database.assetDao().getById(assetId) ?: return@launch
            val uri = asset.localUri?.takeIf { it.isNotBlank() }
            if (uri == null || !withContext(Dispatchers.IO) { documents.exists(uri) }) {
                messageState.value = LibraryMessage.FILE_NOT_FOUND
                return@launch
            }
            val title = database.workDao().getById(asset.workId)?.title ?: ""
            if (!fileActions.share(uri, DownloadMimeTypes.of(asset.format), title)) {
                messageState.value = LibraryMessage.NO_APP_CAN_OPEN
            }
        }
    }
}
