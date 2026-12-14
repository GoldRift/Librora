package com.goldrift.librora.ui.library

import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.Tag
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.database.WorkTag
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.LocalState
import androidx.annotation.StringRes
import com.goldrift.librora.R
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.data.download.EmbeddedCover
import com.goldrift.librora.domain.library.ImportOutcome

enum class LibrarySort { TITLE, AUTHOR, YEAR, RECENT }

data class LibraryAssetSummary(
    val assetId: String,
    val format: AssetFormat,
    val localState: LocalState,
    val sizeBytes: Long?,
    val hasUri: Boolean,
    val hasOpenJob: Boolean,
)

data class LibraryRow(
    val workId: String,
    val title: String,
    val author: String?,
    val narrator: String?,
    val year: Int?,
    val tagNames: List<String>,
    val imported: Boolean,
    val assets: List<LibraryAssetSummary>,
    val coverUrl: String? = null,
    val embeddedCover: EmbeddedCover? = null,
    val mediaType: MediaType = MediaType.EBOOK,
)

data class LibraryUiState(
    val rows: List<LibraryRow>,
    val availableTags: List<Tag>,
)

enum class LibraryMessage { FILE_NOT_FOUND, NO_APP_CAN_OPEN }

enum class LibraryFolderMessage { REFUSED }

sealed interface LibraryImportState {
    data class Importing(val current: Int, val total: Int, val currentFileName: String = "") : LibraryImportState
    data class Report(val lines: List<String>) : LibraryImportState
}

internal fun importOutcomeLine(outcome: ImportOutcome): String = when (outcome) {
    is ImportOutcome.Imported -> "${outcome.fileName}: Imported"
    is ImportOutcome.Linked -> "${outcome.fileName}: Linked"
    is ImportOutcome.AlreadyHeld -> "${outcome.fileName}: Already in library"
    is ImportOutcome.Refused -> "${outcome.fileName}: ${outcome.reason}"
}

@StringRes
internal fun libraryMessageRes(message: LibraryMessage): Int = when (message) {
    LibraryMessage.FILE_NOT_FOUND -> R.string.library_file_not_found
    LibraryMessage.NO_APP_CAN_OPEN -> R.string.library_no_app_can_open
}

sealed interface LibraryDetailUiState {
    data object Loading : LibraryDetailUiState

    data class Unavailable(val workId: String) : LibraryDetailUiState

    data class Ready(val detail: LibraryWorkDetail) : LibraryDetailUiState
}

// The nav argument is the source of truth: a retained Ready for another work must never render.
internal fun LibraryDetailUiState.detailForWork(workId: String): LibraryWorkDetail? =
    (this as? LibraryDetailUiState.Ready)?.detail?.takeIf { it.workId == workId }

internal fun LibraryDetailUiState.isUnavailableForWork(workId: String): Boolean =
    this is LibraryDetailUiState.Unavailable && this.workId == workId

data class LibraryAssetDetail(
    val assetId: String,
    val format: AssetFormat,
    val mediaType: MediaType,
    val localState: LocalState,
    val statusText: String,
    val sizeBytes: Long?,
    val sourceLabels: List<String>,
    val canOpenShare: Boolean,
    val magnetUri: String?,
    val showInDownloads: Boolean,
)

data class LibraryWorkDetail(
    val workId: String,
    val title: String,
    val author: String?,
    val narrator: String?,
    val description: String?,
    val language: String?,
    val publisher: String?,
    val year: Int?,
    val tags: List<Tag>,
    val assets: List<LibraryAssetDetail>,
    val coverUrl: String? = null,
    val embeddedCover: EmbeddedCover? = null,
)

internal fun normalizeDisplayAuthor(author: String?): String? =
    author?.trim()?.trimEnd(',', ';')?.trim()?.takeIf { it.isNotEmpty() }

internal fun effectiveAssetLocalState(asset: Asset, jobsForAsset: List<DownloadJob>): LocalState {
    if (asset.localState == LocalState.READY || asset.localState == LocalState.MISSING) {
        return asset.localState
    }
    val latestJob = jobsForAsset.maxWithOrNull(
        compareBy<DownloadJob> { it.updatedAt }.thenBy { it.createdAt }.thenBy { it.id },
    ) ?: return asset.localState
    return when (latestJob.state) {
        DownloadState.FAILED -> LocalState.FAILED
        DownloadState.RESOLVING,
        DownloadState.TORBOX_CREATING,
        DownloadState.TORBOX_DOWNLOADING,
        DownloadState.DEVICE_DOWNLOADING,
        DownloadState.VERIFYING,
        -> LocalState.DOWNLOADING
        DownloadState.QUEUED,
        DownloadState.READY,
        DownloadState.PAUSED,
        -> LocalState.QUEUED
        DownloadState.COMPLETE,
        DownloadState.CANCELLED,
        -> asset.localState
    }
}

internal fun libraryAssetStatusText(state: LocalState): String = when (state) {
    LocalState.REMOTE -> "Not downloaded"
    LocalState.QUEUED -> "Queued"
    LocalState.DOWNLOADING -> "Downloading"
    LocalState.READY -> "Downloaded"
    LocalState.FAILED -> "Failed"
    LocalState.MISSING -> "File not found"
}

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

internal fun buildLibraryUiState(
    works: List<Work>,
    assets: List<Asset>,
    tags: List<Tag>,
    workTags: List<WorkTag>,
    jobs: List<DownloadJob>,
    sort: LibrarySort = LibrarySort.TITLE,
    mediaType: MediaType? = null,
    tagId: String? = null,
    query: String = "",
): LibraryUiState {
    val assetsByWork = assets.groupBy { it.workId }
    val tagsById = tags.associateBy { it.id }
    val tagNamesByWork = workTags.groupBy { it.workId }.mapValues { (_, links) ->
        links.mapNotNull { tagsById[it.tagId] }
            .sortedWith(compareBy<Tag> { it.name.lowercase() }.thenBy { it.id })
            .map { it.name }
    }
    val workIdsByTag = workTags.groupBy { it.tagId }.mapValues { (_, links) -> links.map { it.workId }.toSet() }
    val jobsByAsset = jobs.groupBy { it.assetId }
    val openAssetIds = jobs.filter { it.state in OPEN_JOB_STATES }.map { it.assetId }.toSet()
    val trimmedQuery = query.trim().lowercase()

    fun matches(work: Work, held: List<Asset>): Boolean {
        if (mediaType != null && held.none { it.mediaType == mediaType }) return false
        if (tagId != null && work.id !in (workIdsByTag[tagId] ?: emptySet())) return false
        if (trimmedQuery.isNotEmpty()) {
            val hit = listOf(work.title, work.author, work.narrator)
                .any { it != null && it.lowercase().contains(trimmedQuery) }
            if (!hit) return false
        }
        return true
    }

    val comparator: Comparator<Work> = when (sort) {
        LibrarySort.TITLE -> compareBy<Work> { (it.sortTitle ?: it.title).lowercase() }
            .thenBy { it.title.lowercase() }
            .thenBy { it.id }
        LibrarySort.AUTHOR -> compareBy<Work> { if (it.author == null) 1 else 0 }
            .thenBy { it.author?.lowercase() ?: "" }
            .thenBy { it.title.lowercase() }
            .thenBy { it.id }
        LibrarySort.YEAR -> compareBy<Work> { if (it.year == null) 1 else 0 }
            .thenBy { it.year ?: Int.MAX_VALUE }
            .thenBy { it.title.lowercase() }
            .thenBy { it.id }
        LibrarySort.RECENT -> compareByDescending<Work> { it.createdAt }
            .thenBy { it.title.lowercase() }
            .thenBy { it.id }
    }

    val rows = works
        .filter { !assetsByWork[it.id].isNullOrEmpty() }
        .filter { matches(it, assetsByWork.getValue(it.id)) }
        .sortedWith(comparator)
        .map { work ->
            val workAssets = assetsByWork.getValue(work.id)
            LibraryRow(
                workId = work.id,
                title = work.title,
                author = normalizeDisplayAuthor(work.author),
                narrator = work.narrator,
                year = work.year,
                tagNames = tagNamesByWork[work.id] ?: emptyList(),
                imported = work.metadataSource == "IMPORT",
                assets = workAssets.map { asset ->
                    LibraryAssetSummary(
                        assetId = asset.id,
                        format = asset.format,
                        localState = effectiveAssetLocalState(asset, jobsByAsset[asset.id].orEmpty()),
                        sizeBytes = asset.sizeBytes,
                        hasUri = !asset.localUri.isNullOrBlank(),
                        hasOpenJob = asset.id in openAssetIds,
                    )
                },
                coverUrl = work.coverUrl,
                mediaType = workAssets.firstOrNull()?.mediaType ?: MediaType.EBOOK,
            )
        }

    val usedTagIds = workTags.map { it.tagId }.toSet()
    val availableTags = tags
        .filter { it.id in usedTagIds }
        .sortedWith(compareBy<Tag> { it.name.lowercase() }.thenBy { it.id })

    return LibraryUiState(rows = rows, availableTags = availableTags)
}
