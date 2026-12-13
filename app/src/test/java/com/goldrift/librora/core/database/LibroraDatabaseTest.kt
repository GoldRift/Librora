package com.goldrift.librora.core.database

import android.app.Application
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LibroraDatabaseTest {
    private lateinit var database: LibroraDatabase

    @Before
    fun openDatabase() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LibroraDatabase::class.java,
        ).build()
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun everyEntityRoundTripsThroughItsDao() = runBlocking {
        val work = work()
        val asset = asset()
        val source = assetSource()
        val job = downloadJob()
        val tag = Tag(id = "tag-1", name = "Favorites")
        val sourceState = SourceState(
            sourceId = SourceId.LIBGEN,
            enabled = true,
            health = "HEALTHY",
            lastError = null,
            lastSuccess = 1_000L,
            parserVersion = "1",
        )
        val history = SearchHistory(
            query = "dune",
            filters = """{"mediaType":"EBOOK"}""",
            lastUsedAt = 1_000L,
        )

        database.workDao().insert(work)
        database.assetDao().insert(asset)
        database.assetSourceDao().insert(source)
        database.downloadJobDao().insert(job)
        database.tagDao().insert(tag)
        database.tagDao().addToWork(WorkTag(workId = work.id, tagId = tag.id))
        database.sourceStateDao().insert(sourceState)
        val historyId = database.searchHistoryDao().insert(history)

        assertTrue(historyId > 0)
        assertEquals(work, database.workDao().getById(work.id))
        assertEquals(asset, database.assetDao().getById(asset.id))
        assertEquals(asset, database.assetDao().getByContentKey(asset.contentKey))
        assertEquals(listOf(asset), database.assetDao().getByWorkId(work.id))
        assertEquals(listOf(source), database.assetSourceDao().getByAssetId(asset.id))
        assertEquals(listOf(job), database.downloadJobDao().getByAssetId(asset.id))
        assertEquals(listOf(job), database.downloadJobDao().getByState(DownloadState.QUEUED))
        assertEquals(listOf(tag), database.tagDao().getTagsForWork(work.id))
        assertEquals(sourceState, database.sourceStateDao().getById(SourceId.LIBGEN))
        assertEquals(listOf(history.copy(id = historyId)), database.searchHistoryDao().getRecent(10))
    }

    @Test
    fun installedExtensionRoundTripsThroughItsDao() = runBlocking {
        val first = installedExtension(sourceId = SourceId("ext-one"), name = "One")
        val second = installedExtension(sourceId = SourceId("ext-two"), name = "Two")
        val dao = database.installedExtensionDao()

        dao.insert(second)
        dao.upsert(first)
        dao.upsert(first.copy(version = "2.0.0", signerFingerprint = "ab:cd"))

        assertEquals(first.copy(version = "2.0.0", signerFingerprint = "ab:cd"), dao.getById(first.sourceId))
        assertEquals(
            listOf(first.copy(version = "2.0.0", signerFingerprint = "ab:cd"), second),
            dao.getAll(),
        )
        assertEquals(dao.getAll(), dao.observeAll().first())

        dao.setRemotelyDisabled(first.sourceId, true)
        assertEquals(true, dao.getById(first.sourceId)?.remotelyDisabled)
        dao.setRemotelyDisabled(first.sourceId, false)
        assertEquals(false, dao.getById(first.sourceId)?.remotelyDisabled)

        dao.deleteById(second.sourceId)
        assertEquals(null, dao.getById(second.sourceId))
        assertEquals(listOf(first.copy(version = "2.0.0", signerFingerprint = "ab:cd")), dao.getAll())
    }

    @Test
    fun duplicateContentKeyIsRejected() = runBlocking {
        database.workDao().insert(work())
        database.assetDao().insert(asset())

        assertThrows(SQLiteConstraintException::class.java) {
            runBlocking { database.assetDao().insert(asset(id = "asset-2")) }
        }
        Unit
    }

    @Test
    fun duplicateAssetSourceIsRejected() = runBlocking {
        database.workDao().insert(work())
        database.assetDao().insert(asset())
        database.assetSourceDao().insert(assetSource())

        assertThrows(SQLiteConstraintException::class.java) {
            runBlocking { database.assetSourceDao().insert(assetSource(id = "source-2")) }
        }
        Unit
    }

    @Test
    fun deletingAnAssetCascadesToItsSources() = runBlocking {
        val asset = asset()
        database.workDao().insert(work())
        database.assetDao().insert(asset)
        database.assetSourceDao().insert(assetSource())

        database.assetDao().deleteById(asset.id)

        assertTrue(database.assetSourceDao().getByAssetId(asset.id).isEmpty())
    }

    private fun installedExtension(
        sourceId: SourceId = SourceId("ext-one"),
        name: String = "Extension One",
    ) = InstalledExtension(
        sourceId = sourceId,
        name = name,
        version = "1.0.0",
        apiVersion = 1,
        origin = "seed",
        signerFingerprint = null,
        manifestJson = """{"id":"ext-one"}""",
        installedAt = 1_000L,
    )

    private fun work() = Work(
        id = "work-1",
        title = "Dune",
        createdAt = 1_000L,
        updatedAt = 2_000L,
        sortTitle = "Dune",
        author = "Frank Herbert",
        narrator = null,
        description = "A desert planet.",
        coverUrl = "https://example.test/cover.jpg",
        language = "en",
        year = 1965,
        publisher = "Chilton",
        metadataJson = """{"source":"test"}""",
        metadataSource = "test",
    )

    private fun asset(
        id: String = "asset-1",
        workId: String = "work-1",
        contentKey: String = CONTENT_KEY,
    ) = Asset(
        id = id,
        workId = workId,
        mediaType = MediaType.EBOOK,
        format = AssetFormat.EPUB,
        canonicalHashType = HashType.MD5,
        canonicalHashValue = MD5,
        contentKey = contentKey,
        createdAt = 1_000L,
        updatedAt = 2_000L,
        fileMd5 = null,
        fileSha256 = null,
        sizeBytes = 1_234L,
        durationSeconds = null,
        bitrate = null,
        localUri = null,
        localState = LocalState.REMOTE,
    )

    private fun assetSource(id: String = "source-1") = AssetSource(
        id = id,
        assetId = "asset-1",
        sourceId = SourceId.ZLIBRARY,
        sourceRef = MD5,
        hashType = HashType.MD5,
        firstSeenAt = 1_000L,
        lastSeenAt = 2_000L,
        sourceUrl = "https://example.test/md5/$MD5",
        hashValue = MD5,
        isPrimary = true,
    )

    private fun downloadJob() = DownloadJob(
        id = "job-1",
        assetId = "asset-1",
        kind = DownloadKind.HTTP,
        createdAt = 1_000L,
        updatedAt = 2_000L,
        state = DownloadState.QUEUED,
        progress = 0.25f,
        bytesDownloaded = 100L,
        bytesTotal = 400L,
        errorCode = null,
        errorMessage = null,
        attempts = 0,
        nextAttemptAt = null,
        torboxTorrentId = null,
        torboxFileId = null,
        etag = "etag-1",
        lastModified = "Wed, 21 Oct 2015 07:28:00 GMT",
        resumeByte = 100L,
    )

    private companion object {
        const val MD5 = "0123456789abcdef0123456789abcdef"
        const val CONTENT_KEY = "EBOOK:MD5:$MD5"
    }
}
