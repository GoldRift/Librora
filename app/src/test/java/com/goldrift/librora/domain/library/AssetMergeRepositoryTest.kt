package com.goldrift.librora.domain.library

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.AssetSource
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.Tag
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.database.WorkTag
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.ContentKey
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AssetMergeRepositoryTest {
    private lateinit var database: LibroraDatabase
    private lateinit var repository: AssetMergeRepository

    @Before
    fun openDatabase() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LibroraDatabase::class.java,
        ).build()
        repository = AssetMergeRepository(database)
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun sameMd5FromTwoSourcesLeavesOneAssetWithBothSourcesAndMovedTags() = runBlocking {
        seedWork(CANONICAL_WORK)
        seedWork(PROVISIONAL_WORK)
        database.tagDao().insert(Tag(id = "tag-favorites", name = "Favorites"))
        database.tagDao().addToWork(WorkTag(workId = PROVISIONAL_WORK, tagId = "tag-favorites"))

        val inserted = repository.insertOrMerge(
            incoming = incoming(workId = CANONICAL_WORK, contentKey = ContentKey.md5(MediaType.EBOOK, MD5)),
            occurrence = occurrence(SourceId.ANNAS, MD5),
            now = 1_000L,
        )
        assertTrue(inserted is MergeOutcome.Inserted)
        val canonicalId = (inserted as MergeOutcome.Inserted).assetId

        val provisionalId = "asset-provisional"
        database.assetDao().insert(
            asset(
                id = provisionalId,
                workId = PROVISIONAL_WORK,
                contentKey = ContentKey.provisional(MediaType.EBOOK, SourceId.WELIB, WELIB_REF).value,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-provisional",
                assetId = provisionalId,
                sourceId = SourceId.WELIB,
                sourceRef = WELIB_REF,
                isPrimary = true,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )

        val merged = repository.insertOrMerge(
            incoming = incoming(workId = PROVISIONAL_WORK, contentKey = ContentKey.md5(MediaType.EBOOK, MD5)),
            occurrence = occurrence(SourceId.WELIB, WELIB_REF, hashType = HashType.NONE, hashValue = null),
            provisionalAssetId = provisionalId,
            now = 2_000L,
        )

        assertEquals(MergeOutcome.Merged(canonicalId, provisionalId), merged)
        assertEquals(listOf(canonicalId), database.assetDao().getByWorkId(CANONICAL_WORK).map { it.id })
        assertNull(database.assetDao().getById(provisionalId))

        val sources = database.assetSourceDao().getByAssetId(canonicalId)
        assertEquals(2, sources.size)
        assertEquals(
            listOf(SourceId.ANNAS),
            sources.filter { it.isPrimary }.map { it.sourceId },
        )
        assertEquals(
            setOf(SourceId.ANNAS, SourceId.WELIB),
            sources.map { it.sourceId }.toSet(),
        )
        assertEquals(
            2_000L,
            database.assetSourceDao().find(canonicalId, SourceId.WELIB, WELIB_REF)?.lastSeenAt,
        )
        assertEquals(
            listOf("Favorites"),
            database.tagDao().getTagsForWork(CANONICAL_WORK).map { it.name },
        )
        assertTrue(database.tagDao().getTagsForWork(PROVISIONAL_WORK).isEmpty())
    }

    @Test
    fun mergeRetainsTheExistingPrimaryAndAddsTheNewSourceAsSecondary() = runBlocking {
        seedWork(CANONICAL_WORK)
        seedWork(PROVISIONAL_WORK)
        database.assetDao().insert(asset(id = "asset-canonical", contentKey = canonicalKey()))
        database.assetSourceDao().insert(
            source(
                id = "source-canonical",
                assetId = "asset-canonical",
                sourceId = SourceId.ANNAS,
                sourceRef = MD5,
                isPrimary = true,
            ),
        )
        database.assetDao().insert(
            asset(
                id = "asset-provisional",
                workId = PROVISIONAL_WORK,
                contentKey = ContentKey.provisional(MediaType.EBOOK, SourceId.WELIB, WELIB_REF).value,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-provisional",
                assetId = "asset-provisional",
                sourceId = SourceId.WELIB,
                sourceRef = WELIB_REF,
                isPrimary = true,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )

        repository.insertOrMerge(
            incoming = incoming(workId = PROVISIONAL_WORK, contentKey = ContentKey.md5(MediaType.EBOOK, MD5)),
            occurrence = occurrence(SourceId.WELIB, WELIB_REF, hashType = HashType.NONE, hashValue = null),
            provisionalAssetId = "asset-provisional",
            now = 2_000L,
        )

        val sources = database.assetSourceDao().getByAssetId("asset-canonical")
        assertEquals(1, sources.count { it.isPrimary })
        assertEquals(SourceId.ANNAS, sources.single { it.isPrimary }.sourceId)
        assertTrue(sources.single { it.sourceId == SourceId.WELIB }.isPrimary.not())
    }

    @Test
    fun mergeMakesAPrimaryWhenTheCanonicalAssetHasNone() = runBlocking {
        seedWork(CANONICAL_WORK)
        seedWork(PROVISIONAL_WORK)
        database.assetDao().insert(asset(id = "asset-canonical", contentKey = canonicalKey()))
        database.assetSourceDao().insert(
            source(
                id = "source-canonical",
                assetId = "asset-canonical",
                sourceId = SourceId.ANNAS,
                sourceRef = MD5,
                isPrimary = false,
            ),
        )

        repository.insertOrMerge(
            incoming = incoming(workId = PROVISIONAL_WORK, contentKey = ContentKey.md5(MediaType.EBOOK, MD5)),
            occurrence = occurrence(SourceId.WELIB, WELIB_REF, hashType = HashType.NONE, hashValue = null),
            now = 2_000L,
        )

        val sources = database.assetSourceDao().getByAssetId("asset-canonical")
        assertEquals(1, sources.count { it.isPrimary })
        assertEquals(SourceId.ANNAS, sources.single { it.isPrimary }.sourceId)
    }

    @Test
    fun secondInsertForTheSameContentKeyMergesWithoutViolatingTheUniqueIndex() = runBlocking {
        seedWork(CANONICAL_WORK)
        seedWork(PROVISIONAL_WORK)

        val first = repository.insertOrMerge(
            incoming = incoming(workId = CANONICAL_WORK, contentKey = ContentKey.md5(MediaType.EBOOK, MD5)),
            occurrence = occurrence(SourceId.ANNAS, MD5),
            now = 1_000L,
        )
        val canonicalId = (first as MergeOutcome.Inserted).assetId

        val second = repository.insertOrMerge(
            incoming = incoming(workId = PROVISIONAL_WORK, contentKey = ContentKey.md5(MediaType.EBOOK, MD5)),
            occurrence = occurrence(SourceId.LIBGEN, MD5),
            now = 2_000L,
        )

        assertEquals(MergeOutcome.Merged(canonicalId, null), second)
        assertEquals(1, database.assetDao().getByWorkId(CANONICAL_WORK).size)
        val sources = database.assetSourceDao().getByAssetId(canonicalId)
        assertEquals(setOf(SourceId.ANNAS, SourceId.LIBGEN), sources.map { it.sourceId }.toSet())
        assertEquals(SourceId.ANNAS, sources.single { it.isPrimary }.sourceId)
    }

    @Test
    fun zLibraryProvisionalFoldsIntoAnExistingMd5Asset() = runBlocking {
        seedWork(CANONICAL_WORK)
        seedWork(PROVISIONAL_WORK)
        database.tagDao().insert(Tag(id = "tag-read", name = "Read later"))
        database.tagDao().addToWork(WorkTag(workId = PROVISIONAL_WORK, tagId = "tag-read"))
        database.assetDao().insert(
            asset(
                id = "asset-canonical",
                contentKey = canonicalKey(),
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-canonical",
                assetId = "asset-canonical",
                sourceId = SourceId.ANNAS,
                sourceRef = MD5,
                isPrimary = true,
            ),
        )
        database.assetDao().insert(
            asset(
                id = "asset-zlib",
                workId = PROVISIONAL_WORK,
                contentKey = ContentKey.provisional(MediaType.EBOOK, SourceId.ZLIBRARY, ZLIBRARY_REF).value,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-zlib",
                assetId = "asset-zlib",
                sourceId = SourceId.ZLIBRARY,
                sourceRef = ZLIBRARY_REF,
                isPrimary = true,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )

        val outcome = repository.reconcileZLibrary(
            provisionalAssetId = "asset-zlib",
            md5 = MD5,
            now = 5_000L,
        )

        assertEquals(MergeOutcome.Merged("asset-canonical", "asset-zlib"), outcome)
        assertNull(database.assetDao().getById("asset-zlib"))
        val canonical = database.assetDao().getById("asset-canonical")!!
        assertEquals(canonicalKey(), canonical.contentKey)
        assertEquals(HashType.MD5, canonical.canonicalHashType)
        assertEquals(MD5, canonical.canonicalHashValue)
        assertEquals(MD5, canonical.fileMd5)
        val sources = database.assetSourceDao().getByAssetId("asset-canonical")
        assertEquals(2, sources.size)
        assertEquals(SourceId.ANNAS, sources.single { it.isPrimary }.sourceId)
        assertTrue(sources.single { it.sourceId == SourceId.ZLIBRARY }.isPrimary.not())
        assertEquals(
            listOf("Read later"),
            database.tagDao().getTagsForWork(CANONICAL_WORK).map { it.name },
        )
        assertTrue(database.tagDao().getTagsForWork(PROVISIONAL_WORK).isEmpty())
    }

    @Test
    fun zLibraryProvisionalPromotesInPlaceWhenNoMd5AssetExists() = runBlocking {
        seedWork(PROVISIONAL_WORK)
        database.assetDao().insert(
            asset(
                id = "asset-zlib",
                workId = PROVISIONAL_WORK,
                contentKey = ContentKey.provisional(MediaType.EBOOK, SourceId.ZLIBRARY, ZLIBRARY_REF).value,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-zlib",
                assetId = "asset-zlib",
                sourceId = SourceId.ZLIBRARY,
                sourceRef = ZLIBRARY_REF,
                isPrimary = true,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )

        val outcome = repository.reconcileZLibrary(
            provisionalAssetId = "asset-zlib",
            md5 = MD5,
            now = 5_000L,
        )

        assertEquals(MergeOutcome.Promoted("asset-zlib", canonicalKey()), outcome)
        val promoted = database.assetDao().getById("asset-zlib")!!
        assertEquals(canonicalKey(), promoted.contentKey)
        assertEquals(HashType.MD5, promoted.canonicalHashType)
        assertEquals(MD5, promoted.canonicalHashValue)
        assertEquals(MD5, promoted.fileMd5)
        assertEquals(5_000L, promoted.updatedAt)
        assertEquals(1, database.assetDao().getByWorkId(PROVISIONAL_WORK).size)
        assertEquals(
            listOf(SourceId.ZLIBRARY),
            database.assetSourceDao().getByAssetId("asset-zlib").map { it.sourceId },
        )
        assertTrue(database.assetSourceDao().getByAssetId("asset-zlib").single().isPrimary)
    }

    @Test
    fun multiFileBtihSelectionPromotesTheContentKeyInPlace() = runBlocking {
        seedWork(CANONICAL_WORK)
        val asset = asset(
            id = "asset-btih",
            mediaType = MediaType.AUDIOBOOK,
            format = AssetFormat.M4B,
            contentKey = ContentKey.btih(MediaType.AUDIOBOOK, INFOHASH).value,
            hashType = HashType.BTIH,
            hashValue = INFOHASH,
        )
        database.assetDao().insert(asset)
        database.downloadJobDao().insert(
            job(id = "job-1", assetId = "asset-btih", state = DownloadState.QUEUED, updatedAt = 1_000L),
        )

        val outcome = repository.promoteBtihSelection(
            assetId = "asset-btih",
            fileId = FILE_ID,
            multiFileTorrent = true,
            now = 3_000L,
        )

        assertEquals(
            MergeOutcome.Promoted(
                "asset-btih",
                ContentKey.btih(MediaType.AUDIOBOOK, INFOHASH, FILE_ID.toString()).value,
            ),
            outcome,
        )
        assertEquals(
            ContentKey.btih(MediaType.AUDIOBOOK, INFOHASH, FILE_ID.toString()).value,
            database.assetDao().getById("asset-btih")!!.contentKey,
        )
        assertEquals(3_000L, database.assetDao().getById("asset-btih")!!.updatedAt)
        assertEquals(FILE_ID, database.downloadJobDao().getById("job-1")!!.torboxFileId)
    }

    @Test
    fun multiFileBtihSelectionFoldsIntoAnExistingFileKey() = runBlocking {
        seedWork(CANONICAL_WORK)
        seedWork(PROVISIONAL_WORK)
        database.tagDao().insert(Tag(id = "tag-favorite", name = "Favorite"))
        database.tagDao().addToWork(WorkTag(workId = PROVISIONAL_WORK, tagId = "tag-favorite"))

        val targetKey = ContentKey.btih(MediaType.AUDIOBOOK, INFOHASH, FILE_ID.toString()).value
        database.assetDao().insert(
            asset(
                id = "asset-file",
                workId = CANONICAL_WORK,
                mediaType = MediaType.AUDIOBOOK,
                format = AssetFormat.M4B,
                contentKey = targetKey,
                hashType = HashType.BTIH,
                hashValue = INFOHASH,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-file",
                assetId = "asset-file",
                sourceId = SourceId.ABB,
                sourceRef = INFOHASH,
                isPrimary = true,
                hashType = HashType.BTIH,
                hashValue = INFOHASH,
            ),
        )
        database.downloadJobDao().insert(
            job(id = "job-queued", assetId = "asset-file", state = DownloadState.QUEUED, updatedAt = 5_000L),
        )

        database.assetDao().insert(
            asset(
                id = "asset-torrent",
                workId = PROVISIONAL_WORK,
                mediaType = MediaType.AUDIOBOOK,
                format = AssetFormat.M4B,
                contentKey = ContentKey.btih(MediaType.AUDIOBOOK, INFOHASH).value,
                hashType = HashType.BTIH,
                hashValue = INFOHASH,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-torrent",
                assetId = "asset-torrent",
                sourceId = SourceId.ABB,
                sourceRef = "$INFOHASH-mirror",
                isPrimary = true,
                hashType = HashType.BTIH,
                hashValue = INFOHASH,
            ),
        )
        database.downloadJobDao().insert(
            job(
                id = "job-ready",
                assetId = "asset-torrent",
                state = DownloadState.READY,
                updatedAt = 1_000L,
                torboxFileId = FILE_ID,
            ),
        )

        val outcome = repository.promoteBtihSelection(
            assetId = "asset-torrent",
            fileId = FILE_ID,
            multiFileTorrent = true,
            now = 6_000L,
        )

        assertEquals(MergeOutcome.Merged("asset-file", "asset-torrent", "job-ready"), outcome)
        assertNull(database.assetDao().getById("asset-torrent"))
        assertEquals(targetKey, database.assetDao().getById("asset-file")!!.contentKey)

        val sources = database.assetSourceDao().getByAssetId("asset-file")
        assertEquals(2, sources.size)
        assertEquals(SourceId.ABB, sources.single { it.isPrimary }.sourceId)
        assertEquals(INFOHASH, sources.single { it.isPrimary }.sourceRef)
        assertTrue(sources.single { it.sourceRef == "$INFOHASH-mirror" }.isPrimary.not())

        assertEquals(
            listOf("Favorite"),
            database.tagDao().getTagsForWork(CANONICAL_WORK).map { it.name },
        )
        assertTrue(database.tagDao().getTagsForWork(PROVISIONAL_WORK).isEmpty())

        val ready = database.downloadJobDao().getById("job-ready")!!
        assertEquals("asset-file", ready.assetId)
        assertEquals(DownloadState.READY, ready.state)
        assertEquals(FILE_ID, ready.torboxFileId)
        assertEquals(DownloadState.CANCELLED, database.downloadJobDao().getById("job-queued")!!.state)
    }

    @Test
    fun singleFileBtihSelectionKeepsTheTorrentKeyAndRecordsTheFile() = runBlocking {
        seedWork(CANONICAL_WORK)
        val torrentKey = ContentKey.btih(MediaType.AUDIOBOOK, INFOHASH).value
        database.assetDao().insert(
            asset(
                id = "asset-btih",
                mediaType = MediaType.AUDIOBOOK,
                format = AssetFormat.MP3,
                contentKey = torrentKey,
                hashType = HashType.BTIH,
                hashValue = INFOHASH,
            ),
        )
        database.downloadJobDao().insert(
            job(id = "job-1", assetId = "asset-btih", state = DownloadState.QUEUED, updatedAt = 1_000L),
        )

        val outcome = repository.promoteBtihSelection(
            assetId = "asset-btih",
            fileId = FILE_ID,
            multiFileTorrent = false,
            now = 3_000L,
        )

        assertEquals(MergeOutcome.Kept("asset-btih", torrentKey, "job-1"), outcome)
        assertEquals(torrentKey, database.assetDao().getById("asset-btih")!!.contentKey)
        assertEquals(FILE_ID, database.downloadJobDao().getById("job-1")!!.torboxFileId)
    }

    @Test
    fun readyJobBeatsANewerQueuedJobAndSurvivesOnTheCanonicalAsset() = runBlocking {
        seedWork(CANONICAL_WORK)
        seedWork(PROVISIONAL_WORK)
        seedCanonicalWithProvisional()
        database.downloadJobDao().insert(
            job(id = "job-queued", assetId = "asset-canonical", state = DownloadState.QUEUED, updatedAt = 9_000L),
        )
        database.downloadJobDao().insert(
            job(id = "job-ready", assetId = "asset-provisional", state = DownloadState.READY, updatedAt = 1_000L),
        )

        val outcome = repository.insertOrMerge(
            incoming = incoming(workId = PROVISIONAL_WORK, contentKey = ContentKey.md5(MediaType.EBOOK, MD5)),
            occurrence = occurrence(SourceId.WELIB, WELIB_REF, hashType = HashType.NONE, hashValue = null),
            provisionalAssetId = "asset-provisional",
            now = 5_000L,
        )

        assertEquals(MergeOutcome.Merged("asset-canonical", "asset-provisional", "job-ready"), outcome)
        val ready = database.downloadJobDao().getById("job-ready")!!
        assertEquals("asset-canonical", ready.assetId)
        assertEquals(DownloadState.READY, ready.state)
        assertEquals(DownloadState.CANCELLED, database.downloadJobDao().getById("job-queued")!!.state)
    }

    @Test
    fun newerProvisionalJobSurvivesAndTheOlderCanonicalJobIsCancelled() = runBlocking {
        seedWork(CANONICAL_WORK)
        seedWork(PROVISIONAL_WORK)
        seedCanonicalWithProvisional()
        database.downloadJobDao().insert(
            job(id = "job-old", assetId = "asset-canonical", state = DownloadState.QUEUED, updatedAt = 1_000L),
        )
        database.downloadJobDao().insert(
            job(id = "job-new", assetId = "asset-provisional", state = DownloadState.QUEUED, updatedAt = 2_000L),
        )

        val outcome = repository.insertOrMerge(
            incoming = incoming(workId = PROVISIONAL_WORK, contentKey = ContentKey.md5(MediaType.EBOOK, MD5)),
            occurrence = occurrence(SourceId.WELIB, WELIB_REF, hashType = HashType.NONE, hashValue = null),
            provisionalAssetId = "asset-provisional",
            now = 5_000L,
        )

        assertEquals(MergeOutcome.Merged("asset-canonical", "asset-provisional", "job-new"), outcome)
        val newer = database.downloadJobDao().getById("job-new")!!
        assertEquals("asset-canonical", newer.assetId)
        assertEquals(DownloadState.QUEUED, newer.state)
        assertEquals(DownloadState.CANCELLED, database.downloadJobDao().getById("job-old")!!.state)
    }

    @Test
    fun newerCanonicalJobIsKeptAndTheOlderProvisionalJobIsCancelled() = runBlocking {
        seedWork(CANONICAL_WORK)
        seedWork(PROVISIONAL_WORK)
        seedCanonicalWithProvisional()
        database.downloadJobDao().insert(
            job(id = "job-canonical", assetId = "asset-canonical", state = DownloadState.QUEUED, updatedAt = 3_000L),
        )
        database.downloadJobDao().insert(
            job(id = "job-provisional", assetId = "asset-provisional", state = DownloadState.QUEUED, updatedAt = 1_000L),
        )

        val outcome = repository.insertOrMerge(
            incoming = incoming(workId = PROVISIONAL_WORK, contentKey = ContentKey.md5(MediaType.EBOOK, MD5)),
            occurrence = occurrence(SourceId.WELIB, WELIB_REF, hashType = HashType.NONE, hashValue = null),
            provisionalAssetId = "asset-provisional",
            now = 5_000L,
        )

        assertEquals(MergeOutcome.Merged("asset-canonical", "asset-provisional", "job-canonical"), outcome)
        assertEquals(DownloadState.QUEUED, database.downloadJobDao().getById("job-canonical")!!.state)
        val cancelled = database.downloadJobDao().getById("job-provisional")!!
        assertEquals("asset-canonical", cancelled.assetId)
        assertEquals(DownloadState.CANCELLED, cancelled.state)
    }

    @Test
    fun ebookAndAudiobookAreRefusedWithNoWrites() = runBlocking {
        seedWork(CANONICAL_WORK)
        seedWork(PROVISIONAL_WORK)
        database.assetDao().insert(
            asset(
                id = "asset-audiobook",
                workId = CANONICAL_WORK,
                mediaType = MediaType.AUDIOBOOK,
                format = AssetFormat.M4B,
                contentKey = ContentKey.md5(MediaType.AUDIOBOOK, MD5).value,
                hashType = HashType.MD5,
                hashValue = MD5,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-audiobook",
                assetId = "asset-audiobook",
                sourceId = SourceId.ABB,
                sourceRef = MD5,
                isPrimary = true,
            ),
        )

        val outcome = repository.insertOrMerge(
            incoming = incoming(
                workId = PROVISIONAL_WORK,
                mediaType = MediaType.EBOOK,
                contentKey = ContentKey.md5(MediaType.AUDIOBOOK, MD5),
            ),
            occurrence = occurrence(SourceId.LIBGEN, MD5),
            now = 2_000L,
        )

        assertEquals(MergeOutcome.Refused(MergeRefusal.MEDIA_TYPE_MISMATCH), outcome)
        assertEquals(1, database.assetDao().getByWorkId(CANONICAL_WORK).size)
        assertTrue(database.assetDao().getByWorkId(PROVISIONAL_WORK).isEmpty())
        assertEquals(1, database.assetSourceDao().getByAssetId("asset-audiobook").size)
    }

    @Test
    fun theSameHashInDifferentMediaTypesStaysSeparate() = runBlocking {
        seedWork(CANONICAL_WORK)
        seedWork(PROVISIONAL_WORK)

        val ebook = repository.insertOrMerge(
            incoming = incoming(workId = CANONICAL_WORK, contentKey = ContentKey.md5(MediaType.EBOOK, MD5)),
            occurrence = occurrence(SourceId.ANNAS, MD5),
            now = 1_000L,
        )
        val audiobook = repository.insertOrMerge(
            incoming = incoming(
                workId = PROVISIONAL_WORK,
                mediaType = MediaType.AUDIOBOOK,
                contentKey = ContentKey.md5(MediaType.AUDIOBOOK, MD5),
                format = AssetFormat.M4B,
            ),
            occurrence = occurrence(SourceId.ABB, MD5),
            now = 2_000L,
        )

        assertTrue(ebook is MergeOutcome.Inserted)
        assertTrue(audiobook is MergeOutcome.Inserted)
        assertEquals(1, database.assetDao().getByWorkId(CANONICAL_WORK).size)
        assertEquals(1, database.assetDao().getByWorkId(PROVISIONAL_WORK).size)
    }

    @Test
    fun zLibraryFoldAdoptsTheProvisionalDownloadedFileAndReadyState() = runBlocking {
        seedWork(CANONICAL_WORK)
        seedWork(PROVISIONAL_WORK)
        database.assetDao().insert(asset(id = "asset-canonical", contentKey = canonicalKey()))
        database.assetSourceDao().insert(
            source(
                id = "source-canonical",
                assetId = "asset-canonical",
                sourceId = SourceId.ANNAS,
                sourceRef = MD5,
                isPrimary = true,
            ),
        )
        database.assetDao().insert(
            asset(
                id = "asset-zlib",
                workId = PROVISIONAL_WORK,
                contentKey = ContentKey.provisional(MediaType.EBOOK, SourceId.ZLIBRARY, ZLIBRARY_REF).value,
                hashType = HashType.NONE,
                hashValue = null,
                localUri = LOCAL_URI,
                localState = LocalState.READY,
                sizeBytes = 4_242L,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-zlib",
                assetId = "asset-zlib",
                sourceId = SourceId.ZLIBRARY,
                sourceRef = ZLIBRARY_REF,
                isPrimary = true,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )

        val outcome = repository.reconcileZLibrary(
            provisionalAssetId = "asset-zlib",
            md5 = MD5,
            now = 5_000L,
        )

        assertEquals(MergeOutcome.Merged("asset-canonical", "asset-zlib"), outcome)
        val canonical = database.assetDao().getById("asset-canonical")!!
        assertEquals(LOCAL_URI, canonical.localUri)
        assertEquals(LocalState.READY, canonical.localState)
        assertEquals(MD5, canonical.fileMd5)
        assertEquals(4_242L, canonical.sizeBytes)
        assertEquals(5_000L, canonical.updatedAt)
        assertNull(database.assetDao().getById("asset-zlib"))
    }

    @Test
    fun insertOrMergeFoldAdoptsTheProvisionalDownloadedFileAndReadyState() = runBlocking {
        seedWork(CANONICAL_WORK)
        seedWork(PROVISIONAL_WORK)
        database.assetDao().insert(asset(id = "asset-canonical", contentKey = canonicalKey()))
        database.assetSourceDao().insert(
            source(
                id = "source-canonical",
                assetId = "asset-canonical",
                sourceId = SourceId.ANNAS,
                sourceRef = MD5,
                isPrimary = true,
            ),
        )
        database.assetDao().insert(
            asset(
                id = "asset-provisional",
                workId = PROVISIONAL_WORK,
                contentKey = ContentKey.provisional(MediaType.EBOOK, SourceId.WELIB, WELIB_REF).value,
                hashType = HashType.NONE,
                hashValue = null,
                localUri = LOCAL_URI,
                localState = LocalState.READY,
                sizeBytes = 4_242L,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-provisional",
                assetId = "asset-provisional",
                sourceId = SourceId.WELIB,
                sourceRef = WELIB_REF,
                isPrimary = true,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )

        val outcome = repository.insertOrMerge(
            incoming = incoming(workId = PROVISIONAL_WORK, contentKey = ContentKey.md5(MediaType.EBOOK, MD5)),
            occurrence = occurrence(SourceId.WELIB, WELIB_REF, hashType = HashType.NONE, hashValue = null),
            provisionalAssetId = "asset-provisional",
            now = 2_000L,
        )

        assertEquals(MergeOutcome.Merged("asset-canonical", "asset-provisional"), outcome)
        val canonical = database.assetDao().getById("asset-canonical")!!
        assertEquals(LOCAL_URI, canonical.localUri)
        assertEquals(LocalState.READY, canonical.localState)
        assertEquals(4_242L, canonical.sizeBytes)
        assertEquals(2_000L, canonical.updatedAt)
        assertNull(database.assetDao().getById("asset-provisional"))
    }

    @Test
    fun insertOrMergePromotesASuppliedProvisionalAssetWhenNoCanonicalExists() = runBlocking {
        seedWork(PROVISIONAL_WORK)
        val provisionalId = "asset-provisional"
        database.assetDao().insert(
            asset(
                id = provisionalId,
                workId = PROVISIONAL_WORK,
                contentKey = ContentKey.provisional(MediaType.EBOOK, SourceId.WELIB, WELIB_REF).value,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-provisional",
                assetId = provisionalId,
                sourceId = SourceId.WELIB,
                sourceRef = WELIB_REF,
                isPrimary = true,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )

        val outcome = repository.insertOrMerge(
            incoming = incoming(workId = PROVISIONAL_WORK, contentKey = ContentKey.md5(MediaType.EBOOK, MD5)),
            occurrence = occurrence(SourceId.LIBGEN, MD5),
            provisionalAssetId = provisionalId,
            now = 2_000L,
        )

        assertEquals(MergeOutcome.Promoted(provisionalId, canonicalKey()), outcome)
        val assets = database.assetDao().getByWorkId(PROVISIONAL_WORK)
        assertEquals(1, assets.size)
        val promoted = assets.single()
        assertEquals(provisionalId, promoted.id)
        assertEquals(canonicalKey(), promoted.contentKey)
        assertEquals(HashType.MD5, promoted.canonicalHashType)
        assertEquals(MD5, promoted.canonicalHashValue)
        val sources = database.assetSourceDao().getByAssetId(provisionalId)
        assertEquals(setOf(SourceId.WELIB, SourceId.LIBGEN), sources.map { it.sourceId }.toSet())
        assertEquals(1, sources.count { it.isPrimary })
        assertEquals(SourceId.WELIB, sources.single { it.isPrimary }.sourceId)
    }

    @Test
    fun insertOrMergeDerivesTheCanonicalHashFromTheContentKey() = runBlocking {
        seedWork(CANONICAL_WORK)

        val outcome = repository.insertOrMerge(
            incoming = incoming(
                workId = CANONICAL_WORK,
                contentKey = ContentKey.md5(MediaType.EBOOK, MD5),
                hashType = HashType.BTIH,
                hashValue = INFOHASH,
            ),
            occurrence = occurrence(SourceId.ANNAS, MD5),
            now = 1_000L,
        )

        val assetId = (outcome as MergeOutcome.Inserted).assetId
        val asset = database.assetDao().getById(assetId)!!
        assertEquals(HashType.MD5, asset.canonicalHashType)
        assertEquals(MD5, asset.canonicalHashValue)
    }

    @Test
    fun sourceUrlsAreRedactedBeforeTheyReachRoom() = runBlocking {
        seedWork(CANONICAL_WORK)
        val presignedUrl =
            "https://api.torbox.app/v1/api/torrents/requestdl?token=SECRET&torrent_id=1&file_id=2"

        val outcome = repository.insertOrMerge(
            incoming = incoming(workId = CANONICAL_WORK, contentKey = ContentKey.md5(MediaType.EBOOK, MD5)),
            occurrence = occurrence(SourceId.ANNAS, MD5, sourceUrl = presignedUrl),
            now = 1_000L,
        )

        val assetId = (outcome as MergeOutcome.Inserted).assetId
        val stored = database.assetSourceDao().getByAssetId(assetId).single().sourceUrl
        assertEquals(
            "https://api.torbox.app/v1/api/torrents/requestdl" +
                "?token=[redacted]&torrent_id=[redacted]&file_id=[redacted]",
            stored,
        )
    }

    @Test
    fun sourceRefsAreRedactedBeforeTheyReachRoom() = runBlocking {
        seedWork(CANONICAL_WORK)
        val occurrence = occurrence(
            SourceId.ANNAS,
            "c_token=AD67SENTINELctokenVALUE;c_time=176SENTINELctime9999",
            hashValue = MD5,
        )
        val incoming = incoming(workId = CANONICAL_WORK, contentKey = ContentKey.md5(MediaType.EBOOK, MD5))

        val outcome = repository.insertOrMerge(incoming = incoming, occurrence = occurrence, now = 1_000L)

        val assetId = (outcome as MergeOutcome.Inserted).assetId
        val stored = database.assetSourceDao().getByAssetId(assetId).single()
        assertEquals("c_token=[redacted];c_time=[redacted]", stored.sourceRef)
        assertEquals(MD5, stored.hashValue)

        // The redacted ref is the stored identity: re-attaching the same occurrence must not duplicate it.
        repository.insertOrMerge(incoming = incoming, occurrence = occurrence, now = 2_000L)
        assertEquals(1, database.assetSourceDao().getByAssetId(assetId).size)
    }

    @Test
    fun reselectingAFileDoesNotRewriteACompletedJob() = runBlocking {
        seedWork(CANONICAL_WORK)
        val torrentKey = ContentKey.btih(MediaType.AUDIOBOOK, INFOHASH).value
        database.assetDao().insert(
            asset(
                id = "asset-btih",
                mediaType = MediaType.AUDIOBOOK,
                format = AssetFormat.M4B,
                contentKey = torrentKey,
                hashType = HashType.BTIH,
                hashValue = INFOHASH,
            ),
        )
        database.downloadJobDao().insert(
            job(
                id = "job-complete",
                assetId = "asset-btih",
                state = DownloadState.COMPLETE,
                updatedAt = 1_000L,
                torboxFileId = FILE_ID,
            ),
        )

        val outcome = repository.promoteBtihSelection(
            assetId = "asset-btih",
            fileId = 99L,
            multiFileTorrent = false,
            now = 3_000L,
        )

        assertEquals(MergeOutcome.Kept("asset-btih", torrentKey, "job-complete"), outcome)
        val completed = database.downloadJobDao().getById("job-complete")!!
        assertEquals(DownloadState.COMPLETE, completed.state)
        assertEquals(FILE_ID, completed.torboxFileId)
        assertEquals(1_000L, completed.updatedAt)
    }

    @Test
    fun reconcileZLibraryRefusesAMalformedMd5() = runBlocking {
        seedWork(PROVISIONAL_WORK)
        val provisionalKey =
            ContentKey.provisional(MediaType.EBOOK, SourceId.ZLIBRARY, ZLIBRARY_REF).value
        database.assetDao().insert(
            asset(
                id = "asset-zlib",
                workId = PROVISIONAL_WORK,
                contentKey = provisionalKey,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-zlib",
                assetId = "asset-zlib",
                sourceId = SourceId.ZLIBRARY,
                sourceRef = ZLIBRARY_REF,
                isPrimary = true,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )

        val outcome = repository.reconcileZLibrary(
            provisionalAssetId = "asset-zlib",
            md5 = "not-a-valid-md5",
            now = 5_000L,
        )

        assertEquals(MergeOutcome.Refused(MergeRefusal.INVALID_HASH), outcome)
        val asset = database.assetDao().getById("asset-zlib")!!
        assertEquals(provisionalKey, asset.contentKey)
        assertNull(asset.fileMd5)
        assertEquals(1_000L, asset.updatedAt)
    }

    @Test
    fun foldedSourcesKeepTheirLastSeenAtAndTheIncomingOccurrenceGetsNow() = runBlocking {
        seedWork(CANONICAL_WORK)
        seedWork(PROVISIONAL_WORK)
        database.assetDao().insert(asset(id = "asset-canonical", contentKey = canonicalKey()))
        database.assetSourceDao().insert(
            source(
                id = "source-canonical",
                assetId = "asset-canonical",
                sourceId = SourceId.ANNAS,
                sourceRef = MD5,
                isPrimary = true,
            ),
        )
        database.assetDao().insert(
            asset(
                id = "asset-provisional",
                workId = PROVISIONAL_WORK,
                contentKey = ContentKey.provisional(MediaType.EBOOK, SourceId.WELIB, WELIB_REF).value,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-provisional",
                assetId = "asset-provisional",
                sourceId = SourceId.WELIB,
                sourceRef = WELIB_REF,
                isPrimary = true,
                hashType = HashType.NONE,
                hashValue = null,
                lastSeenAt = 3_000L,
            ),
        )

        repository.insertOrMerge(
            incoming = incoming(workId = PROVISIONAL_WORK, contentKey = ContentKey.md5(MediaType.EBOOK, MD5)),
            occurrence = occurrence(SourceId.LIBGEN, MD5),
            provisionalAssetId = "asset-provisional",
            now = 4_000L,
        )

        val canonicalId = database.assetDao().getByContentKey(canonicalKey())!!.id
        assertEquals(
            3_000L,
            database.assetSourceDao().find(canonicalId, SourceId.WELIB, WELIB_REF)?.lastSeenAt,
        )
        assertEquals(
            4_000L,
            database.assetSourceDao().find(canonicalId, SourceId.LIBGEN, MD5)?.lastSeenAt,
        )
    }

    @Test
    fun insertOrMergeRefusesANonProvisionalProvisionalAssetInBothBranches() = runBlocking {
        seedWork(CANONICAL_WORK)
        seedWork(PROVISIONAL_WORK)
        database.assetDao().insert(asset(id = "asset-target", contentKey = canonicalKey()))
        database.assetSourceDao().insert(
            source(
                id = "source-target",
                assetId = "asset-target",
                sourceId = SourceId.ANNAS,
                sourceRef = MD5,
                isPrimary = true,
            ),
        )

        val otherKey = ContentKey.md5(MediaType.EBOOK, OTHER_MD5).value
        database.assetDao().insert(
            asset(
                id = "asset-non-provisional",
                workId = PROVISIONAL_WORK,
                contentKey = otherKey,
                hashType = HashType.MD5,
                hashValue = OTHER_MD5,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-non-provisional",
                assetId = "asset-non-provisional",
                sourceId = SourceId.WELIB,
                sourceRef = OTHER_MD5,
                isPrimary = true,
                hashValue = OTHER_MD5,
            ),
        )

        val canonicalExists = repository.insertOrMerge(
            incoming = incoming(workId = CANONICAL_WORK, contentKey = ContentKey.md5(MediaType.EBOOK, MD5)),
            occurrence = occurrence(SourceId.LIBGEN, MD5),
            provisionalAssetId = "asset-non-provisional",
            now = 2_000L,
        )
        assertEquals(MergeOutcome.Refused(MergeRefusal.NOT_PROVISIONAL), canonicalExists)

        val noCanonical = repository.insertOrMerge(
            incoming = incoming(
                workId = CANONICAL_WORK,
                contentKey = ContentKey.md5(MediaType.EBOOK, THIRD_MD5),
                hashValue = THIRD_MD5,
            ),
            occurrence = occurrence(SourceId.LIBGEN, THIRD_MD5),
            provisionalAssetId = "asset-non-provisional",
            now = 3_000L,
        )
        assertEquals(MergeOutcome.Refused(MergeRefusal.NOT_PROVISIONAL), noCanonical)

        val unchanged = database.assetDao().getById("asset-non-provisional")!!
        assertEquals(otherKey, unchanged.contentKey)
        assertEquals(HashType.MD5, unchanged.canonicalHashType)
        assertEquals(OTHER_MD5, unchanged.canonicalHashValue)
        assertEquals(1, database.assetSourceDao().getByAssetId("asset-non-provisional").size)
        assertEquals(1, database.assetSourceDao().getByAssetId("asset-target").size)
        assertNull(database.assetDao().getByContentKey(ContentKey.md5(MediaType.EBOOK, THIRD_MD5).value))
    }

    @Test
    fun insertOrMergePromotesAProvisionalAssetAndMovesTagsFromTheIncomingWork() = runBlocking {
        seedWork(CANONICAL_WORK)
        seedWork(PROVISIONAL_WORK)
        database.tagDao().insert(Tag(id = "tag-reading", name = "Reading"))
        database.tagDao().addToWork(WorkTag(workId = CANONICAL_WORK, tagId = "tag-reading"))

        val provisionalId = "asset-provisional"
        database.assetDao().insert(
            asset(
                id = provisionalId,
                workId = PROVISIONAL_WORK,
                contentKey = ContentKey.provisional(MediaType.EBOOK, SourceId.WELIB, WELIB_REF).value,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-provisional",
                assetId = provisionalId,
                sourceId = SourceId.WELIB,
                sourceRef = WELIB_REF,
                isPrimary = true,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )

        val outcome = repository.insertOrMerge(
            incoming = incoming(workId = CANONICAL_WORK, contentKey = ContentKey.md5(MediaType.EBOOK, MD5)),
            occurrence = occurrence(SourceId.LIBGEN, MD5),
            provisionalAssetId = provisionalId,
            now = 2_000L,
        )

        assertEquals(MergeOutcome.Promoted(provisionalId, canonicalKey()), outcome)
        assertEquals(
            listOf("Reading"),
            database.tagDao().getTagsForWork(PROVISIONAL_WORK).map { it.name },
        )
        assertTrue(database.tagDao().getTagsForWork(CANONICAL_WORK).isEmpty())
        assertEquals(PROVISIONAL_WORK, database.assetDao().getById(provisionalId)!!.workId)
    }

    @Test
    fun mergePrefersTheMoreAdvancedLocalWinnerEvenWhenTheCanonicalHasAStaleUri() = runBlocking {
        seedWork(CANONICAL_WORK)
        seedWork(PROVISIONAL_WORK)
        database.assetDao().insert(
            asset(
                id = "asset-canonical",
                contentKey = canonicalKey(),
                localUri = STALE_URI,
                localState = LocalState.FAILED,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-canonical",
                assetId = "asset-canonical",
                sourceId = SourceId.ANNAS,
                sourceRef = MD5,
                isPrimary = true,
            ),
        )
        database.assetDao().insert(
            asset(
                id = "asset-provisional",
                workId = PROVISIONAL_WORK,
                contentKey = ContentKey.provisional(MediaType.EBOOK, SourceId.WELIB, WELIB_REF).value,
                hashType = HashType.NONE,
                hashValue = null,
                localUri = LOCAL_URI,
                localState = LocalState.READY,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-provisional",
                assetId = "asset-provisional",
                sourceId = SourceId.WELIB,
                sourceRef = WELIB_REF,
                isPrimary = true,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )

        repository.insertOrMerge(
            incoming = incoming(workId = PROVISIONAL_WORK, contentKey = ContentKey.md5(MediaType.EBOOK, MD5)),
            occurrence = occurrence(SourceId.WELIB, WELIB_REF, hashType = HashType.NONE, hashValue = null),
            provisionalAssetId = "asset-provisional",
            now = 2_000L,
        )

        val canonical = database.assetDao().getById("asset-canonical")!!
        assertEquals(LOCAL_URI, canonical.localUri)
        assertEquals(LocalState.READY, canonical.localState)
        assertNull(database.assetDao().getById("asset-provisional"))
    }

    @Test
    fun multiFileReselectionIsRefusedAfterTheAssetIsReady() = runBlocking {
        seedWork(CANONICAL_WORK)
        val torrentKey = ContentKey.btih(MediaType.AUDIOBOOK, INFOHASH).value
        database.assetDao().insert(
            asset(
                id = "asset-btih",
                mediaType = MediaType.AUDIOBOOK,
                format = AssetFormat.M4B,
                contentKey = torrentKey,
                hashType = HashType.BTIH,
                hashValue = INFOHASH,
                localUri = LOCAL_URI,
                localState = LocalState.READY,
            ),
        )

        val outcome = repository.promoteBtihSelection(
            assetId = "asset-btih",
            fileId = 99L,
            multiFileTorrent = true,
            now = 3_000L,
        )

        assertEquals(MergeOutcome.Refused(MergeRefusal.SELECTION_LOCKED), outcome)
        val asset = database.assetDao().getById("asset-btih")!!
        assertEquals(torrentKey, asset.contentKey)
        assertEquals(LocalState.READY, asset.localState)
        assertEquals(LOCAL_URI, asset.localUri)
    }

    @Test
    fun multiFileReselectionIsRefusedWhenAJobIsAlreadyComplete() = runBlocking {
        seedWork(CANONICAL_WORK)
        val torrentKey = ContentKey.btih(MediaType.AUDIOBOOK, INFOHASH).value
        database.assetDao().insert(
            asset(
                id = "asset-btih",
                mediaType = MediaType.AUDIOBOOK,
                format = AssetFormat.M4B,
                contentKey = torrentKey,
                hashType = HashType.BTIH,
                hashValue = INFOHASH,
            ),
        )
        database.downloadJobDao().insert(
            job(
                id = "job-complete",
                assetId = "asset-btih",
                state = DownloadState.COMPLETE,
                updatedAt = 1_000L,
                torboxFileId = FILE_ID,
            ),
        )

        val outcome = repository.promoteBtihSelection(
            assetId = "asset-btih",
            fileId = 99L,
            multiFileTorrent = true,
            now = 3_000L,
        )

        assertEquals(MergeOutcome.Refused(MergeRefusal.SELECTION_LOCKED), outcome)
        assertEquals(torrentKey, database.assetDao().getById("asset-btih")!!.contentKey)
        assertEquals(FILE_ID, database.downloadJobDao().getById("job-complete")!!.torboxFileId)
    }

    @Test
    fun multiFileSelectionPromotesWithAReadyJobAndRecordsTheFile() = runBlocking {
        seedWork(CANONICAL_WORK)
        val torrentKey = ContentKey.btih(MediaType.AUDIOBOOK, INFOHASH).value
        database.assetDao().insert(
            asset(
                id = "asset-btih",
                mediaType = MediaType.AUDIOBOOK,
                format = AssetFormat.M4B,
                contentKey = torrentKey,
                hashType = HashType.BTIH,
                hashValue = INFOHASH,
                localState = LocalState.REMOTE,
            ),
        )
        database.downloadJobDao().insert(
            job(
                id = "job-ready",
                assetId = "asset-btih",
                state = DownloadState.READY,
                updatedAt = 1_000L,
            ),
        )

        val outcome = repository.promoteBtihSelection(
            assetId = "asset-btih",
            fileId = FILE_ID,
            multiFileTorrent = true,
            now = 3_000L,
        )

        val fileKey = ContentKey.btih(MediaType.AUDIOBOOK, INFOHASH, FILE_ID.toString()).value
        assertEquals(MergeOutcome.Promoted("asset-btih", fileKey), outcome)
        assertEquals(fileKey, database.assetDao().getById("asset-btih")!!.contentKey)
        val ready = database.downloadJobDao().getById("job-ready")!!
        assertEquals(DownloadState.READY, ready.state)
        assertEquals(FILE_ID, ready.torboxFileId)
    }

    @Test
    fun multiFileReselectionIsRefusedDuringADeviceDownloadOrVerification() = runBlocking {
        seedWork(CANONICAL_WORK)
        val cases = listOf(
            DownloadState.DEVICE_DOWNLOADING to INFOHASH,
            DownloadState.VERIFYING to SECOND_INFOHASH,
        )
        cases.forEachIndexed { index, (state, infoHash) ->
            val assetId = "asset-btih-$index"
            val jobId = "job-$index"
            val torrentKey = ContentKey.btih(MediaType.AUDIOBOOK, infoHash).value
            database.assetDao().insert(
                asset(
                    id = assetId,
                    mediaType = MediaType.AUDIOBOOK,
                    format = AssetFormat.M4B,
                    contentKey = torrentKey,
                    hashType = HashType.BTIH,
                    hashValue = infoHash,
                ),
            )
            database.downloadJobDao().insert(
                job(
                    id = jobId,
                    assetId = assetId,
                    state = state,
                    updatedAt = 1_000L,
                    torboxFileId = FILE_ID,
                ),
            )

            val outcome = repository.promoteBtihSelection(
                assetId = assetId,
                fileId = 99L,
                multiFileTorrent = true,
                now = 3_000L,
            )

            assertEquals(MergeOutcome.Refused(MergeRefusal.SELECTION_LOCKED), outcome)
            assertEquals(torrentKey, database.assetDao().getById(assetId)!!.contentKey)
            assertEquals(FILE_ID, database.downloadJobDao().getById(jobId)!!.torboxFileId)
        }
    }

    @Test
    fun mergeBorrowsTheProvisionalUriWhenTheCanonicalWinsButHasNoUri() = runBlocking {
        seedWork(CANONICAL_WORK)
        seedWork(PROVISIONAL_WORK)
        database.assetDao().insert(
            asset(
                id = "asset-canonical",
                contentKey = canonicalKey(),
                localState = LocalState.READY,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-canonical",
                assetId = "asset-canonical",
                sourceId = SourceId.ANNAS,
                sourceRef = MD5,
                isPrimary = true,
            ),
        )
        database.assetDao().insert(
            asset(
                id = "asset-provisional",
                workId = PROVISIONAL_WORK,
                contentKey = ContentKey.provisional(MediaType.EBOOK, SourceId.WELIB, WELIB_REF).value,
                hashType = HashType.NONE,
                hashValue = null,
                localUri = LOCAL_URI,
                localState = LocalState.READY,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-provisional",
                assetId = "asset-provisional",
                sourceId = SourceId.WELIB,
                sourceRef = WELIB_REF,
                isPrimary = true,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )

        repository.insertOrMerge(
            incoming = incoming(workId = PROVISIONAL_WORK, contentKey = ContentKey.md5(MediaType.EBOOK, MD5)),
            occurrence = occurrence(SourceId.WELIB, WELIB_REF, hashType = HashType.NONE, hashValue = null),
            provisionalAssetId = "asset-provisional",
            now = 2_000L,
        )

        val canonical = database.assetDao().getById("asset-canonical")!!
        assertEquals(LocalState.READY, canonical.localState)
        assertEquals(LOCAL_URI, canonical.localUri)
    }

    @Test
    fun btihFoldAdoptsTheProvisionalDownloadedFileAndReadyState() = runBlocking {
        seedWork(CANONICAL_WORK)
        seedWork(PROVISIONAL_WORK)
        val targetKey = ContentKey.btih(MediaType.AUDIOBOOK, INFOHASH, FILE_ID.toString()).value
        database.assetDao().insert(
            asset(
                id = "asset-file",
                workId = CANONICAL_WORK,
                mediaType = MediaType.AUDIOBOOK,
                format = AssetFormat.M4B,
                contentKey = targetKey,
                hashType = HashType.BTIH,
                hashValue = INFOHASH,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-file",
                assetId = "asset-file",
                sourceId = SourceId.ABB,
                sourceRef = INFOHASH,
                isPrimary = true,
                hashType = HashType.BTIH,
                hashValue = INFOHASH,
            ),
        )
        database.assetDao().insert(
            asset(
                id = "asset-torrent",
                workId = PROVISIONAL_WORK,
                mediaType = MediaType.AUDIOBOOK,
                format = AssetFormat.M4B,
                contentKey = ContentKey.btih(MediaType.AUDIOBOOK, INFOHASH).value,
                hashType = HashType.BTIH,
                hashValue = INFOHASH,
                localUri = LOCAL_URI,
                localState = LocalState.READY,
                sizeBytes = 4_242L,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-torrent",
                assetId = "asset-torrent",
                sourceId = SourceId.ABB,
                sourceRef = "$INFOHASH-mirror",
                isPrimary = true,
                hashType = HashType.BTIH,
                hashValue = INFOHASH,
            ),
        )

        val outcome = repository.promoteBtihSelection(
            assetId = "asset-torrent",
            fileId = FILE_ID,
            multiFileTorrent = true,
            now = 6_000L,
        )

        assertEquals(MergeOutcome.Merged("asset-file", "asset-torrent"), outcome)
        val canonical = database.assetDao().getById("asset-file")!!
        assertEquals(LOCAL_URI, canonical.localUri)
        assertEquals(LocalState.READY, canonical.localState)
        assertEquals(4_242L, canonical.sizeBytes)
        assertNull(database.assetDao().getById("asset-torrent"))
    }

    private suspend fun seedCanonicalWithProvisional() {
        database.assetDao().insert(asset(id = "asset-canonical", contentKey = canonicalKey()))
        database.assetSourceDao().insert(
            source(
                id = "source-canonical",
                assetId = "asset-canonical",
                sourceId = SourceId.ANNAS,
                sourceRef = MD5,
                isPrimary = true,
            ),
        )
        database.assetDao().insert(
            asset(
                id = "asset-provisional",
                workId = PROVISIONAL_WORK,
                contentKey = ContentKey.provisional(MediaType.EBOOK, SourceId.WELIB, WELIB_REF).value,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )
        database.assetSourceDao().insert(
            source(
                id = "source-provisional",
                assetId = "asset-provisional",
                sourceId = SourceId.WELIB,
                sourceRef = WELIB_REF,
                isPrimary = true,
                hashType = HashType.NONE,
                hashValue = null,
            ),
        )
    }

    private suspend fun seedWork(id: String) {
        database.workDao().insert(
            Work(id = id, title = id, createdAt = 1_000L, updatedAt = 1_000L),
        )
    }

    private fun incoming(
        workId: String,
        contentKey: ContentKey,
        mediaType: MediaType = contentKey.mediaType,
        format: AssetFormat = AssetFormat.EPUB,
        hashType: HashType = HashType.MD5,
        hashValue: String? = MD5,
    ) = IncomingAsset(
        workId = workId,
        mediaType = mediaType,
        format = format,
        canonicalHashType = hashType,
        canonicalHashValue = hashValue,
        contentKey = contentKey,
    )

    private fun occurrence(
        sourceId: SourceId,
        sourceRef: String,
        hashType: HashType = HashType.MD5,
        hashValue: String? = sourceRef,
        sourceUrl: String? = null,
    ) = SourceOccurrence(
        sourceId = sourceId,
        sourceRef = sourceRef,
        hashType = hashType,
        hashValue = hashValue,
        sourceUrl = sourceUrl,
    )

    private fun asset(
        id: String,
        workId: String = CANONICAL_WORK,
        mediaType: MediaType = MediaType.EBOOK,
        format: AssetFormat = AssetFormat.EPUB,
        hashType: HashType = HashType.MD5,
        hashValue: String? = MD5,
        contentKey: String = canonicalKey(),
        updatedAt: Long = 1_000L,
        localUri: String? = null,
        localState: LocalState = LocalState.REMOTE,
        sizeBytes: Long? = null,
    ) = Asset(
        id = id,
        workId = workId,
        mediaType = mediaType,
        format = format,
        canonicalHashType = hashType,
        canonicalHashValue = hashValue,
        contentKey = contentKey,
        createdAt = 1_000L,
        updatedAt = updatedAt,
        sizeBytes = sizeBytes,
        localUri = localUri,
        localState = localState,
    )

    private fun source(
        id: String,
        assetId: String,
        sourceId: SourceId,
        sourceRef: String,
        isPrimary: Boolean,
        hashType: HashType = HashType.MD5,
        hashValue: String? = MD5,
        lastSeenAt: Long = 1_000L,
    ) = AssetSource(
        id = id,
        assetId = assetId,
        sourceId = sourceId,
        sourceRef = sourceRef,
        hashType = hashType,
        firstSeenAt = 1_000L,
        lastSeenAt = lastSeenAt,
        sourceUrl = null,
        hashValue = hashValue,
        isPrimary = isPrimary,
    )

    private fun job(
        id: String,
        assetId: String,
        state: DownloadState,
        updatedAt: Long,
        torboxFileId: Long? = null,
    ) = DownloadJob(
        id = id,
        assetId = assetId,
        kind = DownloadKind.HTTP,
        createdAt = 1_000L,
        updatedAt = updatedAt,
        state = state,
        torboxFileId = torboxFileId,
    )

    private fun canonicalKey(): String = ContentKey.md5(MediaType.EBOOK, MD5).value

    private companion object {
        const val CANONICAL_WORK = "work-canonical"
        const val PROVISIONAL_WORK = "work-provisional"
        const val MD5 = "d41d8cd98f00b204e9800998ecf8427e"
        const val OTHER_MD5 = "0cc175b9c0f1b6a831c399e269772661"
        const val THIRD_MD5 = "ffffffffffffffffffffffffffffffff"
        const val INFOHASH = "0123456789abcdef0123456789abcdef01234567"
        const val SECOND_INFOHASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val WELIB_REF = "welib-42"
        const val ZLIBRARY_REF = "zlib-42"
        const val FILE_ID = 7L
        const val LOCAL_URI = "content://library/books/zlib-42.epub"
        const val STALE_URI = "content://library/books/stale.epub"
    }
}
