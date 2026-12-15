package com.goldrift.librora.ui.downloads

import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.data.torbox.TorBoxFileSelection
import com.goldrift.librora.ui.library.LibraryMessage
import com.goldrift.librora.ui.library.libraryAssetStatusText

internal const val TORBOX_SELECTION_REQUIRED = "TORBOX_SELECTION_REQUIRED"

data class DownloadRow(
    val jobId: String,
    val assetId: String,
    val workId: String?,
    val title: String,
    val kind: DownloadKind,
    val state: DownloadState,
    val phaseText: String,
    val isSelectionRequired: Boolean,
    val progress: Float?,
    val bytesDownloaded: Long?,
    val bytesTotal: Long?,
    val speedBytesPerSecond: Long?,
    val errorMessage: String?,
    val torboxActiveDownloads: Int?,
    val torboxActiveLimit: Int?,
    val createdAt: Long,
    val updatedAt: Long,
    val noFolderSet: Boolean,
    val format: AssetFormat? = null,
    val assetSizeBytes: Long? = null,
)

data class DownloadedRow(
    val assetId: String,
    val workId: String,
    val title: String,
    val format: AssetFormat,
    val localState: LocalState,
    val statusText: String,
    val sizeBytes: Long?,
)

enum class DownloadControl { PAUSE, RESUME, RETRY, CANCEL, CHOOSE_FILE }

enum class DownloadsFolderMessage { REFUSED }

data class TorBoxPickerCandidateUi(val id: Long, val name: String, val sizeText: String)

data class TorBoxPickerUiState(
    val jobId: String,
    val title: String,
    val candidates: List<TorBoxPickerCandidateUi>,
    val isLoading: Boolean,
)

data class DownloadsUiState(
    val active: List<DownloadRow> = emptyList(),
    val failed: List<DownloadRow> = emptyList(),
    val downloaded: List<DownloadedRow> = emptyList(),
    val folderAccessible: Boolean = false,
    val folderMessage: DownloadsFolderMessage? = null,
    val picker: TorBoxPickerUiState? = null,
    val message: LibraryMessage? = null,
)

internal fun torBoxPickerState(
    jobId: String,
    title: String,
    selection: TorBoxFileSelection,
    isLoading: Boolean,
): TorBoxPickerUiState = TorBoxPickerUiState(
    jobId = jobId,
    title = title,
    candidates = selection.candidates.map {
        TorBoxPickerCandidateUi(id = it.id, name = it.name, sizeText = formatDownloadSize(it.size))
    },
    isLoading = isLoading,
)

internal fun showFolderBanner(state: DownloadsUiState): Boolean = !state.folderAccessible

internal const val DOWNLOADS_CANCEL_TITLE = "Cancel download?"

internal fun downloadsCancelBody(title: String): String =
    "Cancel ${title.ifBlank { "this download" }}? The downloaded part will be deleted."

internal fun downloadControls(row: DownloadRow): Set<DownloadControl> = when {
    row.isSelectionRequired -> setOf(DownloadControl.CHOOSE_FILE, DownloadControl.CANCEL)
    row.state == DownloadState.PAUSED -> setOf(DownloadControl.RESUME, DownloadControl.CANCEL)
    row.state == DownloadState.FAILED -> setOf(DownloadControl.RETRY, DownloadControl.CANCEL)
    row.state == DownloadState.COMPLETE || row.state == DownloadState.CANCELLED -> emptySet()
    else -> setOf(DownloadControl.PAUSE, DownloadControl.CANCEL)
}

internal fun downloadPercent(row: DownloadRow): Int? {
    if (row.state == DownloadState.FAILED || row.state == DownloadState.CANCELLED) return null
    row.progress?.let { fraction ->
        // Floor to the whole-percent bucket so 42.1% and 42.9% both read 42; epsilon fixes float error at exact percents.
        return ((fraction.coerceIn(0f, 1f) * 100f) + 0.001f).toInt().coerceIn(0, 100)
    }
    val total = row.bytesTotal ?: row.assetSizeBytes
    val downloaded = row.bytesDownloaded
    if (total == null || total <= 0L || downloaded == null) return null
    return (downloaded * 100L / total).coerceIn(0L, 100L).toInt()
}

internal fun einkPercent(row: DownloadRow): Int? = downloadPercent(row)

internal fun formatDownloadSize(bytes: Long): String = when {
    bytes < 1_024L -> "$bytes B"
    bytes < 1_048_576L -> "${bytes / 1_024L} KB"
    bytes < 1_073_741_824L -> "${bytes / 1_048_576L} MB"
    else -> "${bytes / 1_073_741_824L} GB"
}

internal fun downloadSizeText(row: DownloadRow): String {
    val total = row.bytesTotal ?: row.assetSizeBytes
    val downloaded = row.bytesDownloaded
    return when {
        row.state == DownloadState.FAILED && total != null && downloaded != null && downloaded > total ->
            "${formatDownloadSize(downloaded)} (expected ${formatDownloadSize(total)})"
        total != null -> "${formatDownloadSize(downloaded ?: 0L)} of ${formatDownloadSize(total)}"
        downloaded != null -> formatDownloadSize(downloaded)
        else -> ""
    }
}

internal fun downloadProgressText(row: DownloadRow): String {
    if (row.state == DownloadState.FAILED || row.state == DownloadState.CANCELLED) return ""
    val percent = downloadPercent(row)
    if (percent != null) return "$percent%"
    val downloaded = row.bytesDownloaded ?: return ""
    return formatDownloadSize(downloaded)
}

internal fun downloadSpeedText(row: DownloadRow): String? {
    val speed = row.speedBytesPerSecond
    if (speed == null || speed <= 0L) return null
    return "${formatDownloadSize(speed)} / sec"
}

internal fun downloadPhaseText(job: DownloadJob): String {
    if (job.state == DownloadState.PAUSED && job.errorCode == TORBOX_SELECTION_REQUIRED) {
        return "Choose a file to download"
    }
    val torboxActive = job.torboxActiveDownloads
    val torboxLimit = job.torboxActiveLimit
    if (torboxActive != null && torboxLimit != null) {
        return "Queued on TorBox ($torboxActive/$torboxLimit)"
    }
    return when (job.state) {
        DownloadState.QUEUED -> "Queued"
        DownloadState.RESOLVING -> "Resolving download link"
        DownloadState.TORBOX_CREATING -> "Creating on TorBox"
        DownloadState.TORBOX_DOWNLOADING -> "Downloading on TorBox"
        DownloadState.READY -> "Ready to download"
        DownloadState.DEVICE_DOWNLOADING -> "Downloading"
        DownloadState.VERIFYING -> "Verifying download"
        DownloadState.COMPLETE -> "Complete"
        DownloadState.PAUSED -> "Paused"
        DownloadState.FAILED -> "Failed"
        DownloadState.CANCELLED -> "Cancelled"
    }
}

internal fun buildDownloadsUiState(
    jobs: List<DownloadJob>,
    assets: List<Asset>,
    works: List<Work>,
    folderAccessible: Boolean,
    speedFor: (DownloadJob) -> Long?,
    folderMessage: DownloadsFolderMessage? = null,
    picker: TorBoxPickerUiState? = null,
    message: LibraryMessage? = null,
): DownloadsUiState {
    val assetsById = assets.associateBy { it.id }
    val worksById = works.associateBy { it.id }
    val noFolderSet = !folderAccessible

    fun row(job: DownloadJob): DownloadRow {
        val asset = assetsById[job.assetId]
        return DownloadRow(
            jobId = job.id,
            assetId = job.assetId,
            workId = asset?.workId,
            title = worksById[asset?.workId]?.title ?: "",
            kind = job.kind,
            state = job.state,
            phaseText = downloadPhaseText(job),
            isSelectionRequired = job.state == DownloadState.PAUSED &&
                job.errorCode == TORBOX_SELECTION_REQUIRED,
            progress = job.progress,
            bytesDownloaded = job.bytesDownloaded,
            bytesTotal = job.bytesTotal,
            speedBytesPerSecond = speedFor(job),
            errorMessage = if (job.state == DownloadState.FAILED) job.errorMessage else null,
            torboxActiveDownloads = job.torboxActiveDownloads,
            torboxActiveLimit = job.torboxActiveLimit,
            createdAt = job.createdAt,
            updatedAt = job.updatedAt,
            noFolderSet = noFolderSet,
            format = asset?.format,
            assetSizeBytes = asset?.sizeBytes,
        )
    }

    val rows = jobs.map(::row)
    // The owned list is asset-driven, so clearing finished job rows never hides a book.
    val downloaded = assets
        .filter { it.localState == LocalState.READY || it.localState == LocalState.MISSING }
        .sortedByDescending { it.updatedAt }
        .map { asset ->
            DownloadedRow(
                assetId = asset.id,
                workId = asset.workId,
                title = worksById[asset.workId]?.title ?: "",
                format = asset.format,
                localState = asset.localState,
                statusText = libraryAssetStatusText(asset.localState),
                sizeBytes = asset.sizeBytes,
            )
        }
    return DownloadsUiState(
        active = rows.filter { it.state in ACTIVE_STATES }.sortedBy { it.createdAt },
        failed = rows.filter { it.state == DownloadState.FAILED }.sortedByDescending { it.updatedAt },
        downloaded = downloaded,
        folderAccessible = folderAccessible,
        folderMessage = folderMessage,
        picker = picker,
        message = message,
    )
}

private val ACTIVE_STATES = setOf(
    DownloadState.QUEUED,
    DownloadState.RESOLVING,
    DownloadState.TORBOX_CREATING,
    DownloadState.TORBOX_DOWNLOADING,
    DownloadState.READY,
    DownloadState.DEVICE_DOWNLOADING,
    DownloadState.VERIFYING,
    DownloadState.PAUSED,
)
