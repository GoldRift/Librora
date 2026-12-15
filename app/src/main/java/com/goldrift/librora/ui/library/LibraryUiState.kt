package com.goldrift.librora.ui.library

import androidx.annotation.StringRes
import com.goldrift.librora.R
import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.data.download.EmbeddedCover

enum class LibraryMessage { FILE_NOT_FOUND, NO_APP_CAN_OPEN }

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
