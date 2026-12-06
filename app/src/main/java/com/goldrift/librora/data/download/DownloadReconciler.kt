package com.goldrift.librora.data.download

import androidx.room.withTransaction
import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.security.Redactor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What one pass changed. A second pass over the same state reports every count as zero. */
data class ReconcileReport(
    val folderAccessible: Boolean = false,
    val missingAssets: Int = 0,
    val failedJobs: Int = 0,
    val resumedJobs: Int = 0,
    val removedParts: Int = 0,
    val removedDocuments: Int = 0,
)

/**
 * Startup reconciliation, as ROADMAP 3.7 requires. The process can die between the SAF document and
 * the Room commit, and the user can revoke the folder, so this pass makes the rows, the documents
 * and the `.part` files agree again.
 *
 * It never starts a download: it hands interrupted jobs back to the queue and lets the service run
 * them. It is idempotent, so a second pass at startup changes nothing.
 */
class DownloadReconciler(
    private val database: LibroraDatabase,
    private val files: DownloadFiles,
    private val folder: StorageFolder,
    private val documents: DocumentProbe,
    private val writer: SafeDocumentWriter,
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    private val jobs = database.downloadJobDao()
    private val assets = database.assetDao()

    suspend fun reconcile(): ReconcileReport = withContext(Dispatchers.IO) {
        val accessible = folder.isAccessible()
        database.withTransaction {
            val allAssets = assets.getAll()
            val missingAssets = markMissingAssets(allAssets, accessible)
            val jobRows = jobs.getAll()
            val failedJobs = failPhantomJobs(jobRows, allAssets.associateBy { it.id }, accessible)
            // The `.part` files that exist decide which jobs may resume: a byte offset without its
            // bytes would resume into a hole, so such a job starts over instead.
            val parts = files.partFileIds().toSet()
            val resumable = jobRows.filter { it.state !in FINISHED_STATES }.map { it.id }.toSet()
            val resumedJobs = resumeInterruptedJobs(jobRows, parts)
            val removedDocuments = removeOrphanDocuments(allAssets, accessible)

            var removedParts = 0
            parts.forEach { jobId ->
                if (jobId !in resumable) {
                    files.delete(jobId)
                    removedParts++
                }
            }
            ReconcileReport(
                folderAccessible = accessible,
                missingAssets = missingAssets,
                failedJobs = failedJobs,
                resumedJobs = resumedJobs,
                removedParts = removedParts,
                removedDocuments = removedDocuments,
            )
        }
    }

    /**
     * The process can die between the SAF document and the Room commit, and no asset points at that
     * document, so a retry would write a second copy. [DocumentProbe.list] only reports documents
     * that carry the library filename suffix, so a file the user keeps in the same folder is never
     * deleted, and an unreadable folder lists nothing to delete.
     */
    private suspend fun removeOrphanDocuments(rows: List<Asset>, accessible: Boolean): Int {
        if (!accessible) return 0
        // A saved asset holds the URI `createDocument` answered with while `list()` names the same
        // document through its tree, so the two sides are compared by document id: comparing the
        // strings would call every saved document an orphan and delete it.
        val referenced = rows.mapNotNull { it.localUri }.map { documentIdentity(it) }.toSet()
        var removed = 0
        documents.list().forEach { uri ->
            if (documentIdentity(uri) in referenced) return@forEach
            if (writer.delete(uri)) removed++
        }
        return removed
    }

    /** A saved asset whose document is gone, or whose folder was revoked, is missing, not broken. */
    private suspend fun markMissingAssets(rows: List<Asset>, accessible: Boolean): Int {
        var missing = 0
        rows.forEach { asset ->
            if (asset.localState == LocalState.MISSING) return@forEach
            val uri = asset.localUri
            if (asset.localState != LocalState.READY && uri == null) return@forEach
            if (accessible && uri != null && documents.exists(uri)) return@forEach
            assets.update(asset.copy(localState = LocalState.MISSING, updatedAt = now()))
            missing++
        }
        return missing
    }

    /** A job that says READY or COMPLETE over a document that is gone is a row without a file. */
    private suspend fun failPhantomJobs(
        jobRows: List<DownloadJob>,
        assetsById: Map<String, Asset>,
        accessible: Boolean,
    ): Int {
        var failed = 0
        jobRows.forEach { job ->
            if (job.state != DownloadState.READY && job.state != DownloadState.COMPLETE) {
                return@forEach
            }
            val uri = assetsById[job.assetId]?.localUri
            if (accessible && uri != null && documents.exists(uri)) return@forEach
            jobs.upsert(
                job.copy(
                    state = DownloadState.FAILED,
                    errorCode = DOCUMENT_MISSING_CODE,
                    errorMessage = Redactor.redactText(DOCUMENT_MISSING_MESSAGE),
                    nextAttemptAt = null,
                    updatedAt = now(),
                ),
            )
            failed++
        }
        return failed
    }

    /** Nothing streams after a restart, so an interrupted state goes back to the queue as it was. */
    private suspend fun resumeInterruptedJobs(
        jobRows: List<DownloadJob>,
        parts: Set<String>,
    ): Int {
        var resumed = 0
        jobRows.forEach { job ->
            if (job.state !in INTERRUPTED_STATES) return@forEach
            val hasPart = job.id in parts
            val queued = job.copy(
                state = DownloadState.QUEUED,
                resumeByte = job.resumeByte.takeIf { hasPart },
                bytesDownloaded = job.bytesDownloaded.takeIf { hasPart },
                nextAttemptAt = null,
                updatedAt = now(),
            )
            if (queued == job) return@forEach
            jobs.upsert(queued)
            resumed++
        }
        return resumed
    }

    private companion object {
        const val DOCUMENT_MISSING_CODE = "DOWNLOAD_DOCUMENT_MISSING"
        const val DOCUMENT_MISSING_MESSAGE =
            "The saved file is no longer in the library folder. Download it again."

        /** States a killed process leaves behind; nothing is streaming after a restart. */
        val INTERRUPTED_STATES = setOf(
            DownloadState.QUEUED,
            DownloadState.RESOLVING,
            DownloadState.TORBOX_CREATING,
            DownloadState.TORBOX_DOWNLOADING,
            DownloadState.DEVICE_DOWNLOADING,
            DownloadState.VERIFYING,
        )

        /** A failure keeps its `.part` because retry resumes it; these two never resume. */
        val FINISHED_STATES = setOf(DownloadState.COMPLETE, DownloadState.CANCELLED)
    }
}
