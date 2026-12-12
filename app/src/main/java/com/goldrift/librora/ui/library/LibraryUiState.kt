package com.goldrift.librora.ui.library

import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.Tag
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.database.WorkTag
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType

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
)

data class LibraryUiState(
    val rows: List<LibraryRow>,
    val availableTags: List<Tag>,
)

enum class LibraryMessage { FILE_NOT_FOUND, NO_APP_CAN_OPEN }

enum class LibraryFolderMessage { REFUSED }

internal fun libraryMessageText(message: LibraryMessage): String = when (message) {
    LibraryMessage.FILE_NOT_FOUND -> "File not found"
    LibraryMessage.NO_APP_CAN_OPEN -> "No app can open this file"
}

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
)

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
            LibraryRow(
                workId = work.id,
                title = work.title,
                author = work.author,
                narrator = work.narrator,
                year = work.year,
                tagNames = tagNamesByWork[work.id] ?: emptyList(),
                imported = work.metadataSource == "IMPORT",
                assets = assetsByWork.getValue(work.id).map { asset ->
                    LibraryAssetSummary(
                        assetId = asset.id,
                        format = asset.format,
                        localState = asset.localState,
                        sizeBytes = asset.sizeBytes,
                        hasUri = !asset.localUri.isNullOrBlank(),
                        hasOpenJob = asset.id in openAssetIds,
                    )
                },
            )
        }

    val usedTagIds = workTags.map { it.tagId }.toSet()
    val availableTags = tags
        .filter { it.id in usedTagIds }
        .sortedWith(compareBy<Tag> { it.name.lowercase() }.thenBy { it.id })

    return LibraryUiState(rows = rows, availableTags = availableTags)
}
