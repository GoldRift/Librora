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
import com.goldrift.librora.data.download.DOC_URI
import com.goldrift.librora.data.download.DocumentProbe
import com.goldrift.librora.data.download.FakeDocumentWriter
import com.goldrift.librora.data.download.PickedDocuments
import com.goldrift.librora.data.download.SafeDocumentResult
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val IMPORT_NOW = 1_700_000_000_000L
private const val FIXTURE_MD5 = "8979e343dde53a3a7272cc6dbeca0c0f"
private val FIXTURE_BYTES: ByteArray = "fake-epub-bytes-for-import".toByteArray()
private const val LIBRORA_NAME = "Frank Herbert - Dune (1965) [01234567].epub"

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LibraryImporterTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var database: LibroraDatabase
    private lateinit var documents: FakePickedDocuments
    private lateinit var writer: FakeDocumentWriter
    private lateinit var probe: FakeDocumentProbe
    private lateinit var tempDir: File
    private val temps = mutableListOf<File>()
    private var tempCounter = 0

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, LibroraDatabase::class.java).build()
        documents = FakePickedDocuments()
        writer = FakeDocumentWriter()
        probe = FakeDocumentProbe()
        tempDir = temporaryFolder.newFolder("import-temps")
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun importer(
        writer: FakeDocumentWriter = this.writer,
        probe: FakeDocumentProbe = this.probe,
    ): LibraryImporter = LibraryImporter(
        database = database,
        documents = documents,
        writer = writer,
        probe = probe,
        tempFile = {
            tempCounter += 1
            File(tempDir, "import-$tempCounter.part").also { temp ->
                temp.createNewFile()
                temps += temp
            }
        },
        now = { IMPORT_NOW },
    )

    private fun assertTempsGone() {
        for (temp in temps) assertFalse("temp still exists: ${temp.name}", temp.exists())
    }

    @Test
    fun aLibroraNamedEpubImportsWithParsedFieldsAndLiteralContentKey() = runBlocking {
        documents.add("content://picked/1", LIBRORA_NAME) { FIXTURE_BYTES.inputStream() }

        val outcome = importer().import(Uri.parse("content://picked/1"))

        assertEquals(ImportOutcome.Imported(LIBRORA_NAME), outcome)
        val work = database.workDao().getAll().single()
        assertEquals("Frank Herbert", work.author)
        assertEquals("Dune", work.title)
        assertEquals(1965, work.year)
        assertEquals("IMPORT", work.metadataSource)
        assertEquals(IMPORT_NOW, work.createdAt)
        val asset = database.assetDao().getAll().single()
        assertEquals(1, database.workDao().getAll().size)
        assertEquals(work.id, asset.workId)
        assertTrue(database.assetSourceDao().getByAssetId(asset.id).isEmpty())
        assertEquals(LocalState.READY, asset.localState)
        assertEquals(DOC_URI, asset.localUri)
        assertEquals(26L, asset.sizeBytes)
        assertEquals("EBOOK:MD5:$FIXTURE_MD5", asset.contentKey)
        assertEquals(FIXTURE_MD5, asset.fileMd5)
        assertEquals(FIXTURE_MD5, asset.canonicalHashValue)
        assertEquals(HashType.MD5, asset.canonicalHashType)
        assertEquals(AssetFormat.EPUB, asset.format)
        assertEquals(MediaType.EBOOK, asset.mediaType)
        assertEquals(1, writer.requests.size)
        assertEquals(26L, writer.requests.single().sizeBytes)
        assertEquals("application/epub+zip", writer.requests.single().mimeType)
        assertTrue(writer.requests.single().fileName.endsWith(".epub"))
        assertTrue(FIXTURE_BYTES.contentEquals(writer.writtenBytes))
        assertTempsGone()
    }

    @Test
    fun aPlainNamedEpubImportsWithWholeStemAsTitle() = runBlocking {
        documents.add("content://picked/plain", "Plain Title.epub") { FIXTURE_BYTES.inputStream() }

        val outcome = importer().import(Uri.parse("content://picked/plain"))

        assertEquals(ImportOutcome.Imported("Plain Title.epub"), outcome)
        val work = database.workDao().getAll().single()
        assertEquals("Plain Title", work.title)
        assertEquals(null, work.author)
        assertEquals(null, work.year)
        assertEquals("IMPORT", work.metadataSource)
        val asset = database.assetDao().getAll().single()
        assertEquals(LocalState.READY, asset.localState)
        assertEquals(DOC_URI, asset.localUri)
        assertEquals("EBOOK:MD5:$FIXTURE_MD5", asset.contentKey)
        assertTempsGone()
    }

    @Test
    fun theStreamEntryPointImportsAKnownEpubFile() = runBlocking {
        val outcome = importer().import(FIXTURE_BYTES.inputStream(), LIBRORA_NAME)

        assertEquals(ImportOutcome.Imported(LIBRORA_NAME), outcome)
        val asset = database.assetDao().getAll().single()
        assertEquals("EBOOK:MD5:$FIXTURE_MD5", asset.contentKey)
        assertEquals(LocalState.READY, asset.localState)
        assertEquals(DOC_URI, asset.localUri)
        assertEquals(1, writer.requests.size)
        assertTempsGone()
    }

    @Test
    fun anExtensionOnlyNameIsRefusedAndWritesNothing() = runBlocking {
        documents.add("content://picked/ext", ".epub") { FIXTURE_BYTES.inputStream() }

        val outcome = importer().import(Uri.parse("content://picked/ext"))

        assertEquals(ImportOutcome.Refused(".epub", "Could not read this file name."), outcome)
        assertTrue(database.workDao().getAll().isEmpty())
        assertTrue(database.assetDao().getAll().isEmpty())
        assertTrue(writer.requests.isEmpty())
        assertTempsGone()
    }

    @Test
    fun theSameBytesTwiceSecondImportIsAlreadyHeldAndWriterCalledOnce() = runBlocking {
        documents.add("content://picked/1", LIBRORA_NAME) { FIXTURE_BYTES.inputStream() }
        documents.add("content://picked/2", LIBRORA_NAME) { FIXTURE_BYTES.inputStream() }
        probe.existing += DOC_URI
        val importer = importer()

        val first = importer.import(Uri.parse("content://picked/1"))
        val second = importer.import(Uri.parse("content://picked/2"))

        assertEquals(ImportOutcome.Imported(LIBRORA_NAME), first)
        assertEquals(ImportOutcome.AlreadyHeld(LIBRORA_NAME), second)
        assertEquals(1, writer.requests.size)
        assertEquals(1, database.workDao().getAll().size)
        assertEquals(1, database.assetDao().getAll().size)
        assertTempsGone()
    }

    @Test
    fun bytesMatchingAHeldRemoteAssetLinkThatAsset() = runBlocking {
        database.workDao().insert(
            Work(id = "work-held", title = "Dune", author = "Frank Herbert", year = 1965, createdAt = 1L, updatedAt = 1L),
        )
        database.assetDao().insert(
            Asset(
                id = "asset-held",
                workId = "work-held",
                mediaType = MediaType.EBOOK,
                format = AssetFormat.EPUB,
                canonicalHashType = HashType.MD5,
                canonicalHashValue = FIXTURE_MD5,
                contentKey = "EBOOK:MD5:$FIXTURE_MD5",
                createdAt = 1L,
                updatedAt = 1L,
                localState = LocalState.REMOTE,
            ),
        )
        documents.add("content://picked/remote", LIBRORA_NAME) { FIXTURE_BYTES.inputStream() }

        val outcome = importer().import(Uri.parse("content://picked/remote"))

        assertEquals(ImportOutcome.Linked(LIBRORA_NAME), outcome)
        assertEquals(1, database.workDao().getAll().size)
        val asset = database.assetDao().getAll().single()
        assertEquals("asset-held", asset.id)
        assertEquals(LocalState.READY, asset.localState)
        assertEquals(DOC_URI, asset.localUri)
        assertEquals(26L, asset.sizeBytes)
        assertEquals(FIXTURE_MD5, asset.fileMd5)
        assertEquals(IMPORT_NOW, asset.updatedAt)
        assertTrue(database.assetSourceDao().getByAssetId(asset.id).isEmpty())
        assertTempsGone()
    }

    @Test
    fun aZipPickIsRefusedNamedAndWritesNothing() = runBlocking {
        documents.add("content://picked/zip", "something.zip") { FIXTURE_BYTES.inputStream() }

        val outcome = importer().import(Uri.parse("content://picked/zip"))

        assertEquals(
            ImportOutcome.Refused("something.zip", "Unsupported file type: .zip"),
            outcome,
        )
        assertTrue(database.workDao().getAll().isEmpty())
        assertTrue(database.assetDao().getAll().isEmpty())
        assertTrue(writer.requests.isEmpty())
        assertTempsGone()
    }

    @Test
    fun aNullStreamIsRefusedNamedAndWritesNothing() = runBlocking {
        documents.add("content://picked/null", LIBRORA_NAME) { null }

        val outcome = importer().import(Uri.parse("content://picked/null"))

        assertEquals(
            ImportOutcome.Refused(LIBRORA_NAME, "The picked file could not be opened."),
            outcome,
        )
        assertTrue(database.workDao().getAll().isEmpty())
        assertTrue(database.assetDao().getAll().isEmpty())
        assertTrue(writer.requests.isEmpty())
        assertTempsGone()
    }

    @Test
    fun aStreamThrowingMidCopyIsRefusedNamedAndWritesNothing() = runBlocking {
        documents.add("content://picked/broken", LIBRORA_NAME) { truncatingStream(FIXTURE_BYTES, keep = 5) }

        val outcome = importer().import(Uri.parse("content://picked/broken"))

        assertEquals(
            ImportOutcome.Refused(LIBRORA_NAME, "The picked file could not be read."),
            outcome,
        )
        assertTrue(database.workDao().getAll().isEmpty())
        assertTrue(database.assetDao().getAll().isEmpty())
        assertTrue(writer.requests.isEmpty())
        assertTempsGone()
    }

    @Test
    fun aWriterFailureWritesNoRowsAndSurfacesTheRedactedMessage() = runBlocking {
        val failingWriter = FakeDocumentWriter(
            outcome = {
                SafeDocumentResult.Failed(
                    "Failed Bearer secret123 https://download.test/book.epub?token=abc123",
                )
            },
        )
        documents.add("content://picked/fail", LIBRORA_NAME) { FIXTURE_BYTES.inputStream() }

        val outcome = importer(writer = failingWriter).import(Uri.parse("content://picked/fail"))

        assertEquals(
            ImportOutcome.Refused(
                LIBRORA_NAME,
                "Failed Bearer [redacted] https://download.test/book.epub?token=[redacted]",
            ),
            outcome,
        )
        assertTrue(database.workDao().getAll().isEmpty())
        assertTrue(database.assetDao().getAll().isEmpty())
        assertEquals(1, failingWriter.requests.size)
        assertTempsGone()
    }
}

private class FakePickedDocuments : PickedDocuments {
    private class Entry(
        val name: String?,
        val supplier: () -> InputStream?,
    )

    private val entries = mutableMapOf<String, Entry>()

    fun add(uri: String, name: String?, supplier: () -> InputStream?) {
        entries[uri] = Entry(name, supplier)
    }

    override fun displayName(uri: Uri): String? = entries[uri.toString()]?.name

    override fun open(uri: Uri): InputStream? = entries[uri.toString()]?.supplier?.invoke()
}

private class FakeDocumentProbe : DocumentProbe {
    val existing = mutableSetOf<String>()

    override fun exists(uri: String): Boolean = uri in existing

    override suspend fun list(): List<String> = emptyList()
}

private fun truncatingStream(bytes: ByteArray, keep: Int): InputStream = object : InputStream() {
    private var position = 0

    override fun read(): Int {
        if (position >= keep) throw IOException("connection reset")
        return bytes[position++].toInt() and 0xFF
    }

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (position >= keep) throw IOException("connection reset")
        val count = minOf(length, keep - position)
        System.arraycopy(bytes, position, target, offset, count)
        position += count
        return count
    }
}
