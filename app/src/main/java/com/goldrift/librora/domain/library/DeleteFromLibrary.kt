package com.goldrift.librora.domain.library

import androidx.room.withTransaction
import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.data.download.DownloadController
import com.goldrift.librora.data.download.SafeDocumentWriter
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DeleteFromLibrary @Inject constructor(
    private val database: LibroraDatabase,
    private val downloads: DownloadController,
    private val documents: SafeDocumentWriter,
) {
    suspend fun deleteAsset(assetId: String) {
        val asset = database.assetDao().getById(assetId) ?: return
        stopAssetDownloads(asset)
        database.withTransaction {
            database.assetDao().deleteById(asset.id)
            if (database.assetDao().getByWorkId(asset.workId).isEmpty()) {
                database.workDao().deleteById(asset.workId)
            }
        }
    }

    suspend fun deleteWork(workId: String) {
        database.workDao().getById(workId) ?: return
        val assets = database.assetDao().getByWorkId(workId)
        assets.forEach { stopAssetDownloads(it) }
        database.withTransaction {
            assets.forEach { database.assetDao().deleteById(it.id) }
            database.workDao().deleteById(workId)
        }
    }

    /** Empties the Downloaded list. Unlike [deleteAsset] the files stay in the folder. */
    suspend fun clearDownloaded() {
        database.withTransaction {
            database.assetDao().getAll()
                .filter { it.localState == LocalState.READY || it.localState == LocalState.MISSING }
                .forEach { asset ->
                    database.assetDao().deleteById(asset.id)
                    if (database.assetDao().getByWorkId(asset.workId).isEmpty()) {
                        database.workDao().deleteById(asset.workId)
                    }
                }
        }
    }

    private suspend fun stopAssetDownloads(asset: Asset) {
        database.downloadJobDao().getByAssetId(asset.id)
            .filter { it.state in OPEN_STATES }
            .forEach { downloads.cancel(it.id) }
        // Best effort: a failed document delete still proceeds to remove the rows.
        asset.localUri?.let { documents.delete(it) }
    }

    private companion object {
        val OPEN_STATES = setOf(
            DownloadState.QUEUED,
            DownloadState.RESOLVING,
            DownloadState.TORBOX_CREATING,
            DownloadState.TORBOX_DOWNLOADING,
            DownloadState.READY,
            DownloadState.DEVICE_DOWNLOADING,
            DownloadState.VERIFYING,
            DownloadState.PAUSED,
        )
    }
}
