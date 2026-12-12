package com.goldrift.librora.data.download

import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType

internal const val QUEUE_ASSET_ID = "asset-queue-1"
internal const val QUEUE_JOB_ID = "job-queue-1"
internal const val QUEUE_DOC_URI =
    "content://com.android.externalstorage.documents/document/primary%3ABooks%2FDune.epub"
internal const val QUEUE_TREE = "content://com.android.externalstorage.documents/tree/primary%3ABooks"

internal suspend fun seedQueueAsset(
    database: LibroraDatabase,
    assetId: String = QUEUE_ASSET_ID,
    contentKey: String = "EBOOK:MD5:$BOOK_MD5",
    localState: LocalState = LocalState.REMOTE,
    localUri: String? = null,
): Asset {
    database.workDao().insert(
        Work(id = "work-$assetId", title = "Dune", createdAt = NOW, updatedAt = NOW),
    )
    val asset = Asset(
        id = assetId,
        workId = "work-$assetId",
        mediaType = MediaType.EBOOK,
        format = AssetFormat.EPUB,
        canonicalHashType = HashType.MD5,
        canonicalHashValue = BOOK_MD5,
        contentKey = contentKey,
        createdAt = NOW,
        updatedAt = NOW,
        localUri = localUri,
        localState = localState,
    )
    database.assetDao().insert(asset)
    return asset
}

internal suspend fun seedQueueJob(
    database: LibroraDatabase,
    jobId: String = QUEUE_JOB_ID,
    assetId: String = QUEUE_ASSET_ID,
    state: DownloadState = DownloadState.QUEUED,
    resumeByte: Long? = null,
    bytesDownloaded: Long? = null,
    progress: Float? = null,
    bytesTotal: Long? = null,
    nextAttemptAt: Long? = null,
    errorCode: String? = null,
    errorMessage: String? = null,
): DownloadJob {
    val job = DownloadJob(
        id = jobId,
        assetId = assetId,
        kind = DownloadKind.HTTP,
        createdAt = NOW,
        updatedAt = NOW,
        state = state,
        resumeByte = resumeByte,
        bytesDownloaded = bytesDownloaded,
        progress = progress,
        bytesTotal = bytesTotal,
        nextAttemptAt = nextAttemptAt,
        errorCode = errorCode,
        errorMessage = errorMessage,
    )
    database.downloadJobDao().insert(job)
    return job
}

internal class FakeStorageFolder(
    private var tree: String? = QUEUE_TREE,
    private var accessible: Boolean = true,
    private val rememberSucceeds: Boolean = true,
) : StorageFolder {
    override suspend fun treeUri(): String? = tree

    override suspend fun remember(treeUri: String): Boolean {
        if (!rememberSucceeds) return false
        tree = treeUri
        accessible = true
        return true
    }

    override suspend fun isAccessible(): Boolean = accessible

    fun revoke(uri: String?) {
        tree = uri
        accessible = false
    }
}

internal class FakeDocuments(private val existing: MutableSet<String> = mutableSetOf()) :
    DocumentProbe {
    override fun exists(uri: String): Boolean = uri in existing

    /** The fake stands for the folder, so it lists the documents that carry the library suffix. */
    override suspend fun list(): List<String> = existing.toList()

    fun forget(uri: String) {
        existing.remove(uri)
    }

    fun keep(uri: String) {
        existing.add(uri)
    }

    fun delete(uri: String): Boolean = existing.remove(uri)
}
