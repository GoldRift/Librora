package com.goldrift.librora.domain.library

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.LibroraDatabase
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
import com.goldrift.librora.data.download.DownloadRefusal
import com.goldrift.librora.data.download.FakeDocumentWriter
import com.goldrift.librora.data.download.FakeDownloadTransport
import com.goldrift.librora.data.download.FileSystemDownloadFiles
import com.goldrift.librora.data.download.FreeSpaceProbe
import com.goldrift.librora.data.download.NetworkPolicy
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.sources.SourceCapability
import com.goldrift.librora.data.sources.SourceItem
import com.goldrift.librora.data.sources.SourceResolution
import com.goldrift.librora.data.sources.SourceResolutionTarget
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val ADD_NOW = 1_700_000_000_000L
private const val ADD_MD5 = "8982350c2a76a8a617d745b98200a544"
private const val ABB_HASH = "0123456789abcdef0123456789abcdef01234567"
private const val ABB_TITLE = "Live & Loud"

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AddToLibraryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var database: LibroraDatabase
    private lateinit var files: FileSystemDownloadFiles
    private lateinit var settings: LibroraSettings
    private lateinit var notifications: DownloadNotifications
    private lateinit var settingsScope: CoroutineScope
    private lateinit var torBoxServer: TorBoxServer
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
        notifications = DownloadNotifications(context, DownloadActionIntents { _, _ -> null })
        torBoxServer = TorBoxServer()
        val assets = AssetMergeRepository(database)

        addToLibrary = AddToLibrary(
            database = database,
            assets = assets,
            // WELIB is deliberately missing: an add from a source the registry does not hold is refused.
            registry = searchRegistry(
                FakeSearchAdapter(SourceId.LIBGEN) { SourceResult.Empty },
                FakeSearchAdapter(SourceId.ZLIBRARY) { SourceResult.Empty },
                FakeSearchAdapter(SourceId.ABB) { SourceResult.Empty },
            ),
            downloads = controller(),
            torbox = TorBoxJobManager(
                client = torBoxClient(torBoxServer, apiKey = null),
                database = database,
                assets = assets,
            ),
            now = { ADD_NOW },
        )
    }

    @After
    fun tearDown() {
        database.close()
        settingsScope.cancel()
        runBlocking { settingsScope.coroutineContext.job.join() }
    }

    @Test
    fun aFreshLibGenEbookWritesOneWorkOneAssetOnePrimarySourceAndQueuesAnHttpJob() = runBlocking {
        val outcome = addToLibrary.add(resultOf(md5Item(SourceId.LIBGEN, ADD_MD5)))

        val queued = outcome as AddOutcome.Queued
        assertEquals(DownloadKind.HTTP, queued.kind)

        val work = database.workDao().getAll().single()
        assertEquals("Dune", work.title)
        assertEquals("Frank Herbert", work.author)
        assertEquals("LIBGEN", work.metadataSource)
        assertEquals(ADD_NOW, work.createdAt)

        val asset = database.assetDao().getAll().single()
        assertEquals("EBOOK:MD5:$ADD_MD5", asset.contentKey)
        assertEquals(work.id, asset.workId)
        assertEquals(AssetFormat.EPUB, asset.format)

        val source = database.assetSourceDao().getByAssetId(asset.id).single()
        assertTrue(source.isPrimary)
        assertEquals(SourceId.LIBGEN, source.sourceId)

        val job = database.downloadJobDao().getAll().single()
        assertEquals(job.id, queued.jobId)
        assertEquals(DownloadKind.HTTP, job.kind)
        assertEquals(DownloadState.QUEUED, job.state)
    }

    @Test
    fun secretsInSourceItemFieldsAreRedactedBeforeTheyReachRoom() = runBlocking {
        val item = md5Item(SourceId.LIBGEN, ADD_MD5).copy(
            title = "Dune Bearer eyJSENTINELbearerTOKENvalue123",
            author = "Frank c_token=AD67SENTINELctokenVALUE; c_time=176SENTINELctime9999",
            description = "See https://books.example.invalid/view?token=generictokSENTINELvalue " +
                "and https://api.torbox.app/v1?api_key=tbx_SENTINELapiKEY1234567890",
            coverUrl = "https://store-4f2.torbox.app/9b1c/requestdl" +
                "?token=tbxpresignedSENTINEL98765&expires=1760000000&file=cover.jpg",
            language = "English https://books.example.invalid/lang?token=generictokSENTINELvalue",
            publisher = "Ace Bearer eyJSENTINELbearerTOKENvalue123",
            sourceRef = "c_token=AD67SENTINELctokenVALUE;c_time=176SENTINELctime9999",
            sourceUrl = "https://books.example.invalid/book?api_key=apikeySENTINELvalue&page=2",
        )

        addToLibrary.add(resultOf(item))

        val work = database.workDao().getAll().single()
        assertEquals("Dune Bearer [redacted]", work.title)
        assertEquals("Frank c_token=[redacted]; c_time=[redacted]", work.author)
        assertEquals(
            "See https://books.example.invalid/view?token=[redacted] " +
                "and https://api.torbox.app/v1?api_key=[redacted]",
            work.description,
        )
        assertEquals(
            "https://store-4f2.torbox.app/9b1c/requestdl" +
                "?token=[redacted]&expires=[redacted]&file=[redacted]",
            work.coverUrl,
        )
        assertEquals("English https://books.example.invalid/lang?token=[redacted]", work.language)
        assertEquals("Ace Bearer [redacted]", work.publisher)
        assertEquals("LIBGEN", work.metadataSource)

        val source = database.assetSourceDao().getAll().single()
        assertEquals("c_token=[redacted];c_time=[redacted]", source.sourceRef)
        assertEquals(
            "https://books.example.invalid/book?api_key=[redacted]&page=2",
            source.sourceUrl,
        )
        assertEquals(ADD_MD5, source.hashValue)
    }

    @Test
    fun aSecondResultWithTheSameHashMergesInsteadOfDuplicating() = runBlocking {
        addToLibrary.add(resultOf(md5Item(SourceId.LIBGEN, ADD_MD5)))

        val second = addToLibrary.add(
            resultOf(md5Item(SourceId.ZLIBRARY, ADD_MD5, sourceRef = "zlib-42")),
        )

        assertEquals(AddOutcome.Remote(refusal = DownloadRefusal.DUPLICATE_CONTENT_KEY), second)
        assertEquals(1, database.workDao().getAll().size)

        val asset = database.assetDao().getAll().single()
        val sources = database.assetSourceDao().getByAssetId(asset.id)
        assertEquals(2, sources.size)
        assertEquals(
            listOf(SourceId.LIBGEN),
            sources.filter { it.isPrimary }.map { it.sourceId },
        )
        assertEquals(
            setOf(SourceId.LIBGEN, SourceId.ZLIBRARY),
            sources.map { it.sourceId }.toSet(),
        )
        assertEquals(1, database.downloadJobDao().getAll().size)
    }

    @Test
    fun aRefusedAddWritesNothing() = runBlocking {
        val unavailable = addToLibrary.add(resultOf(md5Item(SourceId.WELIB, ADD_MD5)))
        val missingFormat = addToLibrary.add(
            resultOf(md5Item(SourceId.LIBGEN, ADD_MD5).copy(format = null)),
        )

        assertEquals(AddOutcome.Refused(AddRefusal.SOURCE_UNAVAILABLE), unavailable)
        assertEquals(AddOutcome.Refused(AddRefusal.MISSING_FORMAT), missingFormat)
        assertTrue(database.workDao().getAll().isEmpty())
        assertTrue(database.assetDao().getAll().isEmpty())
        assertTrue(database.downloadJobDao().getAll().isEmpty())
    }

    @Test
    fun anAudiobookWithoutATorBoxKeyStaysRemoteAndOffersTheMagnet() = runBlocking {
        val outcome = addToLibrary.add(resultOf(audiobook()))

        assertEquals(
            AddOutcome.Remote(magnet = "magnet:?xt=urn:btih:$ABB_HASH&dn=Live%20%26%20Loud"),
            outcome,
        )
        val asset = database.assetDao().getAll().single()
        assertEquals("AUDIOBOOK:BTIH:$ABB_HASH", asset.contentKey)
        assertEquals(LocalState.REMOTE, asset.localState)
        assertTrue(database.downloadJobDao().getAll().isEmpty())
        assertTrue(torBoxServer.requests.isEmpty())
    }

    @Test
    fun aSearchAudiobookFromATorrentSourceResolvesItsHashAndStaysRemoteWithoutAKey() = runBlocking {
        val add = addWithTorrentAdapter {
            SourceResult.Resolved(SourceResolution.Torrent(ABB_HASH, "magnet:?xt=urn:btih:$ABB_HASH"))
        }

        val outcome = add.add(resultOf(searchAudiobook()))

        assertEquals(
            AddOutcome.Remote(magnet = "magnet:?xt=urn:btih:$ABB_HASH&dn=Live%20%26%20Loud"),
            outcome,
        )
        val asset = database.assetDao().getAll().single()
        assertEquals("AUDIOBOOK:BTIH:$ABB_HASH", asset.contentKey)
        assertTrue(database.downloadJobDao().getAll().isEmpty())
    }

    @Test
    fun aSearchAudiobookWhoseTorrentDoesNotResolveWritesNothing() = runBlocking {
        val add = addWithTorrentAdapter { SourceResult.Refused("no hash on page") }

        assertEquals(
            AddOutcome.Refused(AddRefusal.UNRESOLVED_TORRENT),
            add.add(resultOf(searchAudiobook())),
        )
        assertTrue(database.workDao().getAll().isEmpty())
        assertTrue(database.assetDao().getAll().isEmpty())
        assertTrue(database.downloadJobDao().getAll().isEmpty())
    }

    private fun searchAudiobook(): SourceItem =
        audiobook().copy(hashType = HashType.NONE, hashValue = null)

    private fun addWithTorrentAdapter(
        torrentRespond: suspend (SourceResolutionTarget) -> SourceResult,
    ): AddToLibrary {
        val assets = AssetMergeRepository(database)
        return AddToLibrary(
            database = database,
            assets = assets,
            registry = searchRegistry(
                FakeSearchAdapter(
                    SourceId.ABB,
                    declaredCapabilities = setOf(
                        SourceCapability.SEARCH,
                        SourceCapability.DETAIL,
                        SourceCapability.TORRENT,
                    ),
                    torrentRespond = torrentRespond,
                ) { SourceResult.Empty },
            ),
            downloads = controller(),
            torbox = TorBoxJobManager(
                client = torBoxClient(torBoxServer, apiKey = null),
                database = database,
                assets = assets,
            ),
            now = { ADD_NOW },
        )
    }

    private fun audiobook(): SourceItem = SourceItem(
        sourceId = SourceId.ABB,
        sourceRef = "live-and-loud",
        sourceUrl = "https://audiobookbay.lu/abss/live-and-loud/",
        title = ABB_TITLE,
        author = "AC/DC",
        mediaType = MediaType.AUDIOBOOK,
        format = AssetFormat.M4B,
        hashType = HashType.BTIH,
        hashValue = ABB_HASH,
    )

    private fun resultOf(item: SourceItem): SearchResult = SearchResult(
        contentKey = item.contentKey,
        occurrences = listOf(SearchOccurrence(item, isPrimary = true)),
    )

    private fun controller(): DownloadController = DownloadController(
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
            now = { ADD_NOW },
        ),
        files = files,
        notifications = notifications,
        now = { ADD_NOW },
    )
}
