package com.goldrift.librora.domain.library

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.LibroraDatabase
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
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.torbox.TorBoxJobManager
import com.goldrift.librora.data.torbox.TorBoxServer
import com.goldrift.librora.data.torbox.torBoxClient
import com.goldrift.librora.domain.search.FakeSearchAdapter
import com.goldrift.librora.domain.search.SearchOccurrence
import com.goldrift.librora.domain.search.SearchResult
import com.goldrift.librora.domain.search.md5Item
import com.goldrift.librora.domain.search.searchRegistry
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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val SWEEP_NOW = 1_700_000_000_000L
private const val SWEEP_MD5 = "8982350c2a76a8a617d745b98200a544"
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
}
