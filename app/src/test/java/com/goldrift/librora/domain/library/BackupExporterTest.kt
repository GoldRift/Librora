package com.goldrift.librora.domain.library

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.AssetSource
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.SourceState
import com.goldrift.librora.core.database.Tag
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.database.WorkTag
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.settings.AppearanceMode
import com.goldrift.librora.data.settings.BackupMode
import com.goldrift.librora.data.settings.EinkMode
import com.goldrift.librora.data.settings.LibroraSettingsSnapshot
import com.google.gson.JsonParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val EXPORT_NOW = 1_700_000_000_000L
private const val MD5_ONE = "8979e343dde53a3a7272cc6dbeca0c0f"
private const val MD5_TWO = "11111111111111111111111111111111"
private const val TORBOX_KEY = "torbox-secret-key-12345"
private const val PRESIGNED_TOKEN = "presigned-secret-67890"
private const val PRESIGNED_URL = "https://download.example.test/requestdl/book.epub?token=$PRESIGNED_TOKEN"
private const val JOB_ERROR = "download job error fixture"
private const val FOLDER_URI = "content://secret-folder-tree"
private val FILE_BYTES: ByteArray = "fake-epub-bytes-for-backup".toByteArray()

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class BackupExporterTest {
    private lateinit var database: LibroraDatabase
    private lateinit var documents: MutableMap<String, InputStream?>
    private lateinit var settings: LibroraSettingsSnapshot

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, LibroraDatabase::class.java).build()
        documents = mutableMapOf()
        settings = LibroraSettingsSnapshot(
            downloadConcurrency = 3,
            downloadWifiOnly = true,
            downloadFolderUri = FOLDER_URI,
            einkMode = EinkMode.ON,
            einkGrayscaleCovers = false,
            appearanceMode = AppearanceMode.DARK,
            dynamicColor = false,
            automaticUpdateCheck = false,
            backupMode = BackupMode.BOTH,
            legalNoticeAccepted = true,
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun exporter(): BackupExporter = BackupExporter(
        database = database,
        openDocument = { uri -> documents[uri] },
        now = { EXPORT_NOW },
    )

    private suspend fun seedRows(withSecondReadyAsset: Boolean = false) {
        database.workDao().insert(
            Work(
                id = "work-1",
                title = "Dune",
                createdAt = 1000L,
                updatedAt = 2000L,
                sortTitle = "Dune",
                author = "Frank Herbert",
                narrator = null,
                description = "Bearer $TORBOX_KEY",
                coverUrl = PRESIGNED_URL,
                language = "en",
                year = 1965,
                publisher = "Chilton",
                metadataJson = "{\"source\":\"LIBGEN\"}",
                metadataSource = "LIBGEN",
            ),
        )
        database.assetDao().insert(
            Asset(
                id = "asset-1",
                workId = "work-1",
                mediaType = MediaType.EBOOK,
                format = AssetFormat.EPUB,
                canonicalHashType = HashType.MD5,
                canonicalHashValue = MD5_ONE,
                contentKey = "EBOOK:MD5:$MD5_ONE",
                createdAt = 1100L,
                updatedAt = 2100L,
                fileMd5 = MD5_ONE,
                fileSha256 = "aaaa",
                sizeBytes = 26L,
                durationSeconds = null,
                bitrate = null,
                localUri = "content://library/asset-1/book.epub",
                localState = LocalState.READY,
            ),
        )
        if (withSecondReadyAsset) {
            database.assetDao().insert(
                Asset(
                    id = "asset-2",
                    workId = "work-1",
                    mediaType = MediaType.EBOOK,
                    format = AssetFormat.EPUB,
                    canonicalHashType = HashType.MD5,
                    canonicalHashValue = MD5_TWO,
                    contentKey = "EBOOK:MD5:$MD5_TWO",
                    createdAt = 1200L,
                    updatedAt = 2200L,
                    fileMd5 = MD5_TWO,
                    localUri = "content://library/asset-2/book.epub",
                    localState = LocalState.READY,
                ),
            )
        }
        database.assetSourceDao().insert(
            AssetSource(
                id = "source-1",
                assetId = "asset-1",
                sourceId = SourceId.LIBGEN,
                sourceRef = "libgen-42",
                hashType = HashType.MD5,
                firstSeenAt = 1100L,
                lastSeenAt = 2100L,
                sourceUrl = "https://libgen.example.test/book.epub?token=$TORBOX_KEY",
                hashValue = MD5_ONE,
                isPrimary = true,
            ),
        )
        database.tagDao().insert(Tag(id = "tag-1", name = "classic"))
        database.tagDao().addToWork(WorkTag(workId = "work-1", tagId = "tag-1"))
        database.sourceStateDao().insert(
            SourceState(
                sourceId = SourceId.LIBGEN,
                enabled = true,
                health = "OK",
                lastError = "failed $PRESIGNED_URL $JOB_ERROR",
                lastSuccess = 2100L,
                parserVersion = "3",
            ),
        )
        database.downloadJobDao().insert(
            DownloadJob(
                id = "job-1",
                assetId = "asset-1",
                kind = DownloadKind.HTTP,
                createdAt = 1300L,
                updatedAt = 2300L,
                state = DownloadState.FAILED,
                errorMessage = "$JOB_ERROR $PRESIGNED_URL Bearer $TORBOX_KEY",
            ),
        )
    }

    private fun unzip(bytes: ByteArray): LinkedHashMap<String, ByteArray> {
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes()
                zip.closeEntry()
            }
        }
        return entries
    }

    private fun metadataOf(entries: Map<String, ByteArray>) =
        JsonParser.parseString(entries.getValue("metadata.json").decodeToString()).asJsonObject

    @Test
    fun metadataOnlyExportsLiteralRowsRedactedAndWithoutFolderUriOrSecrets() = runBlocking {
        seedRows()

        val output = ByteArrayOutputStream()
        val report = exporter().export(output, BackupMode.METADATA_ONLY, settings)

        assertEquals(BackupMode.METADATA_ONLY, report.mode)
        assertEquals(1, report.works)
        assertEquals(1, report.assets)
        assertEquals(1, report.assetSources)
        assertEquals(1, report.tags)
        assertEquals(1, report.workTags)
        assertEquals(1, report.sourceStates)
        assertEquals(0, report.filesWritten)
        assertEquals(emptyList<String>(), report.skippedFileNames)
        assertEquals(listOf("metadata.json: Exported"), report.lines)

        val entries = unzip(output.toByteArray())
        assertEquals(listOf("metadata.json"), entries.keys.toList())
        val metadataText = entries.getValue("metadata.json").decodeToString()
        val metadata = metadataOf(entries)
        assertEquals(1, metadata.get("formatVersion").asInt)
        assertEquals(EXPORT_NOW, metadata.get("exportedAt").asLong)
        assertEquals("METADATA_ONLY", metadata.get("mode").asString)
        assertEquals(0, metadata.getAsJsonArray("files").size())

        val work = metadata.getAsJsonArray("works")[0].asJsonObject
        assertEquals("work-1", work.get("id").asString)
        assertEquals("Dune", work.get("title").asString)
        assertEquals(1000L, work.get("createdAt").asLong)
        assertEquals(2000L, work.get("updatedAt").asLong)
        assertEquals("Dune", work.get("sortTitle").asString)
        assertEquals("Frank Herbert", work.get("author").asString)
        assertTrue(work.get("narrator").isJsonNull)
        assertEquals("Bearer [redacted]", work.get("description").asString)
        assertEquals(
            "https://download.example.test/requestdl/book.epub?token=[redacted]",
            work.get("coverUrl").asString,
        )
        assertEquals("en", work.get("language").asString)
        assertEquals(1965, work.get("year").asInt)
        assertEquals("Chilton", work.get("publisher").asString)
        assertEquals("{\"source\":\"LIBGEN\"}", work.get("metadataJson").asString)
        assertEquals("LIBGEN", work.get("metadataSource").asString)

        val asset = metadata.getAsJsonArray("assets")[0].asJsonObject
        assertEquals("asset-1", asset.get("id").asString)
        assertEquals("work-1", asset.get("workId").asString)
        assertEquals("EBOOK", asset.get("mediaType").asString)
        assertEquals("EPUB", asset.get("format").asString)
        assertEquals("MD5", asset.get("canonicalHashType").asString)
        assertEquals(MD5_ONE, asset.get("canonicalHashValue").asString)
        assertEquals("EBOOK:MD5:$MD5_ONE", asset.get("contentKey").asString)
        assertEquals(1100L, asset.get("createdAt").asLong)
        assertEquals(2100L, asset.get("updatedAt").asLong)
        assertEquals(MD5_ONE, asset.get("fileMd5").asString)
        assertEquals("aaaa", asset.get("fileSha256").asString)
        assertEquals(26L, asset.get("sizeBytes").asLong)
        assertTrue(asset.get("durationSeconds").isJsonNull)
        assertTrue(asset.get("bitrate").isJsonNull)
        assertEquals("content://library/asset-1/book.epub", asset.get("localUri").asString)
        assertEquals("READY", asset.get("localState").asString)

        val source = metadata.getAsJsonArray("assetSources")[0].asJsonObject
        assertEquals("source-1", source.get("id").asString)
        assertEquals("asset-1", source.get("assetId").asString)
        assertEquals("LIBGEN", source.get("sourceId").asString)
        assertEquals("libgen-42", source.get("sourceRef").asString)
        assertEquals("MD5", source.get("hashType").asString)
        assertEquals(1100L, source.get("firstSeenAt").asLong)
        assertEquals(2100L, source.get("lastSeenAt").asLong)
        assertEquals(
            "https://libgen.example.test/book.epub?token=[redacted]",
            source.get("sourceUrl").asString,
        )
        assertEquals(MD5_ONE, source.get("hashValue").asString)
        assertTrue(source.get("isPrimary").asBoolean)

        val tag = metadata.getAsJsonArray("tags")[0].asJsonObject
        assertEquals("tag-1", tag.get("id").asString)
        assertEquals("classic", tag.get("name").asString)

        val workTag = metadata.getAsJsonArray("workTags")[0].asJsonObject
        assertEquals("work-1", workTag.get("workId").asString)
        assertEquals("tag-1", workTag.get("tagId").asString)

        val state = metadata.getAsJsonArray("sourceStates")[0].asJsonObject
        assertEquals("LIBGEN", state.get("sourceId").asString)
        assertTrue(state.get("enabled").asBoolean)
        assertEquals("OK", state.get("health").asString)
        assertEquals(
            "failed https://download.example.test/requestdl/book.epub?token=[redacted] $JOB_ERROR",
            state.get("lastError").asString,
        )
        assertEquals(2100L, state.get("lastSuccess").asLong)
        assertEquals("3", state.get("parserVersion").asString)

        val exportedSettings = metadata.getAsJsonObject("settings")
        assertFalse(exportedSettings.has("downloadFolderUri"))
        assertFalse(exportedSettings.has("backupMode"))
        assertEquals(3, exportedSettings.get("downloadConcurrency").asInt)
        assertTrue(exportedSettings.get("downloadWifiOnly").asBoolean)
        assertEquals("on", exportedSettings.get("einkMode").asString)
        assertFalse(exportedSettings.get("einkGrayscaleCovers").asBoolean)
        assertEquals("dark", exportedSettings.get("appearanceMode").asString)
        assertFalse(exportedSettings.get("dynamicColor").asBoolean)
        assertFalse(exportedSettings.get("automaticUpdateCheck").asBoolean)
        assertFalse(exportedSettings.has("abbBaseUrl"))
        assertTrue(exportedSettings.get("legalNoticeAccepted").asBoolean)

        assertFalse(metadataText.contains(TORBOX_KEY))
        assertFalse(metadataText.contains(PRESIGNED_TOKEN))
        assertFalse(metadataText.contains(PRESIGNED_URL))
        assertFalse(metadataText.contains("abbBaseUrl"))
        assertFalse(metadataText.contains(FOLDER_URI))
        assertFalse(output.toByteArray().decodeToString().contains(TORBOX_KEY))
        assertFalse(output.toByteArray().decodeToString().contains(PRESIGNED_TOKEN))
        val lastError = state.get("lastError").asString
        assertFalse(lastError.contains(PRESIGNED_URL))
    }

    @Test
    fun bothExportsTheHeldFileBytesAndSkipsAnUnopenableReadyAssetByName() = runBlocking {
        seedRows(withSecondReadyAsset = true)
        documents["content://library/asset-1/book.epub"] = FILE_BYTES.inputStream()
        documents["content://library/asset-2/book.epub"] = null

        val output = ByteArrayOutputStream()
        val report = exporter().export(output, BackupMode.BOTH, settings)

        assertEquals(1, report.filesWritten)
        assertEquals(
            listOf("Frank Herbert - Dune (1965) [11111111].epub"),
            report.skippedFileNames,
        )
        assertEquals(
            listOf(
                "metadata.json: Exported",
                "Frank Herbert - Dune (1965) [8979e343].epub: Exported",
                "Frank Herbert - Dune (1965) [11111111].epub: Skipped, document could not be opened",
            ),
            report.lines,
        )

        val entries = unzip(output.toByteArray())
        assertEquals(listOf("metadata.json", "files/0001.epub"), entries.keys.toList())
        assertTrue(FILE_BYTES.contentEquals(entries.getValue("files/0001.epub")))

        val metadata = metadataOf(entries)
        assertEquals("BOTH", metadata.get("mode").asString)
        val files = metadata.getAsJsonArray("files")
        assertEquals(1, files.size())
        val file = files[0].asJsonObject
        assertEquals("EBOOK:MD5:$MD5_ONE", file.get("contentKey").asString)
        assertEquals("files/0001.epub", file.get("entry").asString)
        assertEquals(
            "Frank Herbert - Dune (1965) [8979e343].epub",
            file.get("fileName").asString,
        )
    }


    @Test
    fun sentinelTitleAuthorAndFreeTextFieldsAreRedactedInMetadataFileNameAndReport() = runBlocking {
        database.workDao().insert(
            Work(
                id = "work-1",
                title = "Dune Bearer $TORBOX_KEY https://books.test/view?token=$PRESIGNED_TOKEN",
                createdAt = 1000L,
                updatedAt = 2000L,
                author = "Frank Bearer $TORBOX_KEY",
                description = "Bearer $TORBOX_KEY",
                coverUrl = PRESIGNED_URL,
                language = "en",
                year = 1965,
                publisher = "Chilton",
                metadataJson = "{\"note\":\"Bearer $TORBOX_KEY\"}",
                metadataSource = "LIBGEN Bearer $TORBOX_KEY",
            ),
        )
        database.assetDao().insert(
            Asset(
                id = "asset-1",
                workId = "work-1",
                mediaType = MediaType.EBOOK,
                format = AssetFormat.EPUB,
                canonicalHashType = HashType.MD5,
                canonicalHashValue = MD5_ONE,
                contentKey = "EBOOK:MD5:$MD5_ONE",
                createdAt = 1100L,
                updatedAt = 2100L,
                localUri = "content://library/asset-1/book.epub",
                localState = LocalState.READY,
            ),
        )
        database.assetSourceDao().insert(
            AssetSource(
                id = "source-1",
                assetId = "asset-1",
                sourceId = SourceId.LIBGEN,
                sourceRef = "Bearer $TORBOX_KEY",
                hashType = HashType.MD5,
                firstSeenAt = 1100L,
                lastSeenAt = 2100L,
                sourceUrl = "https://libgen.example.test/book.epub?token=$TORBOX_KEY",
                hashValue = MD5_ONE,
                isPrimary = true,
            ),
        )
        database.tagDao().insert(Tag(id = "tag-1", name = "Bearer $TORBOX_KEY"))
        database.sourceStateDao().insert(
            SourceState(
                sourceId = SourceId.LIBGEN,
                enabled = true,
                health = "OK Bearer $TORBOX_KEY",
                lastError = "failed $PRESIGNED_URL",
                parserVersion = "3 https://api.test/v1?api_key=$TORBOX_KEY",
            ),
        )
        documents["content://library/asset-1/book.epub"] = FILE_BYTES.inputStream()

        val output = ByteArrayOutputStream()
        val report = exporter().export(output, BackupMode.BOTH, settings)

        val expectedFileName =
            "Frank Bearer [redacted] - Dune Bearer [redacted] " +
                "https___books.test_view_token=[redacted] (1965) [8979e343].epub"
        assertEquals(listOf("metadata.json: Exported", "$expectedFileName: Exported"), report.lines)

        val entries = unzip(output.toByteArray())
        assertEquals(listOf("metadata.json", "files/0001.epub"), entries.keys.toList())
        assertTrue(FILE_BYTES.contentEquals(entries.getValue("files/0001.epub")))
        val metadataText = entries.getValue("metadata.json").decodeToString()
        val metadata = metadataOf(entries)

        val work = metadata.getAsJsonArray("works")[0].asJsonObject
        assertEquals(
            "Dune Bearer [redacted] https://books.test/view?token=[redacted]",
            work.get("title").asString,
        )
        assertEquals("Frank Bearer [redacted]", work.get("author").asString)
        assertEquals("{\"note\":\"Bearer [redacted]\"}", work.get("metadataJson").asString)
        assertEquals("LIBGEN Bearer [redacted]", work.get("metadataSource").asString)

        val source = metadata.getAsJsonArray("assetSources")[0].asJsonObject
        assertEquals("Bearer [redacted]", source.get("sourceRef").asString)
        assertEquals(MD5_ONE, source.get("hashValue").asString)

        assertEquals(
            "Bearer [redacted]",
            metadata.getAsJsonArray("tags")[0].asJsonObject.get("name").asString,
        )

        val state = metadata.getAsJsonArray("sourceStates")[0].asJsonObject
        assertEquals("OK Bearer [redacted]", state.get("health").asString)
        assertEquals("3 https://api.test/v1?api_key=[redacted]", state.get("parserVersion").asString)

        val file = metadata.getAsJsonArray("files")[0].asJsonObject
        assertEquals(expectedFileName, file.get("fileName").asString)
        assertEquals("files/0001.epub", file.get("entry").asString)

        assertFalse(metadataText.contains(TORBOX_KEY))
        assertFalse(metadataText.contains(PRESIGNED_TOKEN))
        val rawZip = String(output.toByteArray(), Charsets.ISO_8859_1)
        assertFalse(rawZip.contains(TORBOX_KEY))
        assertFalse(rawZip.contains(PRESIGNED_TOKEN))
        assertFalse(rawZip.contains(FOLDER_URI))
    }

    @Test
    fun filesOnlyWritesOnlyFileEntriesAndNoMetadata() = runBlocking {
        seedRows(withSecondReadyAsset = true)
        documents["content://library/asset-1/book.epub"] = FILE_BYTES.inputStream()
        documents["content://library/asset-2/book.epub"] = null

        val output = ByteArrayOutputStream()
        val report = exporter().export(output, BackupMode.FILES_ONLY, settings)

        assertEquals(BackupMode.FILES_ONLY, report.mode)
        assertEquals(0, report.works)
        assertEquals(0, report.assets)
        assertEquals(0, report.assetSources)
        assertEquals(0, report.tags)
        assertEquals(0, report.workTags)
        assertEquals(0, report.sourceStates)
        assertEquals(1, report.filesWritten)
        assertEquals(
            listOf("Frank Herbert - Dune (1965) [11111111].epub"),
            report.skippedFileNames,
        )

        val entries = unzip(output.toByteArray())
        assertEquals(listOf("files/0001.epub"), entries.keys.toList())
        assertTrue(FILE_BYTES.contentEquals(entries.getValue("files/0001.epub")))
        assertFalse(entries.containsKey("metadata.json"))
    }

    @Test
    fun filesOnlyWithNoOpenableHeldFileIsRefusedBeforeWritingAnything() = runBlocking {
        seedRows()
        documents["content://library/asset-1/book.epub"] = null

        val output = ByteArrayOutputStream()
        try {
            exporter().export(output, BackupMode.FILES_ONLY, settings)
            fail("FILES_ONLY with zero files written must be refused")
        } catch (expected: BackupExportException) {
            assertEquals(
                "FILES_ONLY backup refused: no held files could be opened",
                expected.message,
            )
        }
        assertEquals(0, output.size())
    }
}