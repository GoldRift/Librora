package com.goldrift.librora.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState

@Entity(
    tableName = "download_job",
    foreignKeys = [
        ForeignKey(
            entity = Asset::class,
            parentColumns = ["id"],
            childColumns = ["assetId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("assetId"),
        Index("state"),
    ],
)
data class DownloadJob(
    @PrimaryKey val id: String,
    val assetId: String,
    val kind: DownloadKind,
    val createdAt: Long,
    val updatedAt: Long,
    val state: DownloadState = DownloadState.QUEUED,
    val progress: Float? = null,
    val bytesDownloaded: Long? = null,
    val bytesTotal: Long? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val attempts: Int = 0,
    val nextAttemptAt: Long? = null,
    val torboxTorrentId: Long? = null,
    val torboxFileId: Long? = null,
    // A queued create has no torrent id yet; TorBox starts it once a concurrent download slot frees.
    val torboxQueuedId: Long? = null,
    val torboxActiveDownloads: Int? = null,
    val torboxActiveLimit: Int? = null,
    val etag: String? = null,
    val lastModified: String? = null,
    val resumeByte: Long? = null,
)
