package com.goldrift.librora.ui.library

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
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
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.download.DownloadActionIntents
import com.goldrift.librora.data.download.DownloadController
import com.goldrift.librora.data.download.FolderCandidate
import com.goldrift.librora.data.download.DownloadEngine
import com.goldrift.librora.data.download.DownloadLinkRefresher
import com.goldrift.librora.data.download.DownloadNotifications
import com.goldrift.librora.data.download.FakeDocumentWriter
import com.goldrift.librora.data.download.FakeDocuments
import com.goldrift.librora.data.download.FakeDownloadTransport
import com.goldrift.librora.data.download.FakeStorageFolder
import com.goldrift.librora.data.download.FileSystemDownloadFiles
import com.goldrift.librora.data.download.FreeSpaceProbe
import com.goldrift.librora.data.download.EmbeddedCover
import com.goldrift.librora.data.download.EmbeddedCoverExtractor
import com.goldrift.librora.data.download.LibraryFileActions
import com.goldrift.librora.data.download.NetworkPolicy
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.sources.SourceLabelProvider
import com.goldrift.librora.domain.library.DeleteFromLibrary
import com.goldrift.librora.domain.library.FolderClaim
import com.goldrift.librora.domain.library.ImportOutcome
import com.goldrift.librora.domain.library.LibraryImport
import com.goldrift.librora.domain.library.LibraryTags
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val VM_NOW = 1_700_000_000_000L
private const val BTIH_HASH = "0123456789abcdef0123456789abcdef01234567"
private const val READY_HASH = "fedcba9876543210fedcba9876543210fedcba98"

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LibraryViewModelTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var database: LibroraDatabase
    private lateinit var settings: LibroraSettings
    private lateinit var settingsScope: CoroutineScope
    private lateinit var controller: DownloadController
    private lateinit var documents: FakeDocuments
    private lateinit var folder: FakeStorageFolder
    private lateinit var actions: RecordingFileActions

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context: Context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, LibroraDatabase::class.java).build()
        val files = FileSystemDownloadFiles(temporaryFolder.newFolder("parts"))
        settingsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        settings = LibroraSettings(
            PreferenceDataStoreFactory.create(
                scope = settingsScope,
                produceFile = { File(temporaryFolder.root, "settings.preferences_pb") },
            ),
        )
        val notifications = DownloadNotifications(context, DownloadActionIntents { _, _ -> null })
        val writer = FakeDocumentWriter()
        controller = DownloadController(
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
                now = { VM_NOW },
            ),
            files = files,
            notifications = notifications,
            now = { VM_NOW },
        )
        documents = FakeDocuments()
        folder = FakeStorageFolder()
        actions = RecordingFileActions()
    }

    @After
    fun tearDown() {
        database.close()
        settingsScope.cancel()
        runBlocking { settingsScope.coroutineContext.job.join() }
        Dispatchers.resetMain()
    }

    @Test
    fun sortMediaTagAndTextChangesReshapeRows() = runBlocking {
        seedWork("w-dune", "Dune", author = "Frank Herbert", year = 1965, createdAt = 100L)
        seedAsset("a-dune", "w-dune", MediaType.EBOOK)
        seedWork("w-left", "The Left Hand of Darkness", author = "Ursula Le Guin", year = 1969, createdAt = 300L)
        seedAsset("a-left", "w-left", MediaType.AUDIOBOOK, format = AssetFormat.M4B)
        seedWork("w-neuro", "Neuromancer", author = "William Gibson", year = 1984, createdAt = 200L)
        seedAsset("a-neuro", "w-neuro", MediaType.EBOOK)
        database.tagDao().insert(Tag("t-sci", "Sci-Fi"))
        database.tagDao().addToWork(WorkTag("w-dune", "t-sci"))

        val vm = viewModel()
        assertEquals(
            listOf("Dune", "Neuromancer", "The Left Hand of Darkness"),
            withTimeout(5_000) { vm.state.first { it.rows.size == 3 } }.rows.map { it.title },
        )

        vm.onSortChange(LibrarySort.YEAR)
        assertEquals(
            listOf("Dune", "The Left Hand of Darkness", "Neuromancer"),
            withTimeout(5_000) { vm.state.first { it.rows.firstOrNull()?.title == "Dune" && it.sort == LibrarySort.YEAR } }
                .rows.map { it.title },
        )

        vm.onSortChange(LibrarySort.RECENT)
        assertEquals(
            listOf("The Left Hand of Darkness", "Neuromancer", "Dune"),
            withTimeout(5_000) { vm.state.first { it.sort == LibrarySort.RECENT && it.rows.size == 3 } }
                .rows.map { it.title },
        )

        vm.onSortChange(LibrarySort.TITLE)
        vm.onMediaTypeChange(MediaType.AUDIOBOOK)
        assertEquals(
            listOf("The Left Hand of Darkness"),
            withTimeout(5_000) { vm.state.first { it.mediaType == MediaType.AUDIOBOOK } }.rows.map { it.title },
        )

        vm.onMediaTypeChange(null)
        vm.onTagChange("t-sci")
        assertEquals(
            listOf("Dune"),
            withTimeout(5_000) { vm.state.first { it.tagId == "t-sci" } }.rows.map { it.title },
        )

        vm.onTagChange(null)
        vm.onQueryChange("gibson")
        assertEquals(
            listOf("Neuromancer"),
            withTimeout(5_000) { vm.state.first { it.query == "gibson" } }.rows.map { it.title },
        )
    }

    @Test
    fun unknownTagIdAndBlankQueryBehaveAsNoFilter() = runBlocking {
        seedWork("w-dune", "Dune", author = "Frank Herbert", createdAt = 100L)
        seedAsset("a-dune", "w-dune", MediaType.EBOOK)
        seedWork("w-neuro", "Neuromancer", author = "William Gibson", createdAt = 200L)
        seedAsset("a-neuro", "w-neuro", MediaType.EBOOK)

        val vm = viewModel()
        val all = listOf("Dune", "Neuromancer")
        withTimeout(5_000) { vm.state.first { it.rows.size == 2 } }

        vm.onTagChange("tag-does-not-exist")
        assertEquals(
            all,
            withTimeout(5_000) { vm.state.first { it.tagId == "tag-does-not-exist" && it.rows.size == 2 } }
                .rows.map { it.title },
        )

        vm.onTagChange(null)
        vm.onQueryChange("   ")
        assertEquals(
            all,
            withTimeout(5_000) { vm.state.first { it.query == "   " && it.rows.size == 2 } }.rows.map { it.title },
        )
    }

    @Test
    fun addTagByNameFromDetailCreatesAssignsDeduplicatesAndRemoveClearsChipAndFilterList() = runBlocking {
        seedWork("w-dune", "Dune", createdAt = 100L)
        seedAsset("a-dune", "w-dune", MediaType.EBOOK)

        val vm = viewModel()
        vm.setWork("w-dune")
        withTimeout(5_000) { vm.detail.first { it.readyDetail()?.workId == "w-dune" } }

        vm.addTagByName("w-dune", "  Fiction ")
        val tagged = withTimeout(5_000) {
            vm.detail.first { it.readyDetail()?.tags?.map { tag -> tag.name } == listOf("Fiction") }
        }.readyDetail()!!
        assertEquals(listOf("Fiction"), tagged.tags.map { it.name })
        val tagId = tagged.tags.single().id

        vm.addTagByName("w-dune", "fiction")
        withTimeout(5_000) { vm.state.first { it.availableTags.map { tag -> tag.name } == listOf("Fiction") } }
        assertEquals(1, database.tagDao().getAllWorkTags().count { it.workId == "w-dune" })

        vm.removeTag("w-dune", tagId)
        withTimeout(5_000) {
            vm.detail.first { it.readyDetail()?.workId == "w-dune" && it.readyDetail()!!.tags.isEmpty() } 
        }
        val after = withTimeout(5_000) { vm.state.first { it.availableTags.isEmpty() && it.rows.size == 1 } }
        assertEquals(emptyList<String>(), after.availableTags.map { it.name })
        assertEquals(emptyList<String>(), after.rows.single().tagNames)
        assertEquals(1, database.tagDao().getAll().size)
    }

    @Test
    fun openOnMissingDocumentReportsFileNotFoundAndNeverCallsFileActions() = runBlocking {
        seedWork("w-dune", "Dune", createdAt = 100L)
        seedAsset(
            "a-dune", "w-dune", MediaType.EBOOK,
            localState = LocalState.READY, localUri = "content://library/dune.epub",
        )

        val vm = viewModel()
        withTimeout(5_000) { vm.state.first { it.rows.size == 1 } }

        vm.openAsset("a-dune")
        val state = withTimeout(5_000) { vm.state.first { it.message == LibraryMessage.FILE_NOT_FOUND } }

        assertEquals(LibraryMessage.FILE_NOT_FOUND, state.message)
        assertEquals(0, actions.openCalls)
        assertEquals(0, actions.shareCalls)
    }

    @Test
    fun fileActionReturningFalseReportsNoAppAndLeavesRowsUnchanged() = runBlocking {
        seedWork("w-dune", "Dune", createdAt = 100L)
        seedAsset(
            "a-dune", "w-dune", MediaType.EBOOK,
            localState = LocalState.READY, localUri = "content://library/dune.epub",
        )
        documents.keep("content://library/dune.epub")
        actions.openResult = false

        val vm = viewModel()
        val before = withTimeout(5_000) { vm.state.first { it.rows.size == 1 } }.rows

        vm.openAsset("a-dune")
        val state = withTimeout(5_000) { vm.state.first { it.message == LibraryMessage.NO_APP_CAN_OPEN } }

        assertEquals(LibraryMessage.NO_APP_CAN_OPEN, state.message)
        assertEquals(1, actions.openCalls)
        assertEquals(before, state.rows)
    }

    @Test
    fun remoteBtihDetailOffersExactCopyMagnetAndReadyAssetOffersNone() = runBlocking {
        seedWork("w-dune", "Dune Messiah", createdAt = 100L)
        seedAsset(
            "a-remote", "w-dune", MediaType.AUDIOBOOK, format = AssetFormat.M4B,
            hashType = HashType.BTIH, hashValue = BTIH_HASH,
            localState = LocalState.REMOTE,
        )
        seedAsset(
            "a-ready", "w-dune", MediaType.EBOOK,
            hashType = HashType.BTIH, hashValue = READY_HASH,
            localState = LocalState.READY, localUri = "content://library/dune.epub",
        )
        database.assetSourceDao().insert(
            AssetSource(
                id = "src-remote", assetId = "a-remote", sourceId = SourceId.ABB,
                sourceRef = "abb-ref", hashType = HashType.BTIH,
                firstSeenAt = VM_NOW, lastSeenAt = VM_NOW, isPrimary = true,
            ),
        )
        database.downloadJobDao().insert(
            DownloadJob(
                id = "job-remote", assetId = "a-remote", kind = DownloadKind.TORBOX,
                createdAt = VM_NOW, updatedAt = VM_NOW, state = DownloadState.FAILED,
            ),
        )

        val vm = viewModel()
        vm.setWork("w-dune")
        val detail = withTimeout(5_000) { vm.detail.first { it.readyDetail()?.workId == "w-dune" } }.readyDetail()!!

        val remote = detail.assets.single { it.assetId == "a-remote" }
        assertEquals(
            "magnet:?xt=urn:btih:$BTIH_HASH&dn=Dune%20Messiah",
            remote.magnetUri,
        )
        assertEquals(listOf("ABB"), remote.sourceLabels)
        assertTrue(remote.showInDownloads)
        assertFalse(remote.canOpenShare)

        val ready = detail.assets.single { it.assetId == "a-ready" }
        assertNull(ready.magnetUri)
        assertFalse(ready.showInDownloads)
    }

    @Test
    fun detailSourceLabelsUseManifestNameAndFallBackToIdValue() = runBlocking {
        seedWork("w-labels", "Dune", createdAt = 100L)
        seedAsset(
            "a-labels", "w-labels", MediaType.EBOOK,
            hashType = HashType.MD5, hashValue = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            localState = LocalState.REMOTE,
        )
        database.assetSourceDao().insert(
            AssetSource(
                id = "src-abb", assetId = "a-labels", sourceId = SourceId.ABB,
                sourceRef = "abb-ref", hashType = HashType.MD5, hashValue = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                firstSeenAt = VM_NOW, lastSeenAt = VM_NOW, isPrimary = true,
            ),
        )
        database.assetSourceDao().insert(
            AssetSource(
                id = "src-libgen", assetId = "a-labels", sourceId = SourceId.LIBGEN,
                sourceRef = "libgen-ref", hashType = HashType.MD5, hashValue = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                firstSeenAt = VM_NOW + 1, lastSeenAt = VM_NOW + 1, isPrimary = false,
            ),
        )

        val vm = viewModel(labelProvider = SourceLabelProvider { id -> if (id == SourceId.ABB) "AudiobookBay" else null })
        vm.setWork("w-labels")
        val detail = withTimeout(5_000) { vm.detail.first { it.readyDetail()?.workId == "w-labels" } }.readyDetail()!!

        assertEquals(listOf("AudiobookBay", "LIBGEN"), detail.assets.single().sourceLabels)
    }

    @Test
    fun deleteAssetLeavesOtherAssetAndDeletingLastOrWorkLandsDetailUnavailable() = runBlocking {
        seedWork("w-dune", "Dune", createdAt = 100L)
        seedAsset("a-one", "w-dune", MediaType.EBOOK, hashValue = "aaaa", localState = LocalState.READY, localUri = "content://library/one.epub")
        seedAsset("a-two", "w-dune", MediaType.AUDIOBOOK, format = AssetFormat.M4B, hashValue = "bbbb", localState = LocalState.READY, localUri = "content://library/two.m4b")

        val vm = viewModel()
        vm.setWork("w-dune")
        withTimeout(5_000) { vm.detail.first { it.readyDetail()?.assets?.size == 2 } }

        vm.deleteAsset("a-one")
        val remaining = withTimeout(5_000) { vm.detail.first { it.readyDetail()?.assets?.map { a -> a.assetId } == listOf("a-two") } }.readyDetail()!!
        assertEquals(listOf("a-two"), remaining.assets.map { it.assetId })
        assertEquals(
            listOf("a-two"),
            withTimeout(5_000) { vm.state.first { it.rows.singleOrNull()?.assets?.size == 1 } }
                .rows.single().assets.map { it.assetId },
        )

        vm.deleteAsset("a-two")
        assertEquals(LibraryDetailUiState.Unavailable("w-dune"), withTimeout(5_000) { vm.detail.first { it is LibraryDetailUiState.Unavailable } })
        assertEquals(
            emptyList<String>(),
            withTimeout(5_000) { vm.state.first { it.rows.isEmpty() } }.rows.map { it.title },
        )

        seedWork("w-neuro", "Neuromancer", createdAt = 200L)
        seedAsset("a-neuro", "w-neuro", MediaType.EBOOK, hashValue = "cccc")
        vm.setWork("w-neuro")
        withTimeout(5_000) { vm.detail.first { it.readyDetail()?.workId == "w-neuro" } }
        vm.deleteWork("w-neuro")
        assertEquals(LibraryDetailUiState.Unavailable("w-neuro"), withTimeout(5_000) { vm.detail.first { it is LibraryDetailUiState.Unavailable } })
        assertEquals(
            emptyList<String>(),
            withTimeout(5_000) { vm.state.first { it.rows.isEmpty() } }.rows.map { it.title },
        )
    }

    @Test
    fun folderPickGrantedMakesAccessibleInState() = runBlocking {
        folder = FakeStorageFolder(tree = null, accessible = false)
        seedWork("w-dune", "Dune", createdAt = 100L)
        seedAsset("a-dune", "w-dune", MediaType.EBOOK)

        val vm = viewModel()
        val before = withTimeout(5_000) { vm.state.first { it.rows.size == 1 } }
        assertFalse(before.folderAccessible)

        vm.onFolderPicked("content://tree/granted")
        val after = withTimeout(5_000) { vm.state.first { it.folderAccessible } }
        assertTrue(after.folderAccessible)
        assertNull(after.folderMessage)
    }

    @Test
    fun folderPickRefusedReportsRefusedAndStoresNothing() = runBlocking {
        folder = FakeStorageFolder(tree = null, accessible = false, rememberSucceeds = false)
        seedWork("w-dune", "Dune", createdAt = 100L)
        seedAsset("a-dune", "w-dune", MediaType.EBOOK)

        val vm = viewModel()
        val before = withTimeout(5_000) { vm.state.first { it.rows.size == 1 } }
        assertFalse(before.folderAccessible)

        vm.onFolderPicked("content://tree/refused")
        val after = withTimeout(5_000) { vm.state.first { it.folderMessage == LibraryFolderMessage.REFUSED } }

        assertEquals(LibraryFolderMessage.REFUSED, after.folderMessage)
        assertFalse(after.folderAccessible)
        assertNull(folder.treeUri())
        assertEquals(before.rows, after.rows)
    }

    @Test
    fun detailStartsLoadingSwitchingWorkNeverExposesPreviousAndUnknownIsUnavailableForThatId() = runBlocking {
        seedWork("w-a", "Alpha", createdAt = 100L)
        seedAsset("a-a", "w-a", MediaType.EBOOK)
        seedWork("w-b", "Beta", createdAt = 200L)
        seedAsset("a-b", "w-b", MediaType.EBOOK)

        val vm = viewModel()
        // Before any data for a selected work has loaded, state must be Loading, not unavailable.
        assertEquals(LibraryDetailUiState.Loading, vm.detail.value)
        assertNull(LibraryDetailUiState.Loading.detailForWork("w-a"))
        assertFalse(LibraryDetailUiState.Loading.isUnavailableForWork("w-a"))

        vm.setWork("w-a")
        val detailA = (withTimeout(5_000) { vm.detail.first { it.readyDetail()?.workId == "w-a" } }
            as LibraryDetailUiState.Ready).detail
        // The route-workId filter must refuse A's detail under B's route.
        assertEquals(detailA, detailA.let { LibraryDetailUiState.Ready(it).detailForWork("w-a") })
        assertNull(LibraryDetailUiState.Ready(detailA).detailForWork("w-b"))
        assertFalse(LibraryDetailUiState.Unavailable("w-a").isUnavailableForWork("w-b"))

        vm.setWork("w-b")
        val detailB = withTimeout(5_000) { vm.detail.first { it.readyDetail()?.workId == "w-b" } }
        assertEquals("w-b", detailB.readyDetail()?.workId)
        assertEquals("Beta", detailB.readyDetail()?.title)

        vm.setWork("w-missing")
        assertEquals(
            LibraryDetailUiState.Unavailable("w-missing"),
            withTimeout(5_000) { vm.detail.first { it is LibraryDetailUiState.Unavailable } },
        )
    }

    @Test
    fun workDetailExposesSourceCoverUrlWithNoLocalCover() = runBlocking {
        val url = "https://example.invalid/covers/dune.jpg"
        seedWork("w-dune", "Dune", createdAt = 100L, coverUrl = url)
        seedAsset("a-dune", "w-dune", MediaType.EBOOK)

        val vm = viewModel()
        vm.setWork("w-dune")
        val detail = withTimeout(5_000) { vm.detail.first { it.readyDetail()?.workId == "w-dune" } }.readyDetail()!!

        assertEquals(url, detail.coverUrl)
        assertNull(detail.embeddedCover)
    }

    @Test
    fun importedWorkWithoutCoverOrReadyFileShowsNoCover() = runBlocking {
        seedWork("w-dune", "Dune", createdAt = 100L, coverUrl = null)
        seedAsset("a-dune", "w-dune", MediaType.EBOOK)

        val vm = viewModel()
        vm.setWork("w-dune")
        val detail = withTimeout(5_000) { vm.detail.first { it.readyDetail()?.workId == "w-dune" } }.readyDetail()!!

        assertNull(detail.coverUrl)
        assertNull(detail.embeddedCover)
    }

    @Test
    fun importReportListsThreeFilesInPickOrderAndClearsOnDismiss() = runBlocking {
        val fake = FakeLibraryImport(
            mapOf(
                "content://pick/a" to ImportOutcome.Imported("Dune.epub"),
                "content://pick/b" to ImportOutcome.AlreadyHeld("Neuromancer.epub"),
                "content://pick/c" to ImportOutcome.Refused("notes.zip", "Unsupported file type: .zip"),
            ),
        )
        val vm = viewModel(fakeImport = fake)

        vm.importUris(
            listOf(
                Uri.parse("content://pick/a"),
                Uri.parse("content://pick/b"),
                Uri.parse("content://pick/c"),
            ),
        )

        val report = withTimeout(5_000) {
            vm.state.first { it.importState is LibraryImportState.Report }
        }.importState as LibraryImportState.Report
        assertEquals(
            listOf(
                "Dune.epub: Imported",
                "Neuromancer.epub: Already in library",
                "notes.zip: Unsupported file type: .zip",
            ),
            report.lines,
        )
        assertEquals(
            listOf("content://pick/a", "content://pick/b", "content://pick/c"),
            fake.calls,
        )

        vm.dismissImportReport()
        assertNull(withTimeout(5_000) { vm.state.first { it.importState == null } }.importState)
    }

    @Test
    fun importShowsImportingProgressBeforeReport() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val fake = FakeLibraryImport(
            mapOf(
                "content://pick/a" to ImportOutcome.Imported("Dune.epub"),
                "content://pick/b" to ImportOutcome.Linked("Neuromancer.epub"),
            ),
            gate = gate,
        )
        val vm = viewModel(fakeImport = fake)

        vm.importUris(listOf(Uri.parse("content://pick/a"), Uri.parse("content://pick/b")))

        val importing = withTimeout(5_000) {
            vm.state.first { it.importState is LibraryImportState.Importing }
        }.importState as LibraryImportState.Importing
        assertEquals(1, importing.current)
        assertEquals(2, importing.total)
        assertEquals("", importing.currentFileName)

        gate.complete(Unit)
        val report = withTimeout(5_000) {
            vm.state.first { it.importState is LibraryImportState.Report }
        }.importState as LibraryImportState.Report
        assertEquals(
            listOf("Dune.epub: Imported", "Neuromancer.epub: Linked"),
            report.lines,
        )
    }

    @Test
    fun zeroFolderCandidatesKeepCountAtZero() = runBlocking {
        seedWork("w-dune", "Dune", createdAt = 100L)
        seedAsset("a-dune", "w-dune", MediaType.EBOOK)

        val vm = viewModel(fakeFolderClaim = FakeFolderClaim(emptyList(), emptyMap()))
        val state = withTimeout(5_000) { vm.state.first { it.rows.size == 1 } }
        assertTrue(state.folderAccessible)
        assertEquals(0, state.folderCandidateCount)
    }

    @Test
    fun folderImportClaimsInNameOrderWithProgressAndReportThenCountDrops() = runBlocking {
        val candidateA = FolderCandidate("content://folder/a", "a.epub", 10L)
        val candidateB = FolderCandidate("content://folder/b", "b.epub", 20L)
        val gateA = CompletableDeferred<Unit>()
        val gateB = CompletableDeferred<Unit>()
        val fake = FakeFolderClaim(
            candidates = listOf(candidateB, candidateA),
            outcomesByUri = mapOf(
                candidateA.uri to ImportOutcome.Imported("a.epub"),
                candidateB.uri to ImportOutcome.Imported("b.epub"),
            ),
            gatesByUri = mapOf(candidateA.uri to gateA, candidateB.uri to gateB),
        )
        val vm = viewModel(fakeFolderClaim = fake)
        assertEquals(
            2,
            withTimeout(5_000) { vm.state.first { it.folderCandidateCount == 2 } }.folderCandidateCount,
        )

        vm.importFromFolder()

        val first = withTimeout(5_000) {
            vm.state.first {
                (it.importState as? LibraryImportState.Importing)?.currentFileName == "a.epub"
            }
        }.importState as LibraryImportState.Importing
        assertEquals(1, first.current)
        assertEquals(2, first.total)
        assertEquals("a.epub", first.currentFileName)

        gateA.complete(Unit)
        val second = withTimeout(5_000) {
            vm.state.first {
                (it.importState as? LibraryImportState.Importing)?.currentFileName == "b.epub"
            }
        }.importState as LibraryImportState.Importing
        assertEquals(2, second.current)
        assertEquals(2, second.total)
        assertEquals("b.epub", second.currentFileName)

        gateB.complete(Unit)
        val report = withTimeout(5_000) {
            vm.state.first { it.importState is LibraryImportState.Report }
        }.importState as LibraryImportState.Report
        assertEquals(listOf("a.epub: Imported", "b.epub: Imported"), report.lines)
        assertEquals(listOf(candidateA.uri, candidateB.uri), fake.claimed)
        assertEquals(
            0,
            withTimeout(5_000) { vm.state.first { it.folderCandidateCount == 0 } }.folderCandidateCount,
        )
    }

    @Test
    fun folderImportRefusedCandidateStaysListed() = runBlocking {
        val candidateA = FolderCandidate("content://folder/a", "a.epub", 10L)
        val candidateB = FolderCandidate("content://folder/b", "b.epub", 20L)
        val fake = FakeFolderClaim(
            candidates = listOf(candidateA, candidateB),
            outcomesByUri = mapOf(
                candidateA.uri to ImportOutcome.Imported("a.epub"),
                candidateB.uri to ImportOutcome.Refused(
                    "b.epub",
                    "The file name hash does not match the file contents.",
                ),
            ),
        )
        val vm = viewModel(fakeFolderClaim = fake)
        withTimeout(5_000) { vm.state.first { it.folderCandidateCount == 2 } }

        vm.importFromFolder()

        val report = withTimeout(5_000) {
            vm.state.first { it.importState is LibraryImportState.Report }
        }.importState as LibraryImportState.Report
        assertEquals(
            listOf(
                "a.epub: Imported",
                "b.epub: The file name hash does not match the file contents.",
            ),
            report.lines,
        )
        assertEquals(
            1,
            withTimeout(5_000) { vm.state.first { it.folderCandidateCount == 1 } }.folderCandidateCount,
        )
    }

    @Test
    fun grayscaleSettingReachesLibraryState() = runBlocking {
        val vm = viewModel()
        assertTrue(withTimeout(5_000) { vm.state.first { it.einkGrayscaleCovers } }.einkGrayscaleCovers)

        settings.setEinkGrayscaleCovers(false)
        assertFalse(withTimeout(5_000) { vm.state.first { !it.einkGrayscaleCovers } }.einkGrayscaleCovers)
    }

    @Test
    fun rowCoverIsExtractedFromReadyEpubWhenWorkHasNoCoverUrl() = runBlocking {
        seedWork("w-dune", "Dune", createdAt = 100L)
        seedAsset(
            "a-dune", "w-dune", MediaType.EBOOK,
            localState = LocalState.READY, localUri = "content://library/dune.epub",
        )
        val cover = EmbeddedCover(byteArrayOf(0xff.toByte(), 0xd8.toByte()), "jpg", "image/jpeg")
        val extractor = FakeEmbeddedCoverExtractor(mapOf("content://library/dune.epub" to cover))

        val vm = viewModel(embeddedCovers = extractor)
        vm.ensureCover("w-dune")

        val row = withTimeout(5_000) {
            vm.state.first { it.rows.singleOrNull()?.embeddedCover == cover }
        }.rows.single()
        assertEquals(cover, row.embeddedCover)
        assertEquals(
            listOf("content://library/dune.epub" to AssetFormat.EPUB),
            extractor.calls,
        )

        vm.ensureCover("w-dune")
        delay(200)
        assertEquals(1, extractor.calls.size)
    }

    @Test
    fun detailExtractsEmbeddedCoverFromReadyAudiobook() = runBlocking {
        seedWork("w-dune", "Dune", createdAt = 100L)
        seedAsset(
            "a-dune", "w-dune", MediaType.AUDIOBOOK, format = AssetFormat.M4B,
            localState = LocalState.READY, localUri = "content://library/dune.m4b",
        )
        val cover = EmbeddedCover(byteArrayOf(0x89.toByte(), 0x50), "png", "image/png")
        val extractor = FakeEmbeddedCoverExtractor(mapOf("content://library/dune.m4b" to cover))

        val vm = viewModel(embeddedCovers = extractor)
        vm.setWork("w-dune")

        val detail = withTimeout(5_000) {
            vm.detail.first { it.readyDetail()?.embeddedCover == cover }
        }.readyDetail()!!
        assertEquals(cover, detail.embeddedCover)
        assertEquals(
            listOf("content://library/dune.m4b" to AssetFormat.M4B),
            extractor.calls,
        )
    }

    @Test
    fun sourceCoverUrlIsKeptOnDetailWhileReadyFileCoverIsExtractedLive() = runBlocking {
        val url = "https://example.com/dune.jpg"
        seedWork("w-dune", "Dune", createdAt = 100L, coverUrl = url)
        seedAsset(
            "a-dune", "w-dune", MediaType.EBOOK,
            localState = LocalState.READY, localUri = "content://library/dune.epub",
        )
        val cover = EmbeddedCover(byteArrayOf(0xff.toByte(), 0xd8.toByte()), "jpg", "image/jpeg")
        val extractor = FakeEmbeddedCoverExtractor(mapOf("content://library/dune.epub" to cover))

        val vm = viewModel(embeddedCovers = extractor)
        vm.ensureCover("w-dune")

        val row = withTimeout(5_000) {
            vm.state.first { it.rows.singleOrNull()?.embeddedCover == cover }
        }.rows.single()
        assertEquals(url, row.coverUrl)
        assertEquals(cover, row.embeddedCover)

        vm.setWork("w-dune")
        val detail = withTimeout(5_000) { vm.detail.first { it.readyDetail()?.workId == "w-dune" } }.readyDetail()!!
        assertEquals(url, detail.coverUrl)
        assertEquals(cover, detail.embeddedCover)
        assertEquals(1, extractor.calls.size)
    }

    @Test
    fun noCoverAnywhereLeavesRowOnBadgeAfterOneExtractionAttempt() = runBlocking {
        seedWork("w-dune", "Dune", createdAt = 100L)
        seedAsset(
            "a-dune", "w-dune", MediaType.EBOOK,
            localState = LocalState.READY, localUri = "content://library/dune.epub",
        )
        val extractor = FakeEmbeddedCoverExtractor()

        val vm = viewModel(embeddedCovers = extractor)
        vm.ensureCover("w-dune")

        withTimeout(5_000) { while (extractor.calls.isEmpty()) delay(10) }
        val row = vm.state.first { it.rows.size == 1 }.rows.single()
        assertNull(row.embeddedCover)
    }
    private fun LibraryDetailUiState.readyDetail(): LibraryWorkDetail? =
        (this as? LibraryDetailUiState.Ready)?.detail

    private fun viewModel(
        fakeImport: LibraryImport = FakeLibraryImport(emptyMap()),
        fakeFolderClaim: FolderClaim = FakeFolderClaim(emptyList(), emptyMap()),
        labelProvider: SourceLabelProvider = SourceLabelProvider { null },
        embeddedCovers: EmbeddedCoverExtractor = FakeEmbeddedCoverExtractor(),
    ): LibraryViewModel {
        val writer = FakeDocumentWriter()
        return LibraryViewModel(
            database = database,
            controller = controller,
            folder = folder,
            tags = LibraryTags(database),
            delete = DeleteFromLibrary(database = database, downloads = controller, documents = writer),
            fileActions = actions,
            documents = documents,
            embeddedCovers = embeddedCovers,
            importer = fakeImport,
            folderClaim = fakeFolderClaim,
            labelProvider = labelProvider,
            settings = settings,
        )
    }

    private suspend fun seedWork(
        id: String,
        title: String,
        author: String? = null,
        year: Int? = null,
        createdAt: Long,
        coverUrl: String? = null,
    ) {
        database.workDao().insert(
            Work(
                id = id, title = title, author = author, year = year,
                createdAt = createdAt, updatedAt = createdAt, coverUrl = coverUrl,
            ),
        )
    }

    private suspend fun seedAsset(
        id: String,
        workId: String,
        mediaType: MediaType,
        format: AssetFormat = AssetFormat.EPUB,
        hashType: HashType = HashType.MD5,
        hashValue: String = "hash-$id",
        localState: LocalState = LocalState.REMOTE,
        localUri: String? = null,
    ) {
        database.assetDao().insert(
            Asset(
                id = id,
                workId = workId,
                mediaType = mediaType,
                format = format,
                canonicalHashType = hashType,
                canonicalHashValue = hashValue,
                contentKey = "${mediaType.name}:${hashType.name}:$hashValue",
                createdAt = VM_NOW,
                updatedAt = VM_NOW,
                localUri = localUri,
                localState = localState,
            ),
        )
    }


    private class FakeEmbeddedCoverExtractor(
        private val coversByUri: Map<String, EmbeddedCover> = emptyMap(),
    ) : EmbeddedCoverExtractor {
        val calls = mutableListOf<Pair<String, AssetFormat>>()

        override suspend fun extract(uri: String, format: AssetFormat): EmbeddedCover? {
            calls += uri to format
            return coversByUri[uri]
        }
    }

    private class FakeLibraryImport(
        private val outcomesByUri: Map<String, ImportOutcome>,
        private val gate: CompletableDeferred<Unit>? = null,
    ) : LibraryImport {
        val calls = mutableListOf<String>()

        override suspend fun import(uri: Uri): ImportOutcome {
            calls += uri.toString()
            gate?.await()
            return outcomesByUri.getValue(uri.toString())
        }
    }

    private class FakeFolderClaim(
        candidates: List<FolderCandidate>,
        private val outcomesByUri: Map<String, ImportOutcome>,
        private val gatesByUri: Map<String, CompletableDeferred<Unit>> = emptyMap(),
    ) : FolderClaim {
        private val claimable = candidates.toMutableList()
        val claimed = mutableListOf<String>()

        override suspend fun claimableCandidates(): List<FolderCandidate> =
            claimable.sortedBy { it.displayName }

        override suspend fun claim(candidate: FolderCandidate): ImportOutcome {
            claimed += candidate.uri
            gatesByUri[candidate.uri]?.await()
            val outcome = outcomesByUri.getValue(candidate.uri)
            if (outcome is ImportOutcome.Imported || outcome is ImportOutcome.Linked) {
                claimable.remove(candidate)
            }
            return outcome
        }
    }

    private class RecordingFileActions : LibraryFileActions {
        var openResult = true
        var shareResult = true
        var openCalls = 0
        var shareCalls = 0

        override fun open(uri: String, mimeType: String): Boolean {
            openCalls++
            return openResult
        }

        override fun share(uri: String, mimeType: String, title: String): Boolean {
            shareCalls++
            return shareResult
        }
    }
}
