package com.goldrift.librora.domain.library

import android.app.Application
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.AssetSource
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.SourceState
import com.goldrift.librora.core.database.Tag
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.database.WorkTag
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.download.DownloadReconciler
import com.goldrift.librora.data.download.FakeDocumentWriter
import com.goldrift.librora.data.download.FakeDocuments
import com.goldrift.librora.data.download.FileSystemDownloadFiles
import com.goldrift.librora.data.download.SafeDocumentResult
import com.goldrift.librora.data.download.StorageFolder
import com.goldrift.librora.data.settings.AppearanceMode
import com.goldrift.librora.data.settings.BackupMode
import com.goldrift.librora.data.settings.EinkMode
import com.goldrift.librora.data.extensions.ExtensionSettingsRepository
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.settings.LibroraSettingsSnapshot
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val MD5_ONE = "8979e343dde53a3a7272cc6dbeca0c0f"
private const val MD5_K0 = "00000000000000000000000000000000"
private const val MD5_K1 = "11111111111111111111111111111111"
private const val MD5_K2 = "22222222222222222222222222222222"
private const val KEY_K0 = "EBOOK:MD5:$MD5_K0"
private const val KEY_K1 = "EBOOK:MD5:$MD5_K1"
private const val KEY_K2 = "EBOOK:MD5:$MD5_K2"
private const val TORBOX_KEY = "tbx_SENTINELapiKEY1234567890"
private const val REQUESTDL_TOKEN = "tbxpresignedSENTINEL98765"
private const val BEARER_VALUE = "eyJSENTINELbearerTOKENvalue123"
private const val C_TOKEN_VALUE = "AD67SENTINELctokenVALUE"
private const val C_TIME_VALUE = "176SENTINELctime9999"
private const val GENERIC_TOKEN = "generictokSENTINELvalue"
private const val API_KEY_VALUE = "apikeySENTINELvalue"

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class BackupImporterTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var database: LibroraDatabase
    private lateinit var writer: FakeDocumentWriter
    private lateinit var folder: FakeStorageFolder
    private lateinit var settings: LibroraSettings
    private lateinit var preferencesDataStore: FakePreferencesDataStore
    private lateinit var extensionSettings: ExtensionSettingsRepository
    private lateinit var filesImporter: FakeFilesImporter
    private lateinit var tempDir: File
    private var tempCounter = 0

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, LibroraDatabase::class.java).build()
        writer = FakeDocumentWriter(outcome = { SafeDocumentResult.Written(PLACED_URI) })
        folder = FakeStorageFolder(accessible = true)
        preferencesDataStore = FakePreferencesDataStore()
        settings = LibroraSettings(preferencesDataStore)
        extensionSettings = ExtensionSettingsRepository(preferencesDataStore)
        filesImporter = FakeFilesImporter()
        tempDir = temporaryFolder.newFolder("backup-temps")
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun importer(): BackupImporter = BackupImporter(
        database = database,
        writer = writer,
        folder = folder,
        settings = settings,
        extensionSettings = extensionSettings,
        tempFile = {
            tempCounter += 1
            File(tempDir, "import-" + tempCounter + ".zip").also { it.createNewFile() }
        },
        filesImporter = filesImporter,
    )

    private fun assertTempDirEmpty() {
        val leftovers = tempDir.listFiles()?.toList().orEmpty()
        assertTrue("temp files left behind: " + leftovers, leftovers.isEmpty())
    }

    private fun assertDatabaseEmpty() = runBlocking {
        assertTrue(database.workDao().getAll().isEmpty())
        assertTrue(database.assetDao().getAll().isEmpty())
        assertTrue(database.assetSourceDao().getAll().isEmpty())
        assertTrue(database.tagDao().getAll().isEmpty())
        assertTrue(database.tagDao().getAllWorkTags().isEmpty())
        assertTrue(database.sourceStateDao().getAll().isEmpty())
    }

    @Test
    fun metadataOnlyRoundTripRestoresEveryTableAndSettings() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val sourceDb = Room.inMemoryDatabaseBuilder(context, LibroraDatabase::class.java).build()
        val fixtureWork = Work(
            id = "work-1", title = "Dune", createdAt = 1000L, updatedAt = 2000L, sortTitle = "Dune",
            author = "Frank Herbert", description = "A desert planet", coverUrl = "https://example.test/cover",
            language = "en", year = 1965, publisher = "Chilton",
            metadataJson = "{\"source\":\"LIBGEN\"}", metadataSource = "LIBGEN",
        )
        val fixtureAsset = Asset(
            id = "asset-1", workId = "work-1", mediaType = MediaType.EBOOK, format = AssetFormat.EPUB,
            canonicalHashType = HashType.MD5, canonicalHashValue = MD5_ONE,
            contentKey = "EBOOK:MD5:" + MD5_ONE, createdAt = 1100L, updatedAt = 2100L,
            fileMd5 = MD5_ONE, fileSha256 = "aaaa", sizeBytes = 26L,
            localUri = "content://library/asset-1/book.epub", localState = LocalState.READY,
        )
        val fixtureSource = AssetSource(
            id = "source-1", assetId = "asset-1", sourceId = SourceId.LIBGEN, sourceRef = "libgen-42",
            hashType = HashType.MD5, firstSeenAt = 1100L, lastSeenAt = 2100L,
            sourceUrl = "https://libgen.example.test/book.epub", hashValue = MD5_ONE, isPrimary = true,
        )
        val fixtureTag = Tag(id = "tag-1", name = "classic")
        val fixtureState = SourceState(
            sourceId = SourceId.LIBGEN, enabled = true, health = "OK", lastError = "failed once",
            lastSuccess = 2100L, parserVersion = "3",
        )
        sourceDb.workDao().insert(fixtureWork)
        sourceDb.assetDao().insert(fixtureAsset)
        sourceDb.assetSourceDao().insert(fixtureSource)
        sourceDb.tagDao().insert(fixtureTag)
        sourceDb.tagDao().addToWork(WorkTag(workId = "work-1", tagId = "tag-1"))
        sourceDb.sourceStateDao().insert(fixtureState)
        val output = ByteArrayOutputStream()
        BackupExporter(sourceDb, openDocument = { null }, now = { 1700000000000L }).export(
            output,
            BackupMode.METADATA_ONLY,
            LibroraSettingsSnapshot(
                downloadConcurrency = 3, downloadWifiOnly = true,
                downloadFolderUri = "content://secret-folder-tree",
                einkMode = EinkMode.ON, einkGrayscaleCovers = false,
                appearanceMode = AppearanceMode.DARK, dynamicColor = false,
                automaticUpdateCheck = false,
                legalNoticeAccepted = true,
            ),
        )
        sourceDb.close()

        val report = importer().import(output.toByteArray().inputStream())

        assertFalse(report.refused)
        assertEquals(listOf(fixtureWork), database.workDao().getAll())
        assertEquals(listOf(fixtureAsset), database.assetDao().getAll())
        assertEquals(listOf(fixtureSource), database.assetSourceDao().getAll())
        assertEquals(listOf(fixtureTag), database.tagDao().getAll())
        assertEquals(listOf(WorkTag(workId = "work-1", tagId = "tag-1")), database.tagDao().getAllWorkTags())
        assertEquals(listOf(fixtureState), database.sourceStateDao().getAll())
        assertTrue(database.downloadJobDao().getAll().isEmpty())
        val snapshot = settings.snapshot.first()
        assertEquals(3, snapshot.downloadConcurrency)
        assertTrue(snapshot.downloadWifiOnly)
        assertEquals(EinkMode.ON, snapshot.einkMode)
        assertFalse(snapshot.einkGrayscaleCovers)
        assertEquals(AppearanceMode.DARK, snapshot.appearanceMode)
        assertFalse(snapshot.dynamicColor)
        assertFalse(snapshot.automaticUpdateCheck)
        assertNull(extensionSettings.rawValue(SourceId.ABB, "baseUrl"))
        assertTrue(snapshot.legalNoticeAccepted)
        assertNull(snapshot.downloadFolderUri)
        assertEquals(BackupMode.METADATA_ONLY, snapshot.backupMode)
        assertTempDirEmpty()
    }

    @Test
    fun metadataOnlyImportOfReadyAssetWithForeignUriIsMarkedMissingOnReconcile() = runBlocking {
        val metadata = baseMetadata(BackupMode.METADATA_ONLY)
        metadata.getAsJsonArray("works").add(workObj("work-1", "Dune"))
        metadata.getAsJsonArray("assets").add(
            assetObj("asset-1", "work-1", "EBOOK:MD5:" + MD5_ONE, MD5_ONE, "content://library/asset-1/book.epub"),
        )

        val report = importer().import(containerBytes(metadata, emptyMap()).inputStream())

        assertFalse(report.refused)
        val imported = database.assetDao().getById("asset-1")!!
        assertEquals(LocalState.READY, imported.localState)
        assertEquals("content://library/asset-1/book.epub", imported.localUri)

        DownloadReconciler(
            database = database,
            files = FileSystemDownloadFiles(temporaryFolder.newFolder("parts")),
            folder = folder,
            documents = FakeDocuments(),
            now = { 1700000000000L },
        ).reconcile()

        assertEquals(LocalState.MISSING, database.assetDao().getById("asset-1")!!.localState)
        assertTempDirEmpty()
    }

    @Test
    fun mergeKeepsExistingAssetUnionsSourcesAndTagsAndMapsCrossDeviceWork() = runBlocking {
        val existingWork = Work(id = "work-e", title = "Dune", createdAt = 100L, updatedAt = 100L, author = "Frank Herbert", year = 1965)
        val existingAsset = Asset(
            id = "asset-e", workId = "work-e", mediaType = MediaType.EBOOK, format = AssetFormat.EPUB,
            canonicalHashType = HashType.MD5, canonicalHashValue = MD5_ONE,
            contentKey = "EBOOK:MD5:" + MD5_ONE, createdAt = 110L, updatedAt = 210L,
            fileMd5 = MD5_ONE, sizeBytes = 26L,
            localUri = "content://existing/book.epub", localState = LocalState.READY,
        )
        val existingSource = AssetSource(
            id = "source-e", assetId = "asset-e", sourceId = SourceId.LIBGEN, sourceRef = "libgen-1",
            hashType = HashType.MD5, firstSeenAt = 110L, lastSeenAt = 210L,
            sourceUrl = "https://example.test/libgen", hashValue = MD5_ONE, isPrimary = true,
        )
        database.workDao().insert(existingWork)
        database.assetDao().insert(existingAsset)
        database.assetSourceDao().insert(existingSource)
        database.tagDao().insert(Tag(id = "tag-e", name = "Classic"))
        database.tagDao().addToWork(WorkTag(workId = "work-e", tagId = "tag-e"))

        val metadata = baseMetadata(BackupMode.METADATA_ONLY)
        metadata.getAsJsonArray("works").add(workObj("work-b1", "Dune backup copy"))
        metadata.getAsJsonArray("assets").add(assetObj("asset-b1", "work-b1", "EBOOK:MD5:" + MD5_ONE, MD5_ONE, "content://backup/book.epub"))
        metadata.getAsJsonArray("assetSources").add(sourceObj("source-b-dup", "asset-b1", "LIBGEN", "libgen-1", false, "https://example.test/libgen"))
        metadata.getAsJsonArray("assetSources").add(sourceObj("source-b-abb", "asset-b1", "ABB", "abb-1", true, "https://example.test/abb?token=secret123"))
        metadata.getAsJsonArray("tags").add(tagObj("tag-b1", "classic"))
        metadata.getAsJsonArray("tags").add(tagObj("tag-b2", "newtag"))
        metadata.getAsJsonArray("workTags").add(workTagObj("work-b1", "tag-b1"))
        metadata.getAsJsonArray("workTags").add(workTagObj("work-b1", "tag-b2"))
        val state = JsonObject()
        state.addProperty("sourceId", "ABB")
        state.addProperty("enabled", false)
        state.addProperty("health", "BROKEN")
        state.addProperty("lastError", "failed Bearer abc123")
        state.add("lastSuccess", com.google.gson.JsonNull.INSTANCE)
        state.addProperty("parserVersion", "1")
        metadata.getAsJsonArray("sourceStates").add(state)

        val report = importer().import(containerBytes(metadata, emptyMap()).inputStream())

        assertFalse(report.refused)
        assertEquals(listOf(existingWork), database.workDao().getAll())
        assertEquals(listOf(existingAsset), database.assetDao().getAll())
        val sources = database.assetSourceDao().getByAssetId("asset-e")
        assertEquals(2, sources.size)
        assertEquals(1, sources.count { it.isPrimary })
        assertTrue(sources.single { it.isPrimary }.id == "source-e")
        val abb = sources.single { it.sourceRef == "abb-1" }
        assertEquals("source-b-abb", abb.id)
        assertFalse(abb.isPrimary)
        assertEquals("https://example.test/abb?token=[redacted]", abb.sourceUrl)
        assertEquals(setOf("Classic", "newtag"), database.tagDao().getAll().map { it.name }.toSet())
        assertEquals(setOf("tag-e", "tag-b2"), database.tagDao().getAll().map { it.id }.toSet())
        assertEquals(
            setOf("Classic", "newtag"),
            database.tagDao().getTagsForWork("work-e").map { it.name }.toSet(),
        )
        assertEquals(2, database.tagDao().getAllWorkTags().size)
        val abbState = database.sourceStateDao().getById(SourceId.ABB)
        assertEquals(false, abbState?.enabled)
        assertEquals("failed Bearer [redacted]", abbState?.lastError)
        assertTrue(writer.requests.isEmpty())
        assertTempDirEmpty()
    }

    @Test
    fun bothPlacesNewAssetSkipsHeldContentKeyAndReportsMissingEntry() = runBlocking {
        database.workDao().insert(Work(id = "work-e", title = "Existing", createdAt = 100L, updatedAt = 100L))
        database.assetDao().insert(
            Asset(
                id = "asset-e0", workId = "work-e", mediaType = MediaType.EBOOK, format = AssetFormat.EPUB,
                canonicalHashType = HashType.MD5, canonicalHashValue = MD5_K0, contentKey = KEY_K0,
                createdAt = 110L, updatedAt = 210L, localState = LocalState.REMOTE,
            ),
        )
        val metadata = baseMetadata(BackupMode.BOTH)
        metadata.getAsJsonArray("works").add(workObj("work-b", "Backup"))
        metadata.getAsJsonArray("assets").add(assetObj("asset-k0b", "work-b", KEY_K0, MD5_K0, null))
        metadata.getAsJsonArray("assets").add(assetObj("asset-k1", "work-b", KEY_K1, MD5_K1, "content://backup/k1.epub"))
        metadata.getAsJsonArray("assets").add(assetObj("asset-k2", "work-b", KEY_K2, MD5_K2, "content://backup/k2.epub"))
        metadata.getAsJsonArray("files").add(fileObj(KEY_K0, "files/0001.epub", "Held.epub"))
        metadata.getAsJsonArray("files").add(fileObj(KEY_K1, "files/0002.epub", "Dune.epub"))
        metadata.getAsJsonArray("files").add(fileObj(KEY_K2, "files/0003.epub", "Missing.epub"))
        val entries = mapOf(
            "files/0001.epub" to "held-bytes".toByteArray(),
            "files/0002.epub" to "dune-bytes".toByteArray(),
        )

        val report = importer().import(containerBytes(metadata, entries).inputStream())

        assertFalse(report.refused)
        assertEquals(
            listOf("Held.epub: Already in library", "Dune.epub: Placed", "Missing.epub: Missing"),
            report.lines,
        )
        assertEquals(1, writer.requests.size)
        assertEquals("Dune.epub", writer.requests.single().fileName)
        assertEquals("application/epub+zip", writer.requests.single().mimeType)
        val k1 = database.assetDao().getByContentKey(KEY_K1)
        assertEquals(PLACED_URI, k1?.localUri)
        assertEquals(LocalState.READY, k1?.localState)
        val k2 = database.assetDao().getByContentKey(KEY_K2)
        assertEquals(LocalState.REMOTE, k2?.localState)
        assertNull(k2?.localUri)
        val k0 = database.assetDao().getByContentKey(KEY_K0)
        assertEquals("asset-e0", k0?.id)
        assertEquals("work-e", k0?.workId)
        assertNull(k0?.localUri)
        assertTrue(database.workDao().getAll().any { it.id == "work-b" })
        assertTempDirEmpty()
    }

    @Test
    fun roomFailureAfterPlacementDeletesPlacedDocumentAndRefuses() = runBlocking {
        // Two new assets share one contentKey in the backup: the second insert violates the
        // unique contentKey index inside the merge transaction, after placement happened.
        val metadata = baseMetadata(BackupMode.BOTH)
        metadata.getAsJsonArray("works").add(workObj("work-f", "Failing"))
        metadata.getAsJsonArray("assets").add(assetObj("asset-f1", "work-f", KEY_K1, MD5_K1, "content://backup/k1.epub"))
        metadata.getAsJsonArray("assets").add(assetObj("asset-f2", "work-f", KEY_K1, MD5_K1, "content://backup/k1b.epub"))
        metadata.getAsJsonArray("files").add(fileObj(KEY_K1, "files/0001.epub", "Dune.epub"))
        val entries = mapOf("files/0001.epub" to "dune-bytes".toByteArray())

        val report = importer().import(containerBytes(metadata, entries).inputStream())

        assertTrue(report.refused)
        assertEquals(listOf("backup: Refused, import could not be completed"), report.lines)
        assertEquals(1, writer.requests.size)
        assertEquals(listOf(PLACED_URI), writer.deleted)
        assertDatabaseEmpty()
        assertEquals(2, settings.snapshot.first().downloadConcurrency)
        assertTempDirEmpty()
    }

    @Test
    fun filesOnlyReportsImportedThenAlreadyHeldForRepeatedContainer() = runBlocking {
        val zipBytes = containerBytes(null, mapOf(
            "files/0001.epub" to "one".toByteArray(),
            "files/0002.epub" to "two".toByteArray(),
        ))

        val first = importer().import(zipBytes.inputStream())
        val second = importer().import(zipBytes.inputStream())

        assertFalse(first.refused)
        assertEquals(listOf("files/0001.epub: Imported", "files/0002.epub: Imported"), first.lines)
        assertFalse(second.refused)
        assertEquals(
            listOf("files/0001.epub: Already in library", "files/0002.epub: Already in library"),
            second.lines,
        )
        assertEquals(
            listOf("files/0001.epub", "files/0002.epub", "files/0001.epub", "files/0002.epub"),
            filesImporter.calls,
        )
        assertDatabaseEmpty()
        assertTempDirEmpty()
    }

    @Test
    fun filesCarryingImportIsRefusedWhenFolderInaccessibleButMetadataOnlySucceeds() = runBlocking {
        folder.accessible = false
        val both = baseMetadata(BackupMode.BOTH)
        both.getAsJsonArray("works").add(workObj("work-b", "Backup"))
        both.getAsJsonArray("assets").add(assetObj("asset-k1", "work-b", KEY_K1, MD5_K1, "content://backup/k1.epub"))
        both.getAsJsonArray("files").add(fileObj(KEY_K1, "files/0001.epub", "Dune.epub"))
        val bothBytes = containerBytes(both, mapOf("files/0001.epub" to "dune-bytes".toByteArray()))

        val refusedReport = importer().import(bothBytes.inputStream())

        assertTrue(refusedReport.refused)
        assertEquals(listOf("backup: Refused, library folder is inaccessible"), refusedReport.lines)
        assertTrue(writer.requests.isEmpty())
        assertTrue(filesImporter.calls.isEmpty())
        assertDatabaseEmpty()

        val metaOnly = baseMetadata(BackupMode.METADATA_ONLY)
        metaOnly.getAsJsonArray("works").add(workObj("work-m", "Meta only"))
        val okReport = importer().import(containerBytes(metaOnly, emptyMap()).inputStream())

        assertFalse(okReport.refused)
        assertEquals(listOf("work-m"), database.workDao().getAll().map { it.id })
        assertTempDirEmpty()
    }

    @Test
    fun nonZipContainerIsRefusedWithZeroWrites() = runBlocking {
        val report = importer().import("this is not a zip".toByteArray().inputStream())

        assertTrue(report.refused)
        assertEquals(listOf("backup: Refused, not a ZIP archive"), report.lines)
        assertDatabaseEmpty()
        assertTrue(writer.requests.isEmpty())
        assertTrue(filesImporter.calls.isEmpty())
        assertTempDirEmpty()
    }

    @Test
    fun unsupportedFormatVersionIsRefusedWithZeroWrites() = runBlocking {
        val metadata = JsonObject()
        metadata.addProperty("formatVersion", 2)
        val report = importer().import(containerBytes(metadata, emptyMap()).inputStream())

        assertTrue(report.refused)
        assertEquals(listOf("backup: Refused, unsupported backup format version"), report.lines)
        assertDatabaseEmpty()
        assertTrue(writer.requests.isEmpty())
        assertTrue(filesImporter.calls.isEmpty())
        assertTempDirEmpty()
    }

    @Test
    fun garbageMetadataIsRefusedWithZeroWrites() = runBlocking {
        val report = importer().import(
            containerBytes(null, mapOf("metadata.json" to "not json {{{".toByteArray())).inputStream(),
        )

        assertTrue(report.refused)
        assertEquals(listOf("backup: Refused, backup metadata could not be read"), report.lines)
        assertDatabaseEmpty()
        assertTrue(writer.requests.isEmpty())
        assertTrue(filesImporter.calls.isEmpty())
        assertTempDirEmpty()
    }

    @Test
    fun zipWithNeitherMetadataNorFilesIsRefusedWithZeroWrites() = runBlocking {
        val report = importer().import(
            containerBytes(null, mapOf("readme.txt" to "hello".toByteArray())).inputStream(),
        )

        assertTrue(report.refused)
        assertEquals(listOf("backup: Refused, no backup files found"), report.lines)
        assertDatabaseEmpty()
        assertTrue(writer.requests.isEmpty())
        assertTrue(filesImporter.calls.isEmpty())
        assertTempDirEmpty()
    }

    @Test
    fun v1AbbBaseUrlLandsInExtensionSettings() = runBlocking {
        val metadata = baseMetadata(BackupMode.METADATA_ONLY)

        val report = importer().import(containerBytes(metadata, emptyMap()).inputStream())

        assertFalse(report.refused)
        assertEquals("https://www.audiobookbay.lu", extensionSettings.rawValue(SourceId.ABB, "baseUrl"))
        assertTempDirEmpty()
    }

    @Test
    fun refusedV1AbbBaseUrlImportsWithoutWritingExtensionSetting() = runBlocking {
        val metadata = baseMetadata(BackupMode.METADATA_ONLY)
        metadata.getAsJsonObject("settings").addProperty("abbBaseUrl", "http://audiobookbay.lu")

        val report = importer().import(containerBytes(metadata, emptyMap()).inputStream())

        assertFalse(report.refused)
        assertNull(extensionSettings.rawValue(SourceId.ABB, "baseUrl"))
        assertTempDirEmpty()
    }


    @Test
    fun craftedMetadataSentinelsAreRedactedOnImportedRows() = runBlocking {
        val metadata = baseMetadata(BackupMode.METADATA_ONLY)
        val work = workObj("work-s", "Dune Bearer $TORBOX_KEY https://books.test/view?token=$GENERIC_TOKEN")
        work.addProperty("sortTitle", "Sort https://api.torbox.app/v1?api_key=$TORBOX_KEY")
        work.addProperty("author", "Frank c_token=$C_TOKEN_VALUE c_time=$C_TIME_VALUE")
        work.addProperty("narrator", "Narrator Bearer $BEARER_VALUE")
        work.addProperty(
            "description",
            "Get https://store-4f2.torbox.app/9b1c/requestdl?token=$REQUESTDL_TOKEN&file=book.epub",
        )
        work.addProperty(
            "coverUrl",
            "https://store-4f2.torbox.app/9b1c/requestdl?token=$REQUESTDL_TOKEN&expires=1760000000&file=cover.jpg",
        )
        work.addProperty("language", "English https://books.test/lang?token=$GENERIC_TOKEN")
        work.addProperty("publisher", "Ace Bearer $BEARER_VALUE")
        work.addProperty(
            "metadataJson",
            "{\"note\":\"Bearer $BEARER_VALUE https://books.test/b?token=$GENERIC_TOKEN\"}",
        )
        work.addProperty("metadataSource", "LIBGEN Bearer $BEARER_VALUE")
        work.addProperty("year", 1965)
        metadata.getAsJsonArray("works").add(work)
        metadata.getAsJsonArray("assets").add(
            assetObj("asset-s", "work-s", "EBOOK:MD5:" + MD5_ONE, MD5_ONE, "content://library/book.epub?token=$GENERIC_TOKEN"),
        )
        metadata.getAsJsonArray("assetSources").add(
            sourceObj(
                "source-s", "asset-s", "LIBGEN",
                "c_token=$C_TOKEN_VALUE;c_time=$C_TIME_VALUE", true,
                "https://books.test/book?api_key=$API_KEY_VALUE&page=2",
            ),
        )
        metadata.getAsJsonArray("tags").add(
            tagObj("tag-s", "Fiction Bearer $BEARER_VALUE https://books.test/b?token=$GENERIC_TOKEN"),
        )
        metadata.getAsJsonArray("workTags").add(workTagObj("work-s", "tag-s"))
        val state = JsonObject()
        state.addProperty("sourceId", "LIBGEN")
        state.addProperty("enabled", true)
        state.addProperty("health", "BROKEN Bearer $BEARER_VALUE")
        state.addProperty("lastError", "failed https://store-4f2.torbox.app/9b1c/requestdl?token=$REQUESTDL_TOKEN")
        state.addProperty("lastSuccess", 2100L)
        state.addProperty("parserVersion", "v2 https://api.test/v1?api_key=$TORBOX_KEY")
        metadata.getAsJsonArray("sourceStates").add(state)
        metadata.getAsJsonObject("settings").addProperty(
            "abbBaseUrl", "https://www.audiobookbay.lu/?token=$GENERIC_TOKEN",
        )

        val report = importer().import(containerBytes(metadata, emptyMap()).inputStream())

        assertFalse(report.refused)
        val importedWork = database.workDao().getAll().single()
        assertEquals(
            Work(
                id = "work-s",
                title = "Dune Bearer [redacted] https://books.test/view?token=[redacted]",
                createdAt = 1000L,
                updatedAt = 2000L,
                sortTitle = "Sort https://api.torbox.app/v1?api_key=[redacted]",
                author = "Frank c_token=[redacted] c_time=[redacted]",
                narrator = "Narrator Bearer [redacted]",
                description = "Get https://store-4f2.torbox.app/9b1c/requestdl?token=[redacted]&file=[redacted]",
                coverUrl = "https://store-4f2.torbox.app/9b1c/requestdl?token=[redacted]&expires=[redacted]&file=[redacted]",
                language = "English https://books.test/lang?token=[redacted]",
                year = 1965,
                publisher = "Ace Bearer [redacted]",
                metadataJson = "{\"note\":\"Bearer [redacted] https://books.test/b?token=[redacted]\"}",
                metadataSource = "LIBGEN Bearer [redacted]",
            ),
            importedWork,
        )
        val importedAsset = database.assetDao().getAll().single()
        assertEquals("content://library/book.epub?token=[redacted]", importedAsset.localUri)
        // Hash identifiers are public and survive verbatim.
        assertEquals(MD5_ONE, importedAsset.canonicalHashValue)
        assertEquals("EBOOK:MD5:$MD5_ONE", importedAsset.contentKey)
        assertEquals(MD5_ONE, importedAsset.fileMd5)
        val importedSource = database.assetSourceDao().getAll().single()
        assertEquals("c_token=[redacted];c_time=[redacted]", importedSource.sourceRef)
        assertEquals("https://books.test/book?api_key=[redacted]&page=2", importedSource.sourceUrl)
        assertEquals(
            "Fiction Bearer [redacted] https://books.test/b?token=[redacted]",
            database.tagDao().getAll().single().name,
        )
        val importedState = database.sourceStateDao().getAll().single()
        assertEquals("BROKEN Bearer [redacted]", importedState.health)
        assertEquals(
            "failed https://store-4f2.torbox.app/9b1c/requestdl?token=[redacted]",
            importedState.lastError,
        )
        assertEquals("v2 https://api.test/v1?api_key=[redacted]", importedState.parserVersion)
        assertEquals(
            "https://www.audiobookbay.lu/?token=[redacted]",
            extensionSettings.rawValue(SourceId.ABB, "baseUrl"),
        )
        assertTempDirEmpty()
    }

    @Test
    fun sentinelFileNameIsRedactedInReportLineAndWriterRequest() = runBlocking {
        val metadata = baseMetadata(BackupMode.BOTH)
        metadata.getAsJsonArray("works").add(workObj("work-b", "Backup"))
        metadata.getAsJsonArray("assets").add(
            assetObj("asset-k1", "work-b", KEY_K1, MD5_K1, "content://backup/k1.epub"),
        )
        metadata.getAsJsonArray("files").add(
            fileObj(KEY_K1, "files/0001.epub", "Bearer $BEARER_VALUE book.epub"),
        )
        val entries = mapOf("files/0001.epub" to "dune-bytes".toByteArray())

        val report = importer().import(containerBytes(metadata, entries).inputStream())

        assertFalse(report.refused)
        assertEquals(listOf("Bearer [redacted] book.epub: Placed"), report.lines)
        assertEquals("Bearer [redacted] book.epub", writer.requests.single().fileName)
        assertTempDirEmpty()
    }

    @Test
    fun sentinelEntryNameIsRedactedInFilesOnlyReportLine() = runBlocking {
        val zipBytes = containerBytes(
            null,
            mapOf("files/Bearer $BEARER_VALUE book.epub" to "one".toByteArray()),
        )

        val report = importer().import(zipBytes.inputStream())

        assertFalse(report.refused)
        assertEquals(listOf("files/Bearer [redacted] book.epub: Imported"), report.lines)
        assertTempDirEmpty()
    }

    private fun baseMetadata(mode: BackupMode): JsonObject {
        val root = JsonObject()
        root.addProperty("formatVersion", 1)
        root.addProperty("exportedAt", 1700000000000L)
        root.addProperty("mode", mode.name)
        root.add("works", JsonArray())
        root.add("assets", JsonArray())
        root.add("assetSources", JsonArray())
        root.add("tags", JsonArray())
        root.add("workTags", JsonArray())
        root.add("sourceStates", JsonArray())
        val settingsObj = JsonObject()
        settingsObj.addProperty("downloadConcurrency", 3)
        settingsObj.addProperty("downloadWifiOnly", true)
        settingsObj.addProperty("einkMode", "on")
        settingsObj.addProperty("einkGrayscaleCovers", false)
        settingsObj.addProperty("appearanceMode", "dark")
        settingsObj.addProperty("dynamicColor", false)
        settingsObj.addProperty("automaticUpdateCheck", false)
        settingsObj.addProperty("abbBaseUrl", "https://www.audiobookbay.lu")
        settingsObj.addProperty("legalNoticeAccepted", true)
        root.add("settings", settingsObj)
        root.add("files", JsonArray())
        return root
    }

    private fun workObj(id: String, title: String): JsonObject {
        val obj = JsonObject()
        obj.addProperty("id", id)
        obj.addProperty("title", title)
        obj.addProperty("createdAt", 1000L)
        obj.addProperty("updatedAt", 2000L)
        return obj
    }

    private fun assetObj(id: String, workId: String, contentKey: String, md5: String, localUri: String?): JsonObject {
        val obj = JsonObject()
        obj.addProperty("id", id)
        obj.addProperty("workId", workId)
        obj.addProperty("mediaType", "EBOOK")
        obj.addProperty("format", "EPUB")
        obj.addProperty("canonicalHashType", "MD5")
        obj.addProperty("canonicalHashValue", md5)
        obj.addProperty("contentKey", contentKey)
        obj.addProperty("createdAt", 1100L)
        obj.addProperty("updatedAt", 2100L)
        obj.addProperty("fileMd5", md5)
        if (localUri == null) obj.add("localUri", com.google.gson.JsonNull.INSTANCE) else obj.addProperty("localUri", localUri)
        obj.addProperty("localState", "READY")
        return obj
    }

    private fun sourceObj(id: String, assetId: String, sourceId: String, sourceRef: String, isPrimary: Boolean, sourceUrl: String): JsonObject {
        val obj = JsonObject()
        obj.addProperty("id", id)
        obj.addProperty("assetId", assetId)
        obj.addProperty("sourceId", sourceId)
        obj.addProperty("sourceRef", sourceRef)
        obj.addProperty("hashType", "MD5")
        obj.addProperty("firstSeenAt", 1100L)
        obj.addProperty("lastSeenAt", 2100L)
        obj.addProperty("sourceUrl", sourceUrl)
        obj.addProperty("isPrimary", isPrimary)
        return obj
    }

    private fun tagObj(id: String, name: String): JsonObject {
        val obj = JsonObject()
        obj.addProperty("id", id)
        obj.addProperty("name", name)
        return obj
    }

    private fun workTagObj(workId: String, tagId: String): JsonObject {
        val obj = JsonObject()
        obj.addProperty("workId", workId)
        obj.addProperty("tagId", tagId)
        return obj
    }

    private fun fileObj(contentKey: String, entry: String, fileName: String): JsonObject {
        val obj = JsonObject()
        obj.addProperty("contentKey", contentKey)
        obj.addProperty("entry", entry)
        obj.addProperty("fileName", fileName)
        return obj
    }

    private fun containerBytes(metadata: JsonObject?, entries: Map<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            if (metadata != null) {
                zip.putNextEntry(ZipEntry("metadata.json"))
                zip.write(GsonBuilder().disableHtmlEscaping().serializeNulls().create().toJson(metadata).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private class FakeStorageFolder(var accessible: Boolean) : StorageFolder {
        override suspend fun treeUri(): String? = if (accessible) "content://tree" else null
        override suspend fun remember(treeUri: String): Boolean = true
        override suspend fun isAccessible(): Boolean = accessible
    }

    private class FakeFilesImporter : BackupFileImporter {
        val calls = mutableListOf<String>()
        private val seen = mutableSetOf<String>()

        override suspend fun importStream(name: String, input: InputStream): ImportOutcome {
            calls += name
            input.readBytes()
            return if (seen.add(name)) ImportOutcome.Imported(name) else ImportOutcome.AlreadyHeld(name)
        }
    }

    private class FakePreferencesDataStore : DataStore<Preferences> {
        private val flow = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = flow
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            val updated = transform(flow.value)
            flow.value = updated
            return updated
        }
    }

    private companion object {
        const val PLACED_URI = "content://placed/dune.epub"
    }
}