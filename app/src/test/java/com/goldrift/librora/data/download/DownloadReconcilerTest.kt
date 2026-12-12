package com.goldrift.librora.data.download

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.LocalState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class DownloadReconcilerTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var database: LibroraDatabase
    private lateinit var files: FileSystemDownloadFiles
    private lateinit var folder: FakeStorageFolder
    private lateinit var documents: FakeDocuments
    private lateinit var writer: FakeDocumentWriter

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LibroraDatabase::class.java,
        ).build()
        files = FileSystemDownloadFiles(temporaryFolder.newFolder("parts"))
        folder = FakeStorageFolder()
        documents = FakeDocuments()
        writer = FakeDocumentWriter(onDelete = { uri -> documents.delete(uri) })
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun anOrphanPartIsRemovedWhileAResumableJobKeepsItsOwn() = runBlocking {
        seedQueueAsset(database)
        seedQueueJob(database, state = DownloadState.QUEUED, resumeByte = 12L)
        files.partFile(QUEUE_JOB_ID).writeBytes(BOOK_BYTES.copyOf(12))
        files.partFile("job-that-no-longer-exists").writeBytes(BOOK_BYTES.copyOf(12))

        val report = reconciler().reconcile()

        assertEquals(1, report.removedParts)
        assertTrue(files.partFile(QUEUE_JOB_ID).exists())
        assertFalse(files.partFile("job-that-no-longer-exists").exists())
        assertEquals(12L, job().resumeByte)
        assertEquals(DownloadState.QUEUED, job().state)
    }

    @Test
    fun aRevokedFolderMarksItsSavedAssetsMissing() = runBlocking {
        seedQueueAsset(database, localState = LocalState.READY, localUri = QUEUE_DOC_URI)
        documents.keep(QUEUE_DOC_URI)
        folder.revoke(uri = null)

        val report = reconciler().reconcile()

        assertFalse(report.folderAccessible)
        assertEquals(1, report.missingAssets)
        assertEquals(LocalState.MISSING, asset().localState)
    }

    @Test
    fun aFinishedJobWhoseDocumentIsGoneFailsAndItsAssetGoesMissing() = runBlocking {
        seedQueueAsset(database, localState = LocalState.READY, localUri = QUEUE_DOC_URI)
        seedQueueJob(database, state = DownloadState.COMPLETE)

        val report = reconciler().reconcile()

        assertTrue(report.folderAccessible)
        assertEquals(1, report.failedJobs)
        assertEquals(1, report.missingAssets)
        assertEquals(DownloadState.FAILED, job().state)
        assertEquals("DOWNLOAD_DOCUMENT_MISSING", job().errorCode)
        assertEquals(
            "The saved file is no longer in the library folder. Download it again.",
            job().errorMessage,
        )
        assertEquals(LocalState.MISSING, asset().localState)
    }

    @Test
    fun anAssetMarkedReadyWithoutADocumentGoesMissing() = runBlocking {
        seedQueueAsset(database, localState = LocalState.READY, localUri = null)

        val report = reconciler().reconcile()

        assertEquals(1, report.missingAssets)
        assertEquals(LocalState.MISSING, asset().localState)
    }

    @Test
    fun interruptedJobsGoBackToTheQueueWithTheirOffset() = runBlocking {
        seedQueueAsset(database)
        seedQueueJob(
            database,
            jobId = "job-device",
            state = DownloadState.DEVICE_DOWNLOADING,
            resumeByte = 12L,
            bytesDownloaded = 12L,
        )
        seedQueueJob(
            database,
            jobId = "job-torbox",
            state = DownloadState.TORBOX_DOWNLOADING,
            nextAttemptAt = NOW + 5_000L,
        )
        files.partFile("job-device").writeBytes(BOOK_BYTES.copyOf(12))
        files.partFile("job-torbox").writeBytes(BOOK_BYTES)

        val report = reconciler().reconcile()

        assertEquals(2, report.resumedJobs)
        assertEquals(DownloadState.QUEUED, job("job-device").state)
        assertEquals(12L, job("job-device").resumeByte)
        assertEquals(DownloadState.QUEUED, job("job-torbox").state)
        assertNull(job("job-torbox").nextAttemptAt)
    }

    @Test
    fun aJobWhosePartIsGoneStartsOverInsteadOfResumingIntoAHole() = runBlocking {
        seedQueueAsset(database)
        seedQueueJob(
            database,
            state = DownloadState.DEVICE_DOWNLOADING,
            resumeByte = 12L,
            bytesDownloaded = 12L,
        )

        val report = reconciler().reconcile()

        assertEquals(1, report.resumedJobs)
        assertEquals(DownloadState.QUEUED, job().state)
        assertNull(job().resumeByte)
        assertNull(job().bytesDownloaded)
    }

    @Test
    fun anUnreferencedSuffixCarryingDocumentSurvivesReconcile() = runBlocking {
        seedQueueAsset(database, localState = LocalState.READY, localUri = QUEUE_DOC_URI)
        seedQueueJob(database, state = DownloadState.COMPLETE)
        documents.keep(QUEUE_DOC_URI)
        documents.keep(ORPHAN_DOC_URI)

        val report = reconciler().reconcile()

        assertEquals(ReconcileReport(folderAccessible = true), report)
        assertTrue(writer.deleted.isEmpty())
        assertTrue(documents.exists(QUEUE_DOC_URI))
        assertTrue(documents.exists(ORPHAN_DOC_URI))
        assertEquals(LocalState.READY, asset().localState)
        assertEquals(DownloadState.COMPLETE, job().state)
    }

    @Test
    fun aDocumentSavedUnderItsCreateUriSurvivesTheTreeFormTheListReturns() = runBlocking {
        seedQueueAsset(database, localState = LocalState.READY, localUri = SAVED_PLAIN_DOC_URI)
        seedQueueJob(database)
        documents.keep(SAVED_TREE_DOC_URI)
        documents.keep(ORPHAN_TREE_DOC_URI)

        reconciler().reconcile()

        assertTrue(writer.deleted.isEmpty())
        assertTrue(documents.exists(SAVED_TREE_DOC_URI))
        assertTrue(documents.exists(ORPHAN_TREE_DOC_URI))
    }

    @Test
    fun aRevokedFolderDeletesNoDocument() = runBlocking {
        seedQueueAsset(database, localState = LocalState.MISSING)
        documents.keep(ORPHAN_DOC_URI)
        folder.revoke(uri = null)

        val report = reconciler().reconcile()

        assertFalse(report.folderAccessible)
        assertTrue(writer.deleted.isEmpty())
        assertTrue(documents.exists(ORPHAN_DOC_URI))
    }

    @Test
    fun aSecondPassChangesNothing() = runBlocking {
        seedQueueAsset(database, localState = LocalState.READY, localUri = QUEUE_DOC_URI)
        seedQueueJob(database, state = DownloadState.COMPLETE)
        seedQueueJob(database, jobId = "job-device", state = DownloadState.DEVICE_DOWNLOADING, resumeByte = 12L)
        files.partFile("job-device").writeBytes(BOOK_BYTES.copyOf(12))
        files.partFile("job-orphan").writeBytes(BOOK_BYTES)
        documents.keep(QUEUE_DOC_URI)
        documents.keep(ORPHAN_DOC_URI)
        val reconciler = reconciler()

        val first = reconciler.reconcile()
        val second = reconciler.reconcile()

        assertEquals(
            ReconcileReport(folderAccessible = true, resumedJobs = 1, removedParts = 1),
            first,
        )
        assertEquals(ReconcileReport(folderAccessible = true), second)
        assertTrue(writer.deleted.isEmpty())
        assertTrue(documents.exists(ORPHAN_DOC_URI))
    }

    private fun reconciler(): DownloadReconciler = DownloadReconciler(
        database = database,
        files = files,
        folder = folder,
        documents = documents,
        now = { NOW },
    )

    private suspend fun job(jobId: String = QUEUE_JOB_ID) =
        database.downloadJobDao().getById(jobId)!!

    private suspend fun asset() = database.assetDao().getById(QUEUE_ASSET_ID)!!

    private companion object {
        const val ORPHAN_DOC_URI =
            "content://com.android.externalstorage.documents/document/primary%3ABooks%2FDune%20%5B8982350c%5D.epub"

        /** The form `createDocument` answers with: one document, not a child of the tree. */
        const val SAVED_PLAIN_DOC_URI =
            "content://com.android.externalstorage.documents/document/primary%3ABooks%2FDune%20%5B8982350c%5D.epub"

        /** The form a child query answers with: the same document, reached through its tree. */
        const val SAVED_TREE_DOC_URI =
            "content://com.android.externalstorage.documents/tree/primary%3ABooks/document/primary%3ABooks%2FDune%20%5B8982350c%5D.epub"

        const val ORPHAN_TREE_DOC_URI =
            "content://com.android.externalstorage.documents/tree/primary%3ABooks/document/primary%3ABooks%2FGone%20%5B1a2b3c4d%5D.epub"
    }
}
