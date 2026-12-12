package com.goldrift.librora.domain.library

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.data.download.DocumentProbe
import com.goldrift.librora.data.download.FakeDocumentWriter
import com.goldrift.librora.data.download.FolderCandidate
import com.goldrift.librora.data.download.PickedDocuments
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val CLAIM_NOW = 1_700_000_000_000L
private const val CLAIM_MD5 = "8979e343dde53a3a7272cc6dbeca0c0f"
private val CLAIM_BYTES: ByteArray = "fake-epub-bytes-for-import".toByteArray()
private const val MATCHING_NAME = "Frank Herbert - Dune (1965) [8979e343].epub"
private const val WRONG_NAME = "Frank Herbert - Dune (1965) [00000000].epub"
private const val CANDIDATE_URI = "content://folder/dune"
private const val OTHER_URI = "content://folder/other-dune"
private const val REFERENCED_PLAIN_URI =
    "content://com.android.externalstorage.documents/document/primary%3ABooks%2FDune%20%5B8979e343%5D.epub"
private const val REFERENCED_TREE_URI =
    "content://com.android.externalstorage.documents/tree/primary%3ABooks/document/primary%3ABooks%2FDune%20%5B8979e343%5D.epub"

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class FolderClaimTest {
    private lateinit var database: LibroraDatabase
    private lateinit var documents: ClaimFakePickedDocuments
    private lateinit var writer: FakeDocumentWriter
    private lateinit var probe: ClaimFakeDocumentProbe

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, LibroraDatabase::class.java).build()
        documents = ClaimFakePickedDocuments()
        writer = FakeDocumentWriter()
        probe = ClaimFakeDocumentProbe()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun importer(): LibraryImporter = LibraryImporter(
        database = database,
        documents = documents,
        writer = writer,
        probe = probe,
        tempFile = { File.createTempFile("claim-", ".part") },
        now = { CLAIM_NOW },
    )

    private suspend fun seedAsset(
        id: String = "asset-held",
        workId: String = "work-held",
        contentKey: String = "EBOOK:MD5:$CLAIM_MD5",
        localState: LocalState = LocalState.REMOTE,
        localUri: String? = null,
    ) {
        database.workDao().insert(
            Work(id = workId, title = "Dune", author = "Frank Herbert", year = 1965, createdAt = 1L, updatedAt = 1L),
        )
        database.assetDao().insert(
            Asset(
                id = id,
                workId = workId,
                mediaType = MediaType.EBOOK,
                format = AssetFormat.EPUB,
                canonicalHashType = HashType.MD5,
                canonicalHashValue = CLAIM_MD5,
                contentKey = contentKey,
                createdAt = 1L,
                updatedAt = 1L,
                localUri = localUri,
                localState = localState,
            ),
        )
    }

    @Test
    fun aMatchingFragmentCandidateIsImportedReadyAtItsOwnUriWithoutWriting() = runBlocking {
        documents.add(CANDIDATE_URI, MATCHING_NAME) { CLAIM_BYTES.inputStream() }

        val outcome = importer().claim(FolderCandidate(CANDIDATE_URI, MATCHING_NAME, 26L))

        assertEquals(ImportOutcome.Imported(MATCHING_NAME), outcome)
        val work = database.workDao().getAll().single()
        assertEquals("Frank Herbert", work.author)
        assertEquals("Dune", work.title)
        assertEquals(1965, work.year)
        assertEquals("IMPORT", work.metadataSource)
        assertEquals(CLAIM_NOW, work.createdAt)
        val asset = database.assetDao().getAll().single()
        assertEquals(work.id, asset.workId)
        assertTrue(database.assetSourceDao().getByAssetId(asset.id).isEmpty())
        assertEquals(LocalState.READY, asset.localState)
        assertEquals(CANDIDATE_URI, asset.localUri)
        assertEquals(26L, asset.sizeBytes)
        assertEquals("EBOOK:MD5:$CLAIM_MD5", asset.contentKey)
        assertEquals(CLAIM_MD5, asset.fileMd5)
        assertEquals(CLAIM_MD5, asset.canonicalHashValue)
        assertEquals(HashType.MD5, asset.canonicalHashType)
        assertEquals(AssetFormat.EPUB, asset.format)
        assertEquals(MediaType.EBOOK, asset.mediaType)
        assertTrue(writer.requests.isEmpty())
        assertTrue(writer.deleted.isEmpty())
    }

    @Test
    fun aWrongFragmentIsRefusedByNameAndLeavesEverythingUntouched() = runBlocking {
        documents.add(CANDIDATE_URI, WRONG_NAME) { CLAIM_BYTES.inputStream() }

        val outcome = importer().claim(FolderCandidate(CANDIDATE_URI, WRONG_NAME, 26L))

        assertEquals(
            ImportOutcome.Refused(WRONG_NAME, "The file name hash does not match the file contents."),
            outcome,
        )
        assertTrue(database.workDao().getAll().isEmpty())
        assertTrue(database.assetDao().getAll().isEmpty())
        assertTrue(writer.requests.isEmpty())
        assertTrue(writer.deleted.isEmpty())
    }

    @Test
    fun aLiveReadyAssetWithTheSameContentKeyIsAlreadyHeld() = runBlocking {
        seedAsset(localState = LocalState.READY, localUri = OTHER_URI)
        probe.existing += OTHER_URI
        documents.add(CANDIDATE_URI, MATCHING_NAME) { CLAIM_BYTES.inputStream() }

        val outcome = importer().claim(FolderCandidate(CANDIDATE_URI, MATCHING_NAME, 26L))

        assertEquals(ImportOutcome.AlreadyHeld(MATCHING_NAME), outcome)
        assertEquals(1, database.workDao().getAll().size)
        val asset = database.assetDao().getAll().single()
        assertEquals(OTHER_URI, asset.localUri)
        assertEquals(LocalState.READY, asset.localState)
        assertTrue(writer.requests.isEmpty())
        assertTrue(writer.deleted.isEmpty())
    }

    @Test
    fun aRemoteAssetWithTheSameContentKeyIsLinkedToTheCandidate() = runBlocking {
        seedAsset(localState = LocalState.REMOTE, localUri = null)
        documents.add(CANDIDATE_URI, MATCHING_NAME) { CLAIM_BYTES.inputStream() }

        val outcome = importer().claim(FolderCandidate(CANDIDATE_URI, MATCHING_NAME, 26L))

        assertEquals(ImportOutcome.Linked(MATCHING_NAME), outcome)
        assertEquals(1, database.workDao().getAll().size)
        val asset = database.assetDao().getAll().single()
        assertEquals("asset-held", asset.id)
        assertEquals(LocalState.READY, asset.localState)
        assertEquals(CANDIDATE_URI, asset.localUri)
        assertEquals(26L, asset.sizeBytes)
        assertEquals(CLAIM_MD5, asset.fileMd5)
        assertEquals(CLAIM_NOW, asset.updatedAt)
        assertTrue(writer.requests.isEmpty())
        assertTrue(writer.deleted.isEmpty())
    }

    @Test
    fun aCandidateAlreadyReferencedByDocumentIdIsExcludedBeforeAnyOpen() = runBlocking {
        seedAsset(localState = LocalState.READY, localUri = REFERENCED_PLAIN_URI)
        probe.existing += REFERENCED_PLAIN_URI
        documents.add(REFERENCED_TREE_URI, MATCHING_NAME) { CLAIM_BYTES.inputStream() }
        probe.candidates += FolderCandidate(REFERENCED_TREE_URI, MATCHING_NAME, 26L)
        val importer = importer()

        assertTrue(importer.claimableCandidates().isEmpty())
        assertEquals(
            ImportOutcome.AlreadyHeld(MATCHING_NAME),
            importer.claim(FolderCandidate(REFERENCED_TREE_URI, MATCHING_NAME, 26L)),
        )
        assertTrue(documents.opened.isEmpty())
        assertTrue(writer.requests.isEmpty())
        assertTrue(writer.deleted.isEmpty())
    }

    @Test
    fun claimableCandidatesAreNameOrderedAndDropNamesWithoutTheSuffix() = runBlocking {
        val bee = FolderCandidate("content://folder/bee", "Bee Book [22222222].epub", 2L)
        val aye = FolderCandidate("content://folder/aye", "Aye Book [11111111].epub", 1L)
        val plain = FolderCandidate("content://folder/plain", "Plain Book.epub", 3L)
        probe.candidates += listOf(bee, plain, aye)

        assertEquals(listOf(aye, bee), importer().claimableCandidates())
        assertTrue(documents.opened.isEmpty())
    }

    @Test
    fun anUnsupportedExtensionCandidateIsRefusedByNameWithoutOpening() = runBlocking {
        val name = "Some Archive [8979e343].zip"
        documents.add(CANDIDATE_URI, name) { CLAIM_BYTES.inputStream() }

        val outcome = importer().claim(FolderCandidate(CANDIDATE_URI, name, 26L))

        assertEquals(ImportOutcome.Refused(name, "Unsupported file type: .zip"), outcome)
        assertTrue(documents.opened.isEmpty())
        assertTrue(database.assetDao().getAll().isEmpty())
        assertTrue(writer.requests.isEmpty())
        assertTrue(writer.deleted.isEmpty())
    }

    @Test
    fun aCandidateWhoseStreamCannotBeOpenedIsRefusedByName() = runBlocking {
        documents.add(CANDIDATE_URI, MATCHING_NAME) { null }

        val outcome = importer().claim(FolderCandidate(CANDIDATE_URI, MATCHING_NAME, 26L))

        assertEquals(
            ImportOutcome.Refused(MATCHING_NAME, "The file could not be opened."),
            outcome,
        )
        assertTrue(database.assetDao().getAll().isEmpty())
        assertTrue(writer.requests.isEmpty())
        assertTrue(writer.deleted.isEmpty())
    }
}

private class ClaimFakePickedDocuments : PickedDocuments {
    private class Entry(val name: String?, val supplier: () -> InputStream?)

    private val entries = mutableMapOf<String, Entry>()
    val opened = mutableListOf<String>()

    fun add(uri: String, name: String?, supplier: () -> InputStream?) {
        entries[uri] = Entry(name, supplier)
    }

    override fun displayName(uri: Uri): String? = entries[uri.toString()]?.name

    override fun open(uri: Uri): InputStream? {
        opened += uri.toString()
        return entries[uri.toString()]?.supplier?.invoke()
    }
}

private class ClaimFakeDocumentProbe : DocumentProbe {
    val existing = mutableSetOf<String>()
    val candidates = mutableListOf<FolderCandidate>()

    override fun exists(uri: String): Boolean = uri in existing

    override suspend fun list(): List<String> = candidates.map { it.uri }

    override suspend fun listCandidates(): List<FolderCandidate> = candidates
}
