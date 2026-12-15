package com.goldrift.librora.domain.library

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.AssetSource
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.download.DownloadActionIntents
import com.goldrift.librora.data.download.DownloadController
import com.goldrift.librora.data.download.DownloadEngine
import com.goldrift.librora.data.download.DownloadLinkRefresher
import com.goldrift.librora.data.download.DownloadNotifications
import com.goldrift.librora.data.download.FakeDocumentWriter
import com.goldrift.librora.data.download.FakeDownloadTransport
import com.goldrift.librora.data.download.FileSystemDownloadFiles
import com.goldrift.librora.data.download.FreeSpaceProbe
import com.goldrift.librora.data.download.NetworkPolicy
import com.goldrift.librora.data.settings.LibroraSettings
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val DEL_NOW = 1_700_000_000_000L
private const val DEL_WORK_ID = "work-del-1"
private const val DEL_ASSET_ONE = "asset-del-1"
private const val DEL_ASSET_TWO = "asset-del-2"
private const val DEL_JOB_ONE = "job-del-1"
private const val DEL_JOB_TWO = "job-del-2"
private const val DEL_URI_ONE = "content://library/book-one.epub"
private const val DEL_URI_TWO = "content://library/book-two.epub"
private const val DEL_MD5_ONE = "8982350c2a76a8a617d745b98200a544"
private const val DEL_MD5_TWO = "1112350c2a76a8a617d745b98200a545"

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class DeleteFromLibraryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var database: LibroraDatabase
    private lateinit var files: FileSystemDownloadFiles
    private lateinit var settingsScope: CoroutineScope
    private lateinit var writer: FakeDocumentWriter
    private lateinit var deleteFromLibrary: DeleteFromLibrary
    private var deleteResult = true

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, LibroraDatabase::class.java).build()
        files = FileSystemDownloadFiles(temporaryFolder.newFolder("parts"))
        settingsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val settings = LibroraSettings(
            PreferenceDataStoreFactory.create(
                scope = settingsScope,
                produceFile = { File(temporaryFolder.root, "settings.preferences_pb") },
            ),
        )
        val notifications = DownloadNotifications(context, DownloadActionIntents { _, _ -> null })
        writer = FakeDocumentWriter(onDelete = { deleteResult })
        deleteFromLibrary = DeleteFromLibrary(
            database = database,
            downloads = controller(settings, notifications),
            documents = writer,
        )
    }

    @After
    fun tearDown() {
        database.close()
        settingsScope.cancel()
        runBlocking { settingsScope.coroutineContext.job.join() }
    }

    @Test
    fun deleteAssetCancelsOpenJobDeletesDocumentAndRemovesOnlyThatAsset() = runBlocking {
        seedWorkWithTwoAssets()
        seedJob(DEL_JOB_ONE, DEL_ASSET_ONE, DownloadState.QUEUED)
        val part = files.partFile(DEL_JOB_ONE)
        part.writeBytes(byteArrayOf(1, 2, 3))
        assertTrue(part.exists())

        deleteFromLibrary.deleteAsset(DEL_ASSET_ONE)

        assertFalse(part.exists())
        assertEquals(listOf(DEL_URI_ONE), writer.deleted)
        assertNull(database.assetDao().getById(DEL_ASSET_ONE))
        assertTrue(database.downloadJobDao().getByAssetId(DEL_ASSET_ONE).isEmpty())
        assertTrue(database.assetSourceDao().getByAssetId(DEL_ASSET_ONE).isEmpty())
        assertNotNull(database.assetDao().getById(DEL_ASSET_TWO))
        assertNotNull(database.workDao().getById(DEL_WORK_ID))
    }

    @Test
    fun deleteAssetProceedsWhenTheDocumentDeleteFails() = runBlocking {
        seedWorkWithOneAsset(DEL_ASSET_ONE, DEL_MD5_ONE, DEL_URI_ONE)
        deleteResult = false

        deleteFromLibrary.deleteAsset(DEL_ASSET_ONE)

        assertEquals(listOf(DEL_URI_ONE), writer.deleted)
        assertNull(database.assetDao().getById(DEL_ASSET_ONE))
        assertNull(database.workDao().getById(DEL_WORK_ID))
    }

    @Test
    fun deletingTheLastAssetRemovesTheWork() = runBlocking {
        seedWorkWithOneAsset(DEL_ASSET_ONE, DEL_MD5_ONE, DEL_URI_ONE)

        deleteFromLibrary.deleteAsset(DEL_ASSET_ONE)

        assertNull(database.workDao().getById(DEL_WORK_ID))
    }

    @Test
    fun deleteWorkDeletesBothAssetsJobsAndSources() = runBlocking {
        seedWorkWithTwoAssets()
        seedJob(DEL_JOB_ONE, DEL_ASSET_ONE, DownloadState.DEVICE_DOWNLOADING)
        seedJob(DEL_JOB_TWO, DEL_ASSET_TWO, DownloadState.DEVICE_DOWNLOADING)
        val partOne = files.partFile(DEL_JOB_ONE).also { it.writeBytes(byteArrayOf(1)) }
        val partTwo = files.partFile(DEL_JOB_TWO).also { it.writeBytes(byteArrayOf(2)) }
        deleteFromLibrary.deleteWork(DEL_WORK_ID)

        assertEquals(listOf(DEL_URI_ONE, DEL_URI_TWO), writer.deleted)
        assertFalse(partOne.exists())
        assertFalse(partTwo.exists())
        assertNull(database.workDao().getById(DEL_WORK_ID))
        assertTrue(database.assetDao().getAll().isEmpty())
        assertTrue(database.downloadJobDao().getAll().isEmpty())
        assertTrue(database.assetSourceDao().getByAssetId(DEL_ASSET_ONE).isEmpty())
        assertTrue(database.assetSourceDao().getByAssetId(DEL_ASSET_TWO).isEmpty())
    }

    @Test
    fun deleteAssetOnUnknownIdIsANoOp() = runBlocking {
        seedWorkWithOneAsset(DEL_ASSET_ONE, DEL_MD5_ONE, DEL_URI_ONE)

        deleteFromLibrary.deleteAsset("asset-missing")

        assertTrue(writer.deleted.isEmpty())
        assertNotNull(database.assetDao().getById(DEL_ASSET_ONE))
        assertNotNull(database.workDao().getById(DEL_WORK_ID))
    }

    @Test
    fun clearDownloadedRemovesBlocksAndJobsButLeavesTheFilesInTheFolder() = runBlocking {
        seedWorkWithTwoAssets()
        seedJob(DEL_JOB_ONE, DEL_ASSET_ONE, DownloadState.COMPLETE)

        deleteFromLibrary.clearDownloaded()

        assertTrue(database.assetDao().getAll().isEmpty())
        assertNull(database.workDao().getById(DEL_WORK_ID))
        assertTrue(database.downloadJobDao().getAll().isEmpty())
        assertTrue(database.assetSourceDao().getByAssetId(DEL_ASSET_ONE).isEmpty())
        assertTrue(writer.deleted.isEmpty())
    }

    @Test
    fun clearDownloadedLeavesAssetsWithoutAFileAlone() = runBlocking {
        database.workDao().insert(
            Work(id = DEL_WORK_ID, title = "Dune", author = "Frank Herbert", createdAt = DEL_NOW, updatedAt = DEL_NOW),
        )
        database.assetDao().insert(
            Asset(
                id = DEL_ASSET_ONE,
                workId = DEL_WORK_ID,
                mediaType = MediaType.AUDIOBOOK,
                format = AssetFormat.M4B,
                canonicalHashType = HashType.BTIH,
                canonicalHashValue = DEL_MD5_ONE,
                contentKey = "AUDIOBOOK:BTIH:$DEL_MD5_ONE",
                createdAt = DEL_NOW,
                updatedAt = DEL_NOW,
                localState = LocalState.REMOTE,
            ),
        )

        deleteFromLibrary.clearDownloaded()

        assertNotNull(database.assetDao().getById(DEL_ASSET_ONE))
        assertNotNull(database.workDao().getById(DEL_WORK_ID))
        assertTrue(writer.deleted.isEmpty())
    }

    private fun controller(settings: LibroraSettings, notifications: DownloadNotifications): DownloadController =
        DownloadController(
            database = database,
            settings = settings,
            engine = DownloadEngine(
                database = database,
                transport = FakeDownloadTransport { error("this test starts nothing") },
                files = files,
                writer = writer,
                refresher = DownloadLinkRefresher.None,
                freeSpace = FreeSpaceProbe { 1_000_000L },
                network = NetworkPolicy { true },
                now = { DEL_NOW },
            ),
            files = files,
            notifications = notifications,
            now = { DEL_NOW },
        )

    private suspend fun seedWorkWithTwoAssets() {
        seedWorkWithOneAsset(DEL_ASSET_ONE, DEL_MD5_ONE, DEL_URI_ONE)
        insertAsset(DEL_ASSET_TWO, DEL_MD5_TWO, DEL_URI_TWO)
        // AssetSource unique on (assetId, sourceId, sourceRef); seed one per asset with distinct ref.
        database.assetSourceDao().insert(sourceFor(DEL_ASSET_TWO, "ref-two"))
    }

    private suspend fun seedWorkWithOneAsset(assetId: String, md5: String, localUri: String) {
        database.workDao().insert(
            Work(id = DEL_WORK_ID, title = "Dune", author = "Frank Herbert", createdAt = DEL_NOW, updatedAt = DEL_NOW),
        )
        insertAsset(assetId, md5, localUri)
        database.assetSourceDao().insert(sourceFor(assetId, "ref-one"))
    }

    private suspend fun insertAsset(assetId: String, md5: String, localUri: String) {
        database.assetDao().insert(
            Asset(
                id = assetId,
                workId = DEL_WORK_ID,
                mediaType = MediaType.EBOOK,
                format = AssetFormat.EPUB,
                canonicalHashType = HashType.MD5,
                canonicalHashValue = md5,
                contentKey = "EBOOK:MD5:$md5",
                createdAt = DEL_NOW,
                updatedAt = DEL_NOW,
                localUri = localUri,
                localState = LocalState.READY,
            ),
        )
    }

    private fun sourceFor(assetId: String, ref: String): AssetSource = AssetSource(
        id = "source-$ref",
        assetId = assetId,
        sourceId = SourceId.LIBGEN,
        sourceRef = ref,
        hashType = HashType.MD5,
        firstSeenAt = DEL_NOW,
        lastSeenAt = DEL_NOW,
        isPrimary = true,
    )

    private suspend fun seedJob(jobId: String, assetId: String, state: DownloadState) {
        database.downloadJobDao().insert(
            DownloadJob(
                id = jobId,
                assetId = assetId,
                kind = DownloadKind.HTTP,
                createdAt = DEL_NOW,
                updatedAt = DEL_NOW,
                state = state,
            ),
        )
    }
}
