package com.goldrift.librora.data.download

import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.data.torbox.BOOK_HASH

internal const val TORBOX_WORK_ID = "work-torbox-1"
internal const val TORBOX_ASSET_ID = "asset-torbox-1"
internal const val TORBOX_JOB_ID = "job-torbox-1"
internal const val TORBOX_TORRENT_ID = 42L
internal const val TORBOX_FILE_ID = 7L
internal const val TORBOX_ASSET_KEY = "AUDIOBOOK:BTIH:$BOOK_HASH"
internal const val TORBOX_LINK = "https://dl.test/Dune.m4b"
internal const val TORBOX_FILE_NAME = "Frank Herbert - Dune (1965) [01234567].m4b"

/** "ftyp" at offset 4: the MP4 box an M4B file starts with. */
internal val AUDIO_BYTES: ByteArray = byteArrayOf(0, 0, 0, 0x18) + "ftypM4B ".toByteArray()

internal val AUDIO_SIZE: Long = AUDIO_BYTES.size.toLong()

internal suspend fun seedTorBoxAsset(
    database: LibroraDatabase,
    assetId: String = TORBOX_ASSET_ID,
    contentKey: String = TORBOX_ASSET_KEY,
    format: AssetFormat = AssetFormat.M4B,
    workId: String = TORBOX_WORK_ID,
    title: String = "Dune",
): Asset {
    database.workDao().insert(
        Work(
            id = workId,
            title = title,
            author = "Frank Herbert",
            year = 1965,
            createdAt = NOW,
            updatedAt = NOW,
        ),
    )
    val asset = Asset(
        id = assetId,
        workId = workId,
        mediaType = MediaType.AUDIOBOOK,
        format = format,
        canonicalHashType = HashType.BTIH,
        canonicalHashValue = BOOK_HASH,
        contentKey = contentKey,
        createdAt = NOW,
        updatedAt = NOW,
    )
    database.assetDao().insert(asset)
    return asset
}

internal suspend fun seedTorBoxJob(
    database: LibroraDatabase,
    jobId: String = TORBOX_JOB_ID,
    assetId: String = TORBOX_ASSET_ID,
    state: DownloadState = DownloadState.TORBOX_DOWNLOADING,
    torrentId: Long? = TORBOX_TORRENT_ID,
    fileId: Long? = TORBOX_FILE_ID,
    workId: String = TORBOX_WORK_ID,
): DownloadJob {
    if (database.assetDao().getById(assetId) == null) {
        seedTorBoxAsset(database, assetId = assetId, workId = workId)
    }
    val job = DownloadJob(
        id = jobId,
        assetId = assetId,
        kind = DownloadKind.TORBOX,
        createdAt = NOW,
        updatedAt = NOW,
        state = state,
        torboxTorrentId = torrentId,
        torboxFileId = fileId,
    )
    database.downloadJobDao().insert(job)
    return job
}
