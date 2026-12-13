package com.goldrift.librora.domain.library

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.AssetSource
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.SearchHistory
import com.goldrift.librora.core.database.SourceState
import com.goldrift.librora.core.database.Tag
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.database.WorkTag
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.download.DownloadActionIntents
import com.goldrift.librora.data.download.DownloadController
import com.goldrift.librora.data.download.DownloadEngine
import com.goldrift.librora.data.download.DownloadLinkRefresher
import com.goldrift.librora.core.network.HttpRequest
import com.goldrift.librora.core.network.HttpResponse
import com.goldrift.librora.core.network.HttpTransport
import com.goldrift.librora.core.security.SecretCipher
import com.goldrift.librora.core.security.SecretStorage
import com.goldrift.librora.core.security.TorBoxApiKeyStore
import com.goldrift.librora.core.updater.InstalledVersion
import com.goldrift.librora.core.updater.InstalledVersionProvider
import com.goldrift.librora.core.updater.UpdateChecker
import com.goldrift.librora.core.updater.UpdateManifestParser
import com.goldrift.librora.core.updater.UpdaterFetch
import com.goldrift.librora.core.updater.UpdaterTransport
import com.goldrift.librora.data.download.BOOK_BYTES
import com.goldrift.librora.data.download.DownloadLinkRefresh
import com.goldrift.librora.data.download.DownloadNotifications
import com.goldrift.librora.data.download.FakeDocumentWriter
import com.goldrift.librora.data.download.FakeDownloadTransport
import com.goldrift.librora.data.download.FileSystemDownloadFiles
import com.goldrift.librora.data.download.FreeSpaceProbe
import com.goldrift.librora.data.download.NetworkPolicy
import com.goldrift.librora.data.download.TorBoxDownloadRequestSource
import com.goldrift.librora.data.download.downloadRequest
import com.goldrift.librora.data.download.publicDnsValidator
import com.goldrift.librora.data.download.seedJob
import com.goldrift.librora.data.download.seedTorBoxJob
import com.goldrift.librora.data.download.streamResponse
import com.goldrift.librora.data.download.StorageFolder
import com.goldrift.librora.data.settings.BackupMode
import com.goldrift.librora.data.extensions.ExtensionCookieJar
import com.goldrift.librora.data.extensions.ExtensionInstallResult
import com.goldrift.librora.data.extensions.ExtensionManifestParser
import com.goldrift.librora.data.extensions.ExtensionManifestResult
import com.goldrift.librora.data.extensions.ExtensionOrigin
import com.goldrift.librora.data.extensions.ExtensionProbe
import com.goldrift.librora.data.extensions.FileExtensionStore
import com.goldrift.librora.data.extensions.ExtensionSettingsRepository
import com.goldrift.librora.data.extensions.JsExtensionContext
import com.goldrift.librora.data.extensions.QuickJsRuntime
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.sources.SourceHealth
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.sources.SourceStateRepository
import com.goldrift.librora.data.torbox.TorBoxJobManager
import com.goldrift.librora.data.torbox.TorBoxServer
import com.goldrift.librora.data.torbox.failureEnvelope
import com.goldrift.librora.data.torbox.torBoxClient
import com.goldrift.librora.domain.search.FakeSearchAdapter
import com.goldrift.librora.domain.search.SearchOccurrence
import com.goldrift.librora.domain.search.SearchResult
import com.goldrift.librora.domain.search.md5Item
import com.goldrift.librora.domain.search.searchRegistry
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val SWEEP_NOW = 1_700_000_000_000L
private const val SWEEP_MD5 = "8982350c2a76a8a617d745b98200a544"
private const val EXPORT_LOCAL_URI = "content://library/sweep.epub?token=generictokSENTINELvalue"
private val EXPORT_FILE_BYTES: ByteArray = "sweep-file-bytes".toByteArray()
private const val TORBOX_KEY = "tbx_SENTINELapiKEY1234567890"
private const val REQUESTDL_TOKEN = "tbxpresignedSENTINEL98765"
private const val BEARER_VALUE = "eyJSENTINELbearerTOKENvalue123"
private const val C_TOKEN_VALUE = "AD67SENTINELctokenVALUE"
private const val C_TIME_VALUE = "176SENTINELctime9999"
private const val GENERIC_TOKEN = "generictokSENTINELvalue"
private const val API_KEY_VALUE = "apikeySENTINELvalue"

private val SENTINELS = listOf(
    TORBOX_KEY,
    REQUESTDL_TOKEN,
    BEARER_VALUE,
    C_TOKEN_VALUE,
    C_TIME_VALUE,
    GENERIC_TOKEN,
    API_KEY_VALUE,
)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class RedactionSentinelSweepTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var database: LibroraDatabase
    private lateinit var files: FileSystemDownloadFiles
    private lateinit var settings: LibroraSettings
    private lateinit var settingsScope: CoroutineScope
    private lateinit var addToLibrary: AddToLibrary

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, LibroraDatabase::class.java).build()
        files = FileSystemDownloadFiles(temporaryFolder.newFolder("parts"))
        settingsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        settings = LibroraSettings(
            PreferenceDataStoreFactory.create(
                scope = settingsScope,
                produceFile = { File(temporaryFolder.root, "settings.preferences_pb") },
            ),
        )
        val notifications = DownloadNotifications(context, DownloadActionIntents { _, _ -> null })
        val assets = AssetMergeRepository(database)
        addToLibrary = AddToLibrary(
            database = database,
            assets = assets,
            registry = searchRegistry(
                FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty },
            ),
            downloads = DownloadController(
                database = database,
                settings = settings,
                engine = DownloadEngine(
                    database = database,
                    transport = FakeDownloadTransport { error("this test starts nothing") },
                    files = files,
                    writer = FakeDocumentWriter(),
                    refresher = DownloadLinkRefresher.None,
                    freeSpace = FreeSpaceProbe { 1_000_000L },
                    network = NetworkPolicy { true },
                    now = { SWEEP_NOW },
                ),
                files = files,
                notifications = notifications,
                now = { SWEEP_NOW },
            ),
            torbox = TorBoxJobManager(
                client = torBoxClient(TorBoxServer(), apiKey = null),
                database = database,
                assets = assets,
            ),
            now = { SWEEP_NOW },
        )
    }

    @After
    fun tearDown() {
        database.close()
        settingsScope.cancel()
        runBlocking { settingsScope.coroutineContext.job.join() }
    }

    @Test
    fun noSentinelPersistsInWorkOrAssetSourceWrittenByAddToLibrary() = runBlocking {
        val item = md5Item(SourceId.LIBGEN, SWEEP_MD5).copy(
            title = "Dune Bearer $BEARER_VALUE mirror " +
                "https://books.example.invalid/view?token=$GENERIC_TOKEN",
            author = "Frank c_token=$C_TOKEN_VALUE; c_time=$C_TIME_VALUE",
            description = "Get https://store-4f2.torbox.app/9b1c/requestdl" +
                "?token=$REQUESTDL_TOKEN&file=book.epub from " +
                "https://api.torbox.app/v1?api_key=$TORBOX_KEY",
            coverUrl = "https://store-4f2.torbox.app/9b1c/requestdl" +
                "?token=$REQUESTDL_TOKEN&expires=1760000000&file=cover.jpg",
            language = "English https://books.example.invalid/lang?token=$GENERIC_TOKEN",
            publisher = "Ace Bearer $BEARER_VALUE",
            sourceRef = "c_token=$C_TOKEN_VALUE;c_time=$C_TIME_VALUE",
            sourceUrl = "https://books.example.invalid/book?api_key=$API_KEY_VALUE&page=2",
        )

        addToLibrary.add(
            SearchResult(
                contentKey = item.contentKey,
                occurrences = listOf(SearchOccurrence(item, isPrimary = true)),
            ),
        )

        val work = database.workDao().getAll().single()
        val persistedWorkFields = listOf(
            work.title,
            work.author,
            work.description,
            work.coverUrl,
            work.language,
            work.publisher,
            work.metadataSource,
        )
        val source = database.assetSourceDao().getAll().single()
        val persistedSourceFields = listOf(
            source.sourceRef,
            source.sourceUrl,
            source.hashValue,
        )

        for (sentinel in SENTINELS) {
            for (field in persistedWorkFields) {
                assertFalse("sentinel leaked into Work field: $field", field.orEmpty().contains(sentinel))
            }
            for (field in persistedSourceFields) {
                assertFalse("sentinel leaked into AssetSource field: $field", field.orEmpty().contains(sentinel))
            }
        }
        // The content hash is a public identifier, not a secret: it must survive verbatim.
        assertEquals(SWEEP_MD5, source.hashValue)
    }

    @Test
    fun noSentinelPersistsInDownloadJobEtagAndLastModifiedViaEngine() = runBlocking {
        seedJob(database)
        val transport = FakeDownloadTransport {
            streamResponse(
                headers = mapOf(
                    "ETag" to "\"https://store-4f2.torbox.app/9b1c/requestdl?token=$REQUESTDL_TOKEN\"",
                    "Last-Modified" to "Bearer $BEARER_VALUE c_token=$C_TOKEN_VALUE c_time=$C_TIME_VALUE",
                ),
            )
        }
        val engine = DownloadEngine(
            database = database,
            transport = transport,
            files = files,
            writer = FakeDocumentWriter(),
            refresher = DownloadLinkRefresher.None,
            freeSpace = FreeSpaceProbe { 1_000_000L },
            network = NetworkPolicy { true },
            validator = publicDnsValidator(),
            now = { SWEEP_NOW },
        )

        engine.download(downloadRequest(expectedSize = BOOK_BYTES.size.toLong()))

        val job = database.downloadJobDao().getAll().single()
        assertNoSentinel(listOf(job.errorCode, job.errorMessage, job.etag, job.lastModified), "DownloadJob via engine headers")
    }

    @Test
    fun noSentinelPersistsInDownloadJobErrorViaRefresherMessage() = runBlocking {
        seedJob(database)
        val message = "refused Bearer $BEARER_VALUE c_token=$C_TOKEN_VALUE c_time=$C_TIME_VALUE " +
            "https://store-4f2.torbox.app/9b1c/requestdl?token=$REQUESTDL_TOKEN " +
            "https://api.test/v1?api_key=$TORBOX_KEY https://books.test/b?token=$GENERIC_TOKEN"
        val transport = FakeDownloadTransport { streamResponse(status = 403) }
        val engine = DownloadEngine(
            database = database,
            transport = transport,
            files = files,
            writer = FakeDocumentWriter(),
            refresher = DownloadLinkRefresher { DownloadLinkRefresh.Unavailable(message) },
            freeSpace = FreeSpaceProbe { 1_000_000L },
            network = NetworkPolicy { true },
            validator = publicDnsValidator(),
            now = { SWEEP_NOW },
        )

        engine.download(downloadRequest())

        val job = database.downloadJobDao().getAll().single()
        assertNoSentinel(listOf(job.errorCode, job.errorMessage), "DownloadJob via refresher error")
    }

    @Test
    fun noSentinelPersistsInTorBoxRefusedJobViaRequestSource() = runBlocking {
        val job = seedTorBoxJob(database)
        val detail = "invalid key $TORBOX_KEY Bearer $BEARER_VALUE c_token=$C_TOKEN_VALUE " +
            "c_time=$C_TIME_VALUE https://store-4f2.torbox.app/9b1c/requestdl?token=$REQUESTDL_TOKEN " +
            "https://api.test/v1?api_key=$API_KEY_VALUE https://books.test/b?token=$GENERIC_TOKEN"
        val server = TorBoxServer(linkReply = failureEnvelope(detail))
        val source = TorBoxDownloadRequestSource(torBoxClient(server, apiKey = TORBOX_KEY), database)

        source.request(job, size = null)

        val failed = database.downloadJobDao().getById(job.id)!!
        assertNoSentinel(listOf(failed.errorCode, failed.errorMessage), "DownloadJob via TorBox request source")
    }

    @Test
    fun noSentinelPersistsInSourceStateViaRepository() = runBlocking {
        val repository = SourceStateRepository(database.sourceStateDao())
        val raw = "failed Bearer $BEARER_VALUE c_token=$C_TOKEN_VALUE c_time=$C_TIME_VALUE " +
            "https://store-4f2.torbox.app/9b1c/requestdl?token=$REQUESTDL_TOKEN " +
            "https://api.test/v1?api_key=$TORBOX_KEY https://books.test/b?token=$GENERIC_TOKEN"

        repository.recordError(SourceId.LIBGEN, raw, SourceHealth.DEGRADED)
        repository.recordSuccess(SourceId.LIBGEN, parserVersion = "v2 $raw", now = SWEEP_NOW)
        repository.setHealth(SourceId.LIBGEN, SourceHealth.HEALTHY)

        val stored = database.sourceStateDao().getById(SourceId.LIBGEN)!!
        assertNoSentinel(
            listOf(stored.lastError, stored.health, stored.parserVersion),
            "SourceState via repository",
        )
    }

    @Test
    fun noSentinelPersistsInInstalledExtensionViaStore() = runBlocking {
        val dir = temporaryFolder.newFolder("pkg").apply { mkdirs() }
        val manifestJson = """
            {
              "id": "com.example.books",
              "name": "Ex Bearer $BEARER_VALUE https://dl.test/requestdl?token=$REQUESTDL_TOKEN",
              "version": "1.0.0",
              "apiVersion": 1,
              "mediaTypes": ["ebook"],
              "hosts": ["example.com"],
              "capabilities": ["search"],
              "pagination": "page"
            }
        """.trimIndent()
        File(dir, "manifest.json").writeText(manifestJson)
        File(dir, "main.js").writeText("function search() { return []; }")
        val store = FileExtensionStore(
            temporaryFolder.newFolder("extensions"),
            database.installedExtensionDao(),
            ExtensionProbe { _, _ -> true },
            clock = { SWEEP_NOW },
        )
        val origin = ExtensionOrigin.Repository(
            "https://repo.test/index?token=$GENERIC_TOKEN&api_key=$TORBOX_KEY",
        )

        val result = store.install(dir, origin)

        val installed = (result as ExtensionInstallResult.Installed).installedPackage
        val stored = database.installedExtensionDao().getById(installed.entity.sourceId)!!
        assertNoSentinel(listOf(stored.name, stored.origin, stored.manifestJson), "InstalledExtension via store")
        // The stored manifestJson is parsed back on read: redaction must keep it parseable.
        assertEquals(listOf(installed.entity.sourceId), store.list().map { it.entity.sourceId })
    }

    @Test
    fun noSentinelPersistsInTagViaLibraryTags() = runBlocking {
        val name = "Fiction Bearer $BEARER_VALUE c_token=$C_TOKEN_VALUE c_time=$C_TIME_VALUE " +
            "https://store-4f2.torbox.app/9b1c/requestdl?token=$REQUESTDL_TOKEN " +
            "https://api.test/v1?api_key=$TORBOX_KEY https://books.test/b?token=$GENERIC_TOKEN"

        LibraryTags(database).getOrCreateTag(name)

        val stored = database.tagDao().getAll().single()
        assertNoSentinel(listOf(stored.name), "Tag via LibraryTags")
    }

    @Test
    fun noSentinelPersistsInSettingsSnapshotViaUpdateCheckerAndFolderUri() = runBlocking {
        val sha256 = "0123456789abcdef".repeat(4)
        val manifestJson = """{"version":"1.2.4","versionCode":10204,""" +
            """"notes":"Bearer $BEARER_VALUE c_token=$C_TOKEN_VALUE c_time=$C_TIME_VALUE """ +
            """https://store-4f2.torbox.app/9b1c/requestdl?token=$REQUESTDL_TOKEN """ +
            """https://api.test/v1?api_key=$TORBOX_KEY",""" +
            """"apk":{"url":"https://github.com/GoldRift/Librora/releases/download/v1.2.4/librora.apk?token=$GENERIC_TOKEN",""" +
            """"size":12345678,"sha256":"$sha256"}}"""
        val transport = object : UpdaterTransport {
            override suspend fun fetch(url: String): UpdaterFetch =
                UpdaterFetch(manifestJson.toByteArray(Charsets.UTF_8), manifestJson.length.toLong())
        }
        val provider = object : InstalledVersionProvider {
            override fun get(): InstalledVersion = InstalledVersion("1.2.3", 10203, canSelfUpdate = true)
        }
        val clock = object : Clock() {
            override fun getZone(): ZoneId = ZoneOffset.UTC
            override fun withZone(zone: ZoneId): Clock = this
            override fun instant(): Instant = Instant.ofEpochMilli(SWEEP_NOW)
        }
        val checker = UpdateChecker(settings, transport, provider, clock)

        checker.check(manual = true)
        settings.setDownloadFolderUri(
            "content://com.android.externalstorage.documents/tree/books?token=$GENERIC_TOKEN",
        )

        val snapshot = settings.snapshot.first()
        assertNoSentinel(
            listOf(snapshot.downloadFolderUri, snapshot.pendingUpdateManifestJson),
            "settings snapshot",
        )
        // The stored pending manifest is parsed back by UpdateChecker: it must stay parseable.
        val parsed = UpdateManifestParser.parse(snapshot.pendingUpdateManifestJson!!)
        assertEquals(10204, parsed?.versionCode)
    }

    @Test
    fun noSentinelPersistsInEncryptedTorBoxKeyPayload() {
        var storedPayload: String? = null
        val storage = object : SecretStorage {
            override fun read(): String? = storedPayload
            override fun write(payload: String) { storedPayload = payload }
            override fun clear() { storedPayload = null }
        }
        val cipher = object : SecretCipher {
            override fun encrypt(plaintext: String): ByteArray =
                plaintext.map { (it.code xor 0x5A).toChar() }.joinToString("").toByteArray(Charsets.UTF_8)

            override fun decrypt(ciphertext: ByteArray): String =
                String(ciphertext, Charsets.UTF_8).map { (it.code xor 0x5A).toChar() }.joinToString("")
        }
        val store = TorBoxApiKeyStore(cipher, storage)

        store.save(TORBOX_KEY)

        assertNoSentinel(listOf(storedPayload), "encrypted TorBox key payload")
        assertEquals(TORBOX_KEY, store.read())
    }

    @Test
    fun noSentinelReachesExtensionLogAtBridge() = runBlocking {
        val logs = mutableListOf<String>()
        val transport = object : HttpTransport {
            override suspend fun execute(request: HttpRequest): HttpResponse =
                HttpResponse(request.url, 200, emptyMap(), "ok")
        }
        val manifest = (ExtensionManifestParser.parse(
            """
            {
              "id": "com.example.books",
              "name": "Example Books",
              "version": "1.0.0",
              "apiVersion": 1,
              "mediaTypes": ["ebook"],
              "hosts": ["example.com"],
              "capabilities": ["search"],
              "pagination": "page"
            }
            """.trimIndent(),
        ) as ExtensionManifestResult.Valid).manifest
        val script = """
            async function search(req) {
              log("Bearer $BEARER_VALUE Bearer $TORBOX_KEY c_token=$C_TOKEN_VALUE c_time=$C_TIME_VALUE " +
                "https://dl.test/requestdl?token=$REQUESTDL_TOKEN https://api.test/v1?api_key=$API_KEY_VALUE");
              return {done: true};
            }
        """.trimIndent()
        val runtime = QuickJsRuntime(transport = transport, logger = { logs += it })
        val context = JsExtensionContext(manifest, script, emptyMap(), ExtensionCookieJar())

        runtime.call(context, "search", emptyMap())

        assertEquals(1, logs.size)
        assertNoSentinel(logs, "extension bridge log")
    }


    // Backup scope note: SearchHistory has no producer in main (DAO/entity only, per Dev2) and
    // BackupExporter never reads it and BackupImporter never writes it, so it cannot enter a
    // backup. The sweep seeds one row via DAO only to pin that absence: exported metadata has
    // no searchHistory key and a re-imported database still has an empty history table.
    // FILES_ONLY carries no metadata (wantsMetadata=false in BackupExporter); METADATA_ONLY
    // and BOTH are the modes that carry metadata and are asserted here.

    @Test
    fun noSentinelInBackupZipEntriesMetadataOrReportInMetadataAndBothModes() = runBlocking {
        seedExportRows()
        val snapshot = settings.snapshot.first()

        for (mode in listOf(BackupMode.METADATA_ONLY, BackupMode.BOTH)) {
            val output = ByteArrayOutputStream()
            val report = BackupExporter(
                database = database,
                openDocument = { uri ->
                    if (uri == EXPORT_LOCAL_URI) ByteArrayInputStream(EXPORT_FILE_BYTES) else null
                },
                now = { SWEEP_NOW },
            ).export(output, mode, snapshot)

            val zipBytes = output.toByteArray()
            // Structural key proof: the fixture TorBox key is absent from the entire ZIP byte
            // stream (ISO-8859-1 decode, as in BackupExporterTest) in both metadata modes.
            val rawZip = String(zipBytes, Charsets.ISO_8859_1)
            for (sentinel in SENTINELS) {
                assertFalse("sentinel $sentinel in raw ZIP bytes ($mode)", rawZip.contains(sentinel))
            }
            val entries = unzipEntries(zipBytes)
            val expectedEntries = if (mode == BackupMode.BOTH) {
                listOf("metadata.json", "files/0001.epub")
            } else {
                listOf("metadata.json")
            }
            assertEquals(expectedEntries, entries.keys.toList())
            assertNoSentinel(entries.keys.toList(), "ZIP entry names ($mode)")
            val metadataText = entries.getValue("metadata.json").decodeToString()
            assertNoSentinel(listOf(metadataText), "backup metadata.json ($mode)")
            assertFalse(metadataText.contains("searchHistory"))
            entries["files/0001.epub"]?.let { fileBytes ->
                assertEquals(EXPORT_FILE_BYTES.decodeToString(), fileBytes.decodeToString())
                assertNoSentinel(listOf(fileBytes.decodeToString()), "backup file entry ($mode)")
            }
            assertNoSentinel(report.lines + report.skippedFileNames, "export report ($mode)")

            val metadata = JsonParser.parseString(metadataText).asJsonObject
            val exportedSource = metadata.getAsJsonArray("assetSources")[0].asJsonObject
            // Hash identifiers are public and survive export verbatim.
            assertEquals(SWEEP_MD5, exportedSource.get("hashValue").asString)
            assertEquals(SWEEP_MD5, metadata.getAsJsonArray("assets")[0].asJsonObject.get("canonicalHashValue").asString)
        }

        // FILES_ONLY carries no metadata; its generated entry names and report lines are clean.
        val filesOnlyOutput = ByteArrayOutputStream()
        val filesOnlyReport = BackupExporter(
            database = database,
            openDocument = { uri ->
                if (uri == EXPORT_LOCAL_URI) ByteArrayInputStream(EXPORT_FILE_BYTES) else null
            },
            now = { SWEEP_NOW },
        ).export(filesOnlyOutput, BackupMode.FILES_ONLY, snapshot)
        val filesOnlyEntries = unzipEntries(filesOnlyOutput.toByteArray())
        assertEquals(listOf("files/0001.epub"), filesOnlyEntries.keys.toList())
        assertNoSentinel(filesOnlyReport.lines + filesOnlyReport.skippedFileNames, "FILES_ONLY report")
    }

    @Test
    fun noSentinelInRowsReImportedFromExportedBackup() = runBlocking {
        seedExportRows()
        val output = ByteArrayOutputStream()
        BackupExporter(
            database = database,
            openDocument = { null },
            now = { SWEEP_NOW },
        ).export(output, BackupMode.METADATA_ONLY, settings.snapshot.first())

        val context: Context = ApplicationProvider.getApplicationContext()
        val importDb = Room.inMemoryDatabaseBuilder(context, LibroraDatabase::class.java).build()
        try {
            val report = backupImporterFor(importDb).import(output.toByteArray().inputStream())

            assertFalse(report.refused)
            assertNoSentinel(report.lines, "re-import report")
            val work = importDb.workDao().getAll().single()
            assertNoSentinel(
                listOf(
                    work.title, work.sortTitle, work.author, work.narrator, work.description,
                    work.coverUrl, work.language, work.publisher, work.metadataJson, work.metadataSource,
                ),
                "re-imported Work",
            )
            val asset = importDb.assetDao().getAll().single()
            assertNoSentinel(
                listOf(asset.localUri, asset.canonicalHashValue, asset.contentKey, asset.fileMd5),
                "re-imported Asset",
            )
            assertEquals(SWEEP_MD5, asset.canonicalHashValue)
            val source = importDb.assetSourceDao().getAll().single()
            assertNoSentinel(listOf(source.sourceRef, source.sourceUrl, source.hashValue), "re-imported AssetSource")
            assertEquals(SWEEP_MD5, source.hashValue)
            assertNoSentinel(importDb.tagDao().getAll().map { it.name }, "re-imported Tag")
            val state = importDb.sourceStateDao().getAll().single()
            assertNoSentinel(listOf(state.health, state.lastError, state.parserVersion), "re-imported SourceState")
            // SearchHistory is not part of a backup: the seeded source row stays out.
            assertEquals(1, database.searchHistoryDao().getAll().size)
            assertEquals(emptyList<SearchHistory>(), importDb.searchHistoryDao().getAll())
        } finally {
            importDb.close()
        }
    }

    @Test
    fun noSentinelInRowsImportedFromCraftedBackupOrItsReportLines() = runBlocking {
        val writer = FakeDocumentWriter()
        val report = backupImporterFor(database, writer).import(craftedBackupBytes().inputStream())

        assertFalse(report.refused)
        assertNoSentinel(report.lines, "crafted import report")
        assertNoSentinel(writer.requests.map { it.fileName }, "crafted import writer fileName")
        val work = database.workDao().getAll().single()
        assertNoSentinel(
            listOf(
                work.title, work.sortTitle, work.author, work.narrator, work.description,
                work.coverUrl, work.language, work.publisher, work.metadataJson, work.metadataSource,
            ),
            "crafted-import Work",
        )
        val asset = database.assetDao().getAll().single()
        assertNoSentinel(
            listOf(asset.localUri, asset.canonicalHashValue, asset.contentKey, asset.fileMd5, asset.fileSha256),
            "crafted-import Asset",
        )
        assertEquals(SWEEP_MD5, asset.canonicalHashValue)
        val source = database.assetSourceDao().getAll().single()
        assertNoSentinel(listOf(source.sourceRef, source.sourceUrl, source.hashValue), "crafted-import AssetSource")
        assertEquals(SWEEP_MD5, source.hashValue)
        assertNoSentinel(database.tagDao().getAll().map { it.name }, "crafted-import Tag")
        val state = database.sourceStateDao().getAll().single()
        assertNoSentinel(listOf(state.health, state.lastError, state.parserVersion), "crafted-import SourceState")
    }

    private suspend fun seedExportRows() {
        database.workDao().insert(
            Work(
                id = "work-sweep",
                title = "Dune Bearer $BEARER_VALUE mirror https://books.example.invalid/view?token=$GENERIC_TOKEN",
                createdAt = 1000L,
                updatedAt = 2000L,
                sortTitle = "Sort https://api.torbox.app/v1?api_key=$TORBOX_KEY",
                author = "Frank c_token=$C_TOKEN_VALUE c_time=$C_TIME_VALUE",
                narrator = "Narrator Bearer $BEARER_VALUE",
                description = "Get https://store-4f2.torbox.app/9b1c/requestdl?token=$REQUESTDL_TOKEN&file=book.epub",
                coverUrl = "https://store-4f2.torbox.app/9b1c/requestdl?token=$REQUESTDL_TOKEN&expires=1760000000&file=cover.jpg",
                language = "English https://books.example.invalid/lang?token=$GENERIC_TOKEN",
                year = 1965,
                publisher = "Ace Bearer $BEARER_VALUE",
                metadataJson = "{\"note\":\"Bearer $BEARER_VALUE https://books.example.invalid/b?token=$GENERIC_TOKEN\"}",
                metadataSource = "LIBGEN Bearer $BEARER_VALUE",
            ),
        )
        database.assetDao().insert(
            Asset(
                id = "asset-sweep",
                workId = "work-sweep",
                mediaType = MediaType.EBOOK,
                format = AssetFormat.EPUB,
                canonicalHashType = HashType.MD5,
                canonicalHashValue = SWEEP_MD5,
                contentKey = "EBOOK:MD5:$SWEEP_MD5",
                createdAt = 1100L,
                updatedAt = 2100L,
                fileMd5 = SWEEP_MD5,
                localUri = EXPORT_LOCAL_URI,
                localState = LocalState.READY,
            ),
        )
        database.assetSourceDao().insert(
            AssetSource(
                id = "source-sweep",
                assetId = "asset-sweep",
                sourceId = SourceId.LIBGEN,
                sourceRef = "c_token=$C_TOKEN_VALUE;c_time=$C_TIME_VALUE",
                hashType = HashType.MD5,
                firstSeenAt = 1100L,
                lastSeenAt = 2100L,
                sourceUrl = "https://books.example.invalid/book?api_key=$API_KEY_VALUE&page=2",
                hashValue = SWEEP_MD5,
                isPrimary = true,
            ),
        )
        database.tagDao().insert(
            Tag(id = "tag-sweep", name = "Fiction Bearer $BEARER_VALUE https://books.example.invalid/b?token=$GENERIC_TOKEN"),
        )
        database.tagDao().addToWork(WorkTag(workId = "work-sweep", tagId = "tag-sweep"))
        database.sourceStateDao().insert(
            SourceState(
                sourceId = SourceId.LIBGEN,
                enabled = true,
                health = "BROKEN Bearer $BEARER_VALUE",
                lastError = "failed https://store-4f2.torbox.app/9b1c/requestdl?token=$REQUESTDL_TOKEN",
                lastSuccess = 2100L,
                parserVersion = "v2 https://api.torbox.app/v1?api_key=$TORBOX_KEY",
            ),
        )
        database.searchHistoryDao().insert(
            SearchHistory(query = "Dune Bearer $BEARER_VALUE", lastUsedAt = SWEEP_NOW, filters = "token=$GENERIC_TOKEN"),
        )
    }

    private fun unzipEntries(bytes: ByteArray): LinkedHashMap<String, ByteArray> {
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

    private fun backupImporterFor(target: LibroraDatabase, writer: FakeDocumentWriter = FakeDocumentWriter()): BackupImporter {
        val prefs = object : DataStore<Preferences> {
            private val flow = MutableStateFlow(emptyPreferences())
            override val data: Flow<Preferences> = flow
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                val updated = transform(flow.value)
                flow.value = updated
                return updated
            }
        }
        val tempDir = temporaryFolder.newFolder()
        var counter = 0
        return BackupImporter(
            database = target,
            writer = writer,
            folder = object : StorageFolder {
                override suspend fun treeUri(): String? = "content://tree"
                override suspend fun remember(treeUri: String): Boolean = true
                override suspend fun isAccessible(): Boolean = true
            },
            settings = settings,
            extensionSettings = ExtensionSettingsRepository(prefs),
            tempFile = {
                counter += 1
                File(tempDir, "import-$counter.zip").also { it.createNewFile() }
            },
            filesImporter = object : BackupFileImporter {
                override suspend fun importStream(name: String, input: InputStream): ImportOutcome {
                    input.readBytes()
                    return ImportOutcome.Imported(name)
                }
            },
        )
    }

    private fun craftedBackupBytes(): ByteArray {
        val work = JsonObject()
        work.addProperty("id", "work-crafted")
        work.addProperty("title", "Dune Bearer $BEARER_VALUE https://books.example.invalid/view?token=$GENERIC_TOKEN")
        work.addProperty("createdAt", 1000L)
        work.addProperty("updatedAt", 2000L)
        work.addProperty("sortTitle", "Sort https://api.torbox.app/v1?api_key=$TORBOX_KEY")
        work.addProperty("author", "Frank c_token=$C_TOKEN_VALUE c_time=$C_TIME_VALUE")
        work.addProperty("narrator", "Narrator Bearer $BEARER_VALUE")
        work.addProperty("description", "Get https://store-4f2.torbox.app/9b1c/requestdl?token=$REQUESTDL_TOKEN&file=book.epub")
        work.addProperty("coverUrl", "https://store-4f2.torbox.app/9b1c/requestdl?token=$REQUESTDL_TOKEN&expires=1760000000&file=cover.jpg")
        work.addProperty("language", "English https://books.example.invalid/lang?token=$GENERIC_TOKEN")
        work.addProperty("year", 1965)
        work.addProperty("publisher", "Ace Bearer $BEARER_VALUE")
        work.addProperty("metadataJson", "{\"note\":\"Bearer $BEARER_VALUE https://books.example.invalid/b?token=$GENERIC_TOKEN\"}")
        work.addProperty("metadataSource", "LIBGEN Bearer $BEARER_VALUE")

        val asset = JsonObject()
        asset.addProperty("id", "asset-crafted")
        asset.addProperty("workId", "work-crafted")
        asset.addProperty("mediaType", "EBOOK")
        asset.addProperty("format", "EPUB")
        asset.addProperty("canonicalHashType", "MD5")
        asset.addProperty("canonicalHashValue", SWEEP_MD5)
        asset.addProperty("contentKey", "EBOOK:MD5:$SWEEP_MD5")
        asset.addProperty("createdAt", 1100L)
        asset.addProperty("updatedAt", 2100L)
        asset.addProperty("fileMd5", SWEEP_MD5)
        asset.addProperty("localUri", "content://library/crafted.epub?token=$GENERIC_TOKEN")
        asset.addProperty("localState", "READY")

        val source = JsonObject()
        source.addProperty("id", "source-crafted")
        source.addProperty("assetId", "asset-crafted")
        source.addProperty("sourceId", "LIBGEN")
        source.addProperty("sourceRef", "c_token=$C_TOKEN_VALUE;c_time=$C_TIME_VALUE")
        source.addProperty("hashType", "MD5")
        source.addProperty("firstSeenAt", 1100L)
        source.addProperty("lastSeenAt", 2100L)
        source.addProperty("sourceUrl", "https://books.example.invalid/book?api_key=$API_KEY_VALUE&page=2")
        source.addProperty("hashValue", SWEEP_MD5)
        source.addProperty("isPrimary", true)

        val tag = JsonObject()
        tag.addProperty("id", "tag-crafted")
        tag.addProperty("name", "Fiction Bearer $BEARER_VALUE https://books.example.invalid/b?token=$GENERIC_TOKEN")

        val workTag = JsonObject()
        workTag.addProperty("workId", "work-crafted")
        workTag.addProperty("tagId", "tag-crafted")

        val state = JsonObject()
        state.addProperty("sourceId", "LIBGEN")
        state.addProperty("enabled", true)
        state.addProperty("health", "BROKEN Bearer $BEARER_VALUE")
        state.addProperty("lastError", "failed https://store-4f2.torbox.app/9b1c/requestdl?token=$REQUESTDL_TOKEN")
        state.addProperty("lastSuccess", 2100L)
        state.addProperty("parserVersion", "v2 https://api.torbox.app/v1?api_key=$TORBOX_KEY")

        val file = JsonObject()
        file.addProperty("contentKey", "EBOOK:MD5:$SWEEP_MD5")
        file.addProperty("entry", "files/0001.epub")
        file.addProperty("fileName", "Bearer $BEARER_VALUE book.epub")

        val root = JsonObject()
        root.addProperty("formatVersion", 1)
        root.addProperty("exportedAt", SWEEP_NOW)
        root.addProperty("mode", BackupMode.BOTH.name)
        root.add("works", JsonArray().apply { add(work) })
        root.add("assets", JsonArray().apply { add(asset) })
        root.add("assetSources", JsonArray().apply { add(source) })
        root.add("tags", JsonArray().apply { add(tag) })
        root.add("workTags", JsonArray().apply { add(workTag) })
        root.add("sourceStates", JsonArray().apply { add(state) })
        root.add("settings", JsonObject())
        root.add("files", JsonArray().apply { add(file) })

        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("metadata.json"))
            zip.write(GsonBuilder().disableHtmlEscaping().serializeNulls().create().toJson(root).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("files/0001.epub"))
            zip.write(EXPORT_FILE_BYTES)
            zip.closeEntry()
        }
        return output.toByteArray()
    }

    private fun assertNoSentinel(fields: List<String?>, surface: String) {
        for (sentinel in SENTINELS) {
            for (field in fields) {
                assertFalse("sentinel leaked into $surface: $field", field.orEmpty().contains(sentinel))
            }
        }
    }
}
