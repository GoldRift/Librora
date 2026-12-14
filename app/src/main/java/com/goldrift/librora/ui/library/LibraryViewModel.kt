package com.goldrift.librora.ui.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.AssetSource
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.Tag
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.database.WorkTag
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MagnetUri
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.data.download.DocumentProbe
import com.goldrift.librora.data.download.EmbeddedCover
import com.goldrift.librora.data.download.EmbeddedCoverExtractor
import com.goldrift.librora.data.download.DownloadController
import com.goldrift.librora.data.download.DownloadMimeTypes
import com.goldrift.librora.data.download.LibraryFileActions
import com.goldrift.librora.data.download.StorageFolder
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.sources.SourceLabelProvider
import com.goldrift.librora.domain.library.DeleteFromLibrary
import com.goldrift.librora.domain.library.FolderClaim
import com.goldrift.librora.domain.library.LibraryImport
import com.goldrift.librora.domain.library.LibraryTags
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

data class LibraryViewModelState(
    val rows: List<LibraryRow> = emptyList(),
    val availableTags: List<Tag> = emptyList(),
    val sort: LibrarySort = LibrarySort.TITLE,
    val mediaType: MediaType? = null,
    val tagId: String? = null,
    val query: String = "",
    // Raw works non-empty; asset-less works still count here though they yield no rows.
    val hasAnyWorks: Boolean = false,
    val folderAccessible: Boolean = false,
    val folderCandidateCount: Int = 0,
    val folderMessage: LibraryFolderMessage? = null,
    val message: LibraryMessage? = null,
    val einkGrayscaleCovers: Boolean = true,
    val importState: LibraryImportState? = null,
)

private data class LibraryFilters(
    val sort: LibrarySort = LibrarySort.TITLE,
    val mediaType: MediaType? = null,
    val tagId: String? = null,
    val query: String = "",
)

private data class LibraryData(
    val works: List<Work>,
    val assets: List<Asset>,
    val tags: List<Tag>,
    val workTags: List<WorkTag>,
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
class LibraryViewModel @Inject constructor(
    private val database: LibroraDatabase,
    private val controller: DownloadController,
    private val folder: StorageFolder,
    private val tags: LibraryTags,
    private val delete: DeleteFromLibrary,
    private val fileActions: LibraryFileActions,
    private val documents: DocumentProbe,
    private val embeddedCovers: EmbeddedCoverExtractor,
    private val importer: LibraryImport,
    private val folderClaim: FolderClaim,
    private val labelProvider: SourceLabelProvider,
    settings: LibroraSettings,
) : ViewModel() {

    private val revision = MutableStateFlow(0)
    private val filters = MutableStateFlow(LibraryFilters())
    private val folderMessageState = MutableStateFlow<LibraryFolderMessage?>(null)
    private val messageState = MutableStateFlow<LibraryMessage?>(null)
    private val selectedWorkId = MutableStateFlow<String?>(null)
    private val grayscaleState = MutableStateFlow(true)
    private val importStateFlow = MutableStateFlow<LibraryImportState?>(null)
    private val folderCandidateCountFlow = MutableStateFlow(0)
    private val coverResolved = mutableSetOf<String>()
    private val embeddedCoverByWork = MutableStateFlow<Map<String, EmbeddedCover>>(emptyMap())

    init {
        viewModelScope.launch {
            settings.einkGrayscaleCovers.collect { grayscaleState.value = it }
        }
        refreshFolderCandidates()
    }

    // Cold flow, not a StateFlow with an empty initial value: downstream stateIn
    // initials (Loading / empty list) then hold until the DAOs first emit for real.
    private val data: Flow<LibraryData> = combine(
        combine(
            database.workDao().observeAll(),
            database.assetDao().observeAll(),
            database.tagDao().observeAll(),
        ) { works, assets, allTags -> Triple(works, assets, allTags) },
        combine(
            database.tagDao().observeAllWorkTags(),
            database.assetSourceDao().observeAll(),
            controller.observeJobs(),
        ) { workTags, sources, jobs -> Triple(workTags, sources, jobs) },
    ) { (works, assets, allTags), (workTags, sources, jobs) ->
        LibraryData(works, assets, allTags, workTags, sources, jobs)
    }

    val state: StateFlow<LibraryViewModelState> = combine(
        combine(data, filters, revision) { d, f, _ -> d to f },
        combine(folderMessageState, messageState, importStateFlow) { folderMessage, message, importState ->
            Triple(folderMessage, message, importState)
        },
        grayscaleState,
        folderCandidateCountFlow,
        embeddedCoverByWork,
    ) { (d, f), (folderMessage, message, importState), grayscale, folderCandidateCount, embeddedCoversByWork ->
        // An unknown or unused tag id filters nothing, per the S8.2 acceptance criteria.
        val usedTagIds = d.workTags.map { it.tagId }.toSet()
        val effectiveTagId = f.tagId?.takeIf { it in usedTagIds }
        val built = buildLibraryUiState(
            works = d.works,
            assets = d.assets,
            tags = d.tags,
            workTags = d.workTags,
            jobs = d.jobs,
            sort = f.sort,
            mediaType = f.mediaType,
            tagId = effectiveTagId,
            query = f.query,
        )
        LibraryViewModelState(
            rows = built.rows.map { row ->
                val cover = embeddedCoversByWork[row.workId]
                if (cover == null) row else row.copy(embeddedCover = cover)
            },
            availableTags = built.availableTags,
            sort = f.sort,
            mediaType = f.mediaType,
            tagId = f.tagId,
            query = f.query,
            hasAnyWorks = d.works.isNotEmpty(),
            folderAccessible = folder.isAccessible(),
            folderCandidateCount = folderCandidateCount,
            folderMessage = folderMessage,
            message = message,
            einkGrayscaleCovers = grayscale,
            importState = importState,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryViewModelState())

    val detail: StateFlow<LibraryDetailUiState> = combine(data, selectedWorkId, revision, embeddedCoverByWork) { d, workId, _, embeddedCoversByWork ->
        workId ?: return@combine LibraryDetailUiState.Loading
        val work = d.works.firstOrNull { it.id == workId }
            ?: return@combine LibraryDetailUiState.Unavailable(workId)
        val workAssets = d.assets.filter { it.workId == work.id }
        if (workAssets.isEmpty()) return@combine LibraryDetailUiState.Unavailable(workId)
        val tagsById = d.tags.associateBy { it.id }
        val workTags = d.workTags.filter { it.workId == work.id }
            .mapNotNull { tagsById[it.tagId] }
            .sortedWith(compareBy<Tag> { it.name.lowercase() }.thenBy { it.id })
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
            tags = workTags,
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

    fun onSortChange(sort: LibrarySort) {
        filters.update { it.copy(sort = sort) }
    }

    fun onMediaTypeChange(mediaType: MediaType?) {
        filters.update { it.copy(mediaType = mediaType) }
    }

    fun onTagChange(tagId: String?) {
        filters.update { it.copy(tagId = tagId) }
    }

    fun onQueryChange(query: String) {
        filters.update { it.copy(query = query) }
    }

    fun onFolderPicked(treeUri: String) {
        viewModelScope.launch {
            val granted = folder.remember(treeUri)
            folderMessageState.value = if (granted) null else LibraryFolderMessage.REFUSED
            revision.value++
            refreshFolderCandidatesNow()
        }
    }

    fun dismissFolderMessage() {
        folderMessageState.value = null
    }

    fun dismissMessage() {
        messageState.value = null
    }

    fun importUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val lines = mutableListOf<String>()
            uris.forEachIndexed { index, uri ->
                importStateFlow.value = LibraryImportState.Importing(
                    current = index + 1,
                    total = uris.size,
                )
                lines += importOutcomeLine(importer.import(uri))
            }
            importStateFlow.value = LibraryImportState.Report(lines.toList())
        }
    }

    fun importFromFolder() {
        if (importStateFlow.value is LibraryImportState.Importing) return
        viewModelScope.launch {
            if (!folder.isAccessible()) {
                folderCandidateCountFlow.value = 0
                return@launch
            }
            val candidates = withContext(Dispatchers.IO) { folderClaim.claimableCandidates() }
            if (candidates.isEmpty()) {
                folderCandidateCountFlow.value = 0
                return@launch
            }
            val lines = mutableListOf<String>()
            candidates.forEachIndexed { index, candidate ->
                importStateFlow.value = LibraryImportState.Importing(
                    current = index + 1,
                    total = candidates.size,
                    currentFileName = candidate.displayName,
                )
                lines += importOutcomeLine(withContext(Dispatchers.IO) { folderClaim.claim(candidate) })
            }
            importStateFlow.value = LibraryImportState.Report(lines.toList())
            refreshFolderCandidatesNow()
        }
    }

    private fun refreshFolderCandidates() {
        viewModelScope.launch { refreshFolderCandidatesNow() }
    }

    private suspend fun refreshFolderCandidatesNow() {
        folderCandidateCountFlow.value = if (folder.isAccessible()) {
            withContext(Dispatchers.IO) { folderClaim.claimableCandidates().size }
        } else {
            0
        }
    }

    fun dismissImportReport() {
        if (importStateFlow.value is LibraryImportState.Report) importStateFlow.value = null
    }

    fun addTagByName(workId: String, name: String) {
        viewModelScope.launch {
            val tag = tags.getOrCreateTag(name) ?: return@launch
            tags.assignTag(workId, tag.id)
        }
    }

    fun removeTag(workId: String, tagId: String) {
        viewModelScope.launch { tags.removeTag(workId, tagId) }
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
