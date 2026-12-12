package com.goldrift.librora.ui.downloads

import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState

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
)

data class DownloadsUiState(
    val active: List<DownloadRow> = emptyList(),
    val failed: List<DownloadRow> = emptyList(),
    val finished: List<DownloadRow> = emptyList(),
    val folderAccessible: Boolean = false,
)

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
        )
    }

    val rows = jobs.map(::row)
    return DownloadsUiState(
        active = rows.filter { it.state in ACTIVE_STATES }.sortedBy { it.createdAt },
        failed = rows.filter { it.state == DownloadState.FAILED }.sortedByDescending { it.updatedAt },
        finished = rows.filter { it.state in FINISHED_STATES }.sortedByDescending { it.updatedAt },
        folderAccessible = folderAccessible,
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

private val FINISHED_STATES = setOf(DownloadState.COMPLETE, DownloadState.CANCELLED)
