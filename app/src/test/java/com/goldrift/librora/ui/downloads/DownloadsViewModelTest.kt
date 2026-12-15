package com.goldrift.librora.ui.downloads

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.AssetSource
import com.goldrift.librora.core.database.DownloadJob
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.data.download.DownloadActionIntents
import com.goldrift.librora.data.download.DownloadController
import com.goldrift.librora.data.download.DownloadEngine
import com.goldrift.librora.data.download.DownloadLinkRefresher
import com.goldrift.librora.data.download.DownloadNotifications
import com.goldrift.librora.data.download.DownloadServiceStarter
import com.goldrift.librora.data.download.EmbeddedCover
import com.goldrift.librora.data.download.EmbeddedCoverExtractor
import com.goldrift.librora.data.download.FakeDocuments
import com.goldrift.librora.data.download.LibraryFileActions
import com.goldrift.librora.data.download.FakeDocumentWriter
import com.goldrift.librora.data.download.FakeDownloadTransport
import com.goldrift.librora.data.download.FakeStorageFolder
import com.goldrift.librora.data.download.FileSystemDownloadFiles
import com.goldrift.librora.data.download.FreeSpaceProbe
import com.goldrift.librora.data.download.NetworkPolicy
import com.goldrift.librora.data.download.NOW
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.torbox.BOOK_HASH
import com.goldrift.librora.data.torbox.TorBoxJobManager
import com.goldrift.librora.data.torbox.TorBoxServer
import com.goldrift.librora.data.torbox.fileJson
import com.goldrift.librora.data.torbox.filesJson
import com.goldrift.librora.data.torbox.torBoxClient
import com.goldrift.librora.data.torbox.torrentArray
import com.goldrift.librora.data.torbox.torrentJson
import com.goldrift.librora.data.sources.SourceLabelProvider
import com.goldrift.librora.domain.library.AssetMergeRepository
import com.goldrift.librora.domain.library.DeleteFromLibrary
import com.goldrift.librora.ui.library.LibraryDetailUiState
import com.goldrift.librora.ui.library.LibraryMessage
import com.goldrift.librora.ui.library.LibraryWorkDetail
import com.goldrift.librora.ui.library.detailForWork
import com.goldrift.librora.ui.library.isUnavailableForWork
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

private const val OTHER_HASH = "1111111111111111111111111111111111111111"

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class DownloadsViewModelTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var database: LibroraDatabase
    private lateinit var files: FileSystemDownloadFiles
    private lateinit var settings: LibroraSettings
    private lateinit var notifications: DownloadNotifications
    private lateinit var settingsScope: CoroutineScope

    private var fakeNow = 10_000L
    private val starter = RecordingStarter()
    private lateinit var documents: FakeDocuments
    private lateinit var deleteWriter: FakeDocumentWriter
    private lateinit var actions: RecordingFileActions
    private var embeddedCovers: EmbeddedCoverExtractor = FakeEmbeddedCoverExtractor()
    private var labelProvider: SourceLabelProvider = SourceLabelProvider { null }
    private var folder: FakeStorageFolder = FakeStorageFolder()
    private var torboxServer: TorBoxServer = TorBoxServer()

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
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
        starter.result = true
        starter.calls.clear()
        folder = FakeStorageFolder()
        torboxServer = TorBoxServer()
        fakeNow = 10_000L
        documents = FakeDocuments()
        deleteWriter = FakeDocumentWriter()
        actions = RecordingFileActions()
        embeddedCovers = FakeEmbeddedCoverExtractor()
        labelProvider = SourceLabelProvider { null }
    }

    @After
    fun tearDown() {
        database.close()
        settingsScope.cancel()
        runBlocking { settingsScope.coroutineContext.job.join() }
        Dispatchers.resetMain()
    }

    @Test
    fun groupingTitlesOrderAndSpecialRows() = runBlocking {
        seed(
            suffix = "a1", title = "Alpha Oldest", state = DownloadState.QUEUED,
            createdAt = 100L, updatedAt = 100L,
        )
        seed(
            suffix = "sel", title = "Selection Book", state = DownloadState.PAUSED,
            createdAt = 200L, updatedAt = 200L,
            errorCode = "TORBOX_SELECTION_REQUIRED", errorMessage = "Choose which file to download.",
        )
        seed(
            suffix = "tq", title = "TorBox Queued", state = DownloadState.TORBOX_CREATING,
            createdAt = 300L, updatedAt = 300L, torboxActiveDownloads = 3, torboxActiveLimit = 3,
        )
        seed(
            suffix = "f1", title = "Failed Older", state = DownloadState.FAILED,
            createdAt = 400L, updatedAt = 500L, errorMessage = "older failure",
        )
        seed(
            suffix = "f2", title = "Failed Newer", state = DownloadState.FAILED,
            createdAt = 450L, updatedAt = 900L, errorMessage = "newer failure",
        )
        seed(
            suffix = "c1", title = "Complete Book", state = DownloadState.COMPLETE,
            createdAt = 600L, updatedAt = 700L,
        )
        seed(
            suffix = "x1", title = "Cancelled Book", state = DownloadState.CANCELLED,
            createdAt = 650L, updatedAt = 800L,
        )

        val vm = viewModel()
        val state = withTimeout(5_000) {
            vm.state.first { it.active.size == 3 && it.failed.size == 2 }
        }

        assertEquals(
            listOf("Alpha Oldest", "Selection Book", "TorBox Queued"),
            state.active.map { it.title },
        )
        assertEquals(listOf("Failed Newer", "Failed Older"), state.failed.map { it.title })
        assertEquals(listOf("newer failure", "older failure"), state.failed.map { it.errorMessage })
        assertEquals(emptyList<String>(), state.downloaded.map { it.title })

        val selectionRow = state.active.single { it.jobId == "job-sel" }
        assertEquals("Choose a file to download", selectionRow.phaseText)
        assertTrue(selectionRow.isSelectionRequired)
        assertNull(selectionRow.errorMessage)

        val torboxRow = state.active.single { it.jobId == "job-tq" }
        assertEquals("Queued on TorBox (3/3)", torboxRow.phaseText)
        assertFalse(torboxRow.isSelectionRequired)
        assertTrue(state.folderAccessible)
        assertTrue(state.active.all { !it.noFolderSet })
    }

    @Test
    fun phaseTextForAllElevenStates() {
        val expected = mapOf(
            DownloadState.QUEUED to "Queued",
            DownloadState.RESOLVING to "Resolving download link",
            DownloadState.TORBOX_CREATING to "Creating on TorBox",
            DownloadState.TORBOX_DOWNLOADING to "Downloading on TorBox",
            DownloadState.READY to "Ready to download",
            DownloadState.DEVICE_DOWNLOADING to "Downloading",
            DownloadState.VERIFYING to "Verifying download",
            DownloadState.COMPLETE to "Complete",
            DownloadState.PAUSED to "Paused",
            DownloadState.FAILED to "Failed",
            DownloadState.CANCELLED to "Cancelled",
        )
        for ((state, text) in expected) {
            assertEquals(state.name, text, downloadPhaseText(jobIn(state)))
        }
    }

    @Test
    fun actionsWriteDbAndResumeRetryStartService() = runBlocking {
        seed(suffix = "p1", title = "Paused Book", state = DownloadState.PAUSED, createdAt = 100L, updatedAt = 100L)
        seed(
            suffix = "r1", title = "Failed Book", state = DownloadState.FAILED,
            createdAt = 200L, updatedAt = 200L, errorCode = "DOWNLOAD_NETWORK", errorMessage = "boom",
        )
        seed(
            suffix = "d1", title = "Downloading Book", state = DownloadState.DEVICE_DOWNLOADING,
            createdAt = 300L, updatedAt = 300L, bytesDownloaded = 12L,
        )
        seed(suffix = "c1", title = "Cancel Book", state = DownloadState.DEVICE_DOWNLOADING, createdAt = 400L, updatedAt = 400L)

        val vm = viewModel()
        withTimeout(5_000) { vm.state.first { it.active.size == 3 && it.failed.size == 1 } }

        vm.resume("job-p1")
        awaitDbState("job-p1", DownloadState.QUEUED)
        awaitStarterCalls(1)
        assertEquals(listOf("job-p1"), starter.calls)

        vm.retry("job-r1")
        awaitDbState("job-r1", DownloadState.QUEUED)
        awaitStarterCalls(2)
        assertEquals(listOf("job-p1", "job-r1"), starter.calls)

        vm.pause("job-d1")
        awaitDbState("job-d1", DownloadState.PAUSED)
        assertEquals(listOf("job-p1", "job-r1"), starter.calls)

        vm.cancel("job-c1")
        // Cancelled rows have no section, so cancel drops the job row outright.
        withTimeout(5_000) { while (database.downloadJobDao().getById("job-c1") != null) delay(10) }
        withTimeout(5_000) { vm.state.first { it.active.none { row -> row.jobId == "job-c1" } } }
        assertEquals(listOf("job-p1", "job-r1"), starter.calls)
    }

    @Test
    fun resumeWithoutFolderDoesNothing() = runBlocking {
        folder = FakeStorageFolder(accessible = false)
        seed(suffix = "p1", title = "Paused Book", state = DownloadState.PAUSED, createdAt = 100L, updatedAt = 100L)

        val vm = viewModel()
        vm.resume("job-p1")
        delay(200)

        assertEquals(DownloadState.PAUSED, database.downloadJobDao().getById("job-p1")?.state)
        assertTrue(starter.calls.isEmpty())
        val state = withTimeout(5_000) { vm.state.first { it.active.isNotEmpty() } }
        assertFalse(state.folderAccessible)
        assertTrue(state.active.single().noFolderSet)
    }

    @Test
    fun resumeWhenStarterRefusesLeavesJobQueuedNotFailed() = runBlocking {
        starter.result = false
        seed(suffix = "p1", title = "Paused Book", state = DownloadState.PAUSED, createdAt = 100L, updatedAt = 100L)

        val vm = viewModel()
        vm.resume("job-p1")
        awaitDbState("job-p1", DownloadState.QUEUED)
        withTimeout(5_000) {
            while (starter.calls.isEmpty()) delay(10)
        }

        val dbState = database.downloadJobDao().getById("job-p1")?.state
        assertEquals(DownloadState.QUEUED, dbState)
        assertNotEquals(DownloadState.FAILED, dbState)
        assertEquals(listOf("job-p1"), starter.calls)
    }

    @Test
    fun collectingStateNeverStartsService() = runBlocking {
        seed(suffix = "q1", title = "Queued Book", state = DownloadState.QUEUED, createdAt = 100L, updatedAt = 100L)

        val vm = viewModel()
        withTimeout(5_000) { vm.state.first { it.active.isNotEmpty() } }
        delay(200)

        assertTrue(starter.calls.isEmpty())
    }

    @Test
    fun speedIntegrationTracksDeviceBytes() = runBlocking {
        seed(
            suffix = "s1", title = "Speed Book", state = DownloadState.DEVICE_DOWNLOADING,
            createdAt = 100L, updatedAt = 100L, bytesDownloaded = 1_000L, bytesTotal = 10_000L,
        )
        val vm = viewModel()
        val first = withTimeout(5_000) {
            vm.state.first { s -> s.active.singleOrNull()?.bytesDownloaded == 1_000L }
        }
        assertNull(first.active.single().speedBytesPerSecond)

        fakeNow += 3_000L
        val job = database.downloadJobDao().getById("job-s1")!!.copy(bytesDownloaded = 7_000L, updatedAt = 200L)
        database.downloadJobDao().upsert(job)

        val speeding = withTimeout(5_000) {
            vm.state.first { it.active.singleOrNull()?.speedBytesPerSecond == 2_000L }
        }
        assertEquals(2_000L, speeding.active.single().speedBytesPerSecond)
    }

    @Test
    fun refusedFolderPickSetsMessageAndKeepsTreeAndDismissClears() = runBlocking {
        folder = FakeStorageFolder(tree = null, accessible = false, rememberSucceeds = false)
        seed(suffix = "p1", title = "Paused Book", state = DownloadState.PAUSED, createdAt = 100L, updatedAt = 100L)

        val vm = viewModel()
        withTimeout(5_000) { vm.state.first { it.active.isNotEmpty() && !it.folderAccessible } }

        vm.onFolderPicked("content://tree/refused")
        withTimeout(5_000) { vm.state.first { it.folderMessage == DownloadsFolderMessage.REFUSED } }

        assertNull(folder.treeUri())
        assertFalse(vm.state.value.folderAccessible)

        vm.dismissFolderMessage()
        withTimeout(5_000) { vm.state.first { it.folderMessage == null && it.active.isNotEmpty() } }
        assertNull(vm.state.value.folderMessage)
    }

    @Test
    fun grantedFolderPickMakesAccessibleWithoutDbChangeAndEnablesResume() = runBlocking {
        folder = FakeStorageFolder(tree = null, accessible = false)
        seed(suffix = "p1", title = "Paused Book", state = DownloadState.PAUSED, createdAt = 100L, updatedAt = 100L)

        val vm = viewModel()
        val before = withTimeout(5_000) { vm.state.first { it.active.isNotEmpty() } }
        assertFalse(before.folderAccessible)
        assertTrue(before.active.single().noFolderSet)

        vm.onFolderPicked("content://tree/granted")
        val after = withTimeout(5_000) { vm.state.first { it.folderAccessible } }
        assertTrue(after.folderAccessible)
        assertNull(after.folderMessage)
        assertFalse(after.active.single().noFolderSet)
        assertEquals(DownloadState.PAUSED, database.downloadJobDao().getById("job-p1")?.state)

        vm.resume("job-p1")
        awaitDbState("job-p1", DownloadState.QUEUED)
        awaitStarterCalls(1)
    }

    @Test
    fun resumeOnDownloadingJobIsNoOpAndDoesNotStartService() = runBlocking {
        seed(
            suffix = "d1", title = "Downloading Book", state = DownloadState.DEVICE_DOWNLOADING,
            createdAt = 100L, updatedAt = 100L, bytesDownloaded = 12L,
        )
        val vm = viewModel()
        withTimeout(5_000) { vm.state.first { it.active.isNotEmpty() } }

        vm.resume("job-d1")
        delay(200)

        assertEquals(DownloadState.DEVICE_DOWNLOADING, database.downloadJobDao().getById("job-d1")?.state)
        assertTrue(starter.calls.isEmpty())
    }

    @Test
    fun resumeOnSelectionRequiredJobIsNoOpAndDoesNotStartService() = runBlocking {
        seed(
            suffix = "sel", title = "Selection Book", state = DownloadState.PAUSED,
            createdAt = 100L, updatedAt = 100L, errorCode = "TORBOX_SELECTION_REQUIRED",
        )
        val vm = viewModel()
        withTimeout(5_000) { vm.state.first { it.active.isNotEmpty() } }

        vm.resume("job-sel")
        delay(200)

        assertEquals(DownloadState.PAUSED, database.downloadJobDao().getById("job-sel")?.state)
        assertTrue(starter.calls.isEmpty())
    }

    @Test
    fun retryOnCompleteAndQueuedJobsIsNoOpAndDoesNotStartService() = runBlocking {
        seed(suffix = "c1", title = "Complete Book", state = DownloadState.COMPLETE, createdAt = 100L, updatedAt = 100L)
        seed(suffix = "q1", title = "Queued Book", state = DownloadState.QUEUED, createdAt = 200L, updatedAt = 200L)
        val vm = viewModel()
        withTimeout(5_000) { vm.state.first { it.active.isNotEmpty() } }

        vm.retry("job-c1")
        vm.retry("job-q1")
        delay(200)

        assertEquals(DownloadState.COMPLETE, database.downloadJobDao().getById("job-c1")?.state)
        assertEquals(DownloadState.QUEUED, database.downloadJobDao().getById("job-q1")?.state)
        assertTrue(starter.calls.isEmpty())
    }

    @Test
    fun multiFilePollShowsEveryAudioCandidateAndPickingSecondStartsOnce() = runBlocking {
        torboxServer = multiFileServer()
        seedTorBoxSelection(title = "Multi Book")

        val vm = viewModel()
        vm.openPicker("job-sel", "Multi Book")

        val shown = withTimeout(5_000) {
            vm.state.first { it.picker != null && !it.picker!!.isLoading }
        }
        val picker = shown.picker!!
        assertEquals("job-sel", picker.jobId)
        assertEquals("Multi Book", picker.title)
        assertEquals(listOf(2L, 4L), picker.candidates.map { it.id })
        assertEquals(listOf("part 01.mp3", "part 02.m4b"), picker.candidates.map { it.name })
        assertEquals(listOf("1 KB", "2 KB"), picker.candidates.map { it.sizeText })

        vm.pickCandidate(4L)
        awaitDbState("job-sel", DownloadState.READY)
        withTimeout(5_000) {
            while (database.downloadJobDao().getById("job-sel")?.torboxFileId != 4L) delay(10)
        }
        awaitStarterCalls(1)

        val job = database.downloadJobDao().getById("job-sel")!!
        assertEquals(4L, job.torboxFileId)
        assertEquals(listOf("job-sel"), starter.calls)
        val asset = database.assetDao().getById(job.assetId)!!
        assertTrue(asset.contentKey.endsWith(":4"))
        withTimeout(5_000) { vm.state.first { it.picker == null } }
        assertNull(vm.state.value.picker)
    }

    @Test
    fun pickWithFolderInaccessibleNeverStartsServiceAndWritesNothing() = runBlocking {
        folder = FakeStorageFolder(accessible = false)
        torboxServer = multiFileServer()
        seedTorBoxSelection(title = "Multi Book")

        val vm = viewModel()
        vm.openPicker("job-sel", "Multi Book")
        withTimeout(5_000) { vm.state.first { it.picker != null && !it.picker!!.isLoading } }

        vm.pickCandidate(4L)
        delay(200)

        assertTrue(starter.calls.isEmpty())
        val job = database.downloadJobDao().getById("job-sel")!!
        assertEquals(DownloadState.PAUSED, job.state)
        assertEquals("TORBOX_SELECTION_REQUIRED", job.errorCode)
        assertNull(job.torboxFileId)
    }

    @Test
    fun pollReturningReadyStartsServiceAndShowsNoPicker() = runBlocking {
        torboxServer = TorBoxServer(
            torrents = torrentArray(
                torrentJson(
                    id = 42L, hash = BOOK_HASH, state = "completed", downloadFinished = true,
                    progress = "1",
                    files = filesJson(
                        fileJson(1L, "cover.jpg", 100L),
                        fileJson(2L, "book.mp3", 2_000L),
                    ),
                ),
            ),
        )
        seedTorBoxSelection(title = "Single Book")

        val vm = viewModel()
        vm.openPicker("job-sel", "Single Book")

        awaitDbState("job-sel", DownloadState.READY)
        awaitStarterCalls(1)

        val job = database.downloadJobDao().getById("job-sel")!!
        assertEquals(2L, job.torboxFileId)
        assertEquals(listOf("job-sel"), starter.calls)
        val state = withTimeout(5_000) { vm.state.first { it.picker == null && it.active.isNotEmpty() } }
        assertNull(state.picker)
    }

    @Test
    fun failedPickSurfacesRedactedMessageAndLeavesRetryableRow() = runBlocking {
        torboxServer = multiFileServer()
        seedTorBoxSelection(title = "Multi Book")

        val vm = viewModel()
        vm.openPicker("job-sel", "Multi Book")
        withTimeout(5_000) { vm.state.first { it.picker != null && !it.picker!!.isLoading } }

        vm.pickCandidate(1L)
        awaitDbState("job-sel", DownloadState.FAILED)

        val job = database.downloadJobDao().getById("job-sel")!!
        assertEquals("That file is not an audio file in this torrent.", job.errorMessage)
        assertFalse(job.errorMessage!!.contains("http", ignoreCase = true))
        assertTrue(starter.calls.isEmpty())

        val state = withTimeout(5_000) {
            vm.state.first { s -> s.picker == null && s.failed.any { it.jobId == "job-sel" } }
        }
        assertNull(state.picker)
        val row = state.failed.single { it.jobId == "job-sel" }
        assertEquals("That file is not an audio file in this torrent.", row.errorMessage)
        assertTrue(downloadControls(row).contains(DownloadControl.RETRY))
    }

    @Test
    fun closingPickerWritesNothing() = runBlocking {
        torboxServer = multiFileServer()
        seedTorBoxSelection(title = "Multi Book")

        val vm = viewModel()
        vm.openPicker("job-sel", "Multi Book")
        withTimeout(5_000) { vm.state.first { it.picker != null && !it.picker!!.isLoading } }
        val before = database.downloadJobDao().getById("job-sel")!!

        vm.closePicker()
        withTimeout(5_000) { vm.state.first { it.picker == null } }
        delay(200)

        val job = database.downloadJobDao().getById("job-sel")!!
        assertEquals(DownloadState.PAUSED, job.state)
        assertEquals("TORBOX_SELECTION_REQUIRED", job.errorCode)
        assertNull(job.torboxFileId)
        assertEquals(before.updatedAt, job.updatedAt)
        assertTrue(starter.calls.isEmpty())
    }

    private fun multiFileServer(): TorBoxServer = TorBoxServer(
        torrents = torrentArray(
            torrentJson(
                id = 42L, hash = BOOK_HASH, state = "completed", downloadFinished = true,
                progress = "1",
                files = filesJson(
                    fileJson(1L, "cover.jpg", 100L),
                    fileJson(2L, "part 01.mp3", 2_000L),
                    fileJson(3L, "sample.mp3", 500L),
                    fileJson(4L, "part 02.m4b", 3_000L),
                    fileJson(5L, "notes.txt", 100L),
                ),
            ),
        ),
    )

    private suspend fun seedTorBoxSelection(title: String) {
        database.workDao().insert(
            Work(id = "work-sel", title = title, createdAt = 100L, updatedAt = 100L),
        )
        database.assetDao().insert(
            Asset(
                id = "asset-sel",
                workId = "work-sel",
                mediaType = MediaType.AUDIOBOOK,
                format = AssetFormat.M4B,
                canonicalHashType = HashType.BTIH,
                canonicalHashValue = BOOK_HASH,
                contentKey = "AUDIOBOOK:BTIH:$BOOK_HASH",
                createdAt = 100L,
                updatedAt = 100L,
            ),
        )
        database.downloadJobDao().insert(
            DownloadJob(
                id = "job-sel",
                assetId = "asset-sel",
                kind = DownloadKind.TORBOX,
                createdAt = 100L,
                updatedAt = 100L,
                state = DownloadState.PAUSED,
                errorCode = "TORBOX_SELECTION_REQUIRED",
                errorMessage = "Choose which file to download.",
                torboxTorrentId = 42L,
            ),
        )
    }

    private fun viewModel(): DownloadsViewModel = DownloadsViewModel(
        controller = controller(),
        database = database,
        starter = starter,
        folder = folder,
        torbox = TorBoxJobManager(torBoxClient(torboxServer), database, AssetMergeRepository(database)),
        delete = DeleteFromLibrary(database = database, downloads = controller(), documents = deleteWriter),
        fileActions = actions,
        documents = documents,
        embeddedCovers = embeddedCovers,
        labelProvider = labelProvider,
        settings = settings,
        now = { fakeNow },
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
            now = { NOW },
        ),
        files = files,
        notifications = notifications,
        now = { NOW },
    )

    private suspend fun awaitStarterCalls(count: Int) {
        withTimeout(5_000) {
            while (starter.calls.size < count) delay(10)
        }
    }

    private suspend fun awaitDbState(jobId: String, expected: DownloadState) {
        withTimeout(5_000) {
            while (database.downloadJobDao().getById(jobId)?.state != expected) delay(10)
        }
    }

    private suspend fun seed(
        suffix: String,
        title: String,
        state: DownloadState,
        createdAt: Long,
        updatedAt: Long,
        errorCode: String? = null,
        errorMessage: String? = null,
        bytesDownloaded: Long? = null,
        bytesTotal: Long? = null,
        torboxActiveDownloads: Int? = null,
        torboxActiveLimit: Int? = null,
    ) {
        database.workDao().insert(
            Work(id = "work-$suffix", title = title, createdAt = createdAt, updatedAt = updatedAt),
        )
        database.assetDao().insert(
            Asset(
                id = "asset-$suffix",
                workId = "work-$suffix",
                mediaType = MediaType.EBOOK,
                format = AssetFormat.EPUB,
                canonicalHashType = HashType.MD5,
                canonicalHashValue = "8982350c2a76a8a617d745b98200a544",
                contentKey = "EBOOK:MD5:${hexTail(suffix)}",
                createdAt = createdAt,
                updatedAt = updatedAt,
            ),
        )
        database.downloadJobDao().insert(
            DownloadJob(
                id = "job-$suffix",
                assetId = "asset-$suffix",
                kind = DownloadKind.HTTP,
                createdAt = createdAt,
                updatedAt = updatedAt,
                state = state,
                bytesDownloaded = bytesDownloaded,
                bytesTotal = bytesTotal,
                errorCode = errorCode,
                errorMessage = errorMessage,
                torboxActiveDownloads = torboxActiveDownloads,
                torboxActiveLimit = torboxActiveLimit,
            ),
        )
    }

    private fun hexTail(suffix: String): String {
        // Deterministic distinct 32-char hex tail per suffix.
        val raw = suffix.map { (it.code % 16).toString(16) }.joinToString("")
        return (raw.repeat(32).take(32))
    }

    private fun jobIn(state: DownloadState): DownloadJob = DownloadJob(
        id = "job-x",
        assetId = "asset-x",
        kind = DownloadKind.HTTP,
        createdAt = 0L,
        updatedAt = 0L,
        state = state,
    )


    @Test
    fun downloadedListShowsReadyAssetsNewestFirstAndKeepsMissingOnesVisible() = runBlocking {
        seedWork("w-old", "Old Book")
        seedAsset("a-old", "w-old", localState = LocalState.READY, localUri = "content://library/old.epub", updatedAt = 100L)
        seedWork("w-new", "New Book")
        seedAsset("a-new", "w-new", localState = LocalState.READY, localUri = "content://library/new.epub", updatedAt = 300L)
        seedWork("w-gone", "Gone Book")
        seedAsset("a-gone", "w-gone", localState = LocalState.MISSING, localUri = "content://library/gone.epub", updatedAt = 200L)
        seedWork("w-remote", "Remote Book")
        seedAsset("a-remote-only", "w-remote", localState = LocalState.REMOTE, updatedAt = 400L)

        val vm = viewModel()
        val state = withTimeout(5_000) { vm.state.first { it.downloaded.size == 3 } }

        assertEquals(listOf("New Book", "Gone Book", "Old Book"), state.downloaded.map { it.title })
        assertEquals("EPUB", state.downloaded.first().format.name)
        assertEquals("File not found", state.downloaded[1].statusText)
    }

    @Test
    fun clearDownloadedEmptiesTheListAndLeavesTheFilesInTheFolder() = runBlocking {
        seedWork("w-dune", "Dune")
        seedAsset(
            "a-dune", "w-dune",
            localState = LocalState.READY, localUri = "content://library/dune.epub",
        )

        val vm = viewModel()
        withTimeout(5_000) { vm.state.first { it.downloaded.size == 1 } }

        vm.clearDownloaded()

        withTimeout(5_000) { vm.state.first { it.downloaded.isEmpty() } }
        assertTrue(deleteWriter.deleted.isEmpty())
        assertNull(database.assetDao().getById("a-dune"))
        assertNull(database.workDao().getById("w-dune"))
    }

    @Test
    fun openOnMissingDocumentReportsFileNotFoundAndNeverCallsFileActions() = runBlocking {
        seedWork("w-dune", "Dune")
        seedAsset(
            "a-dune", "w-dune",
            localState = LocalState.READY, localUri = "content://library/dune.epub",
        )

        val vm = viewModel()
        withTimeout(5_000) { vm.state.first { it.downloaded.size == 1 } }

        vm.openAsset("a-dune")

        assertEquals(
            LibraryMessage.FILE_NOT_FOUND,
            withTimeout(5_000) { vm.state.first { it.message == LibraryMessage.FILE_NOT_FOUND } }.message,
        )
        assertEquals(0, actions.openCalls)
        assertEquals(0, actions.shareCalls)
    }

    @Test
    fun fileActionReturningFalseReportsNoAppAndShareCarriesWorkTitle() = runBlocking {
        seedWork("w-dune", "Dune")
        seedAsset(
            "a-dune", "w-dune",
            localState = LocalState.READY, localUri = "content://library/dune.epub",
        )
        documents.keep("content://library/dune.epub")
        actions.openResult = false

        val vm = viewModel()
        withTimeout(5_000) { vm.state.first { it.downloaded.size == 1 } }

        vm.openAsset("a-dune")
        assertEquals(
            LibraryMessage.NO_APP_CAN_OPEN,
            withTimeout(5_000) { vm.state.first { it.message == LibraryMessage.NO_APP_CAN_OPEN } }.message,
        )
        assertEquals(1, actions.openCalls)

        vm.dismissMessage()
        vm.shareAsset("a-dune")
        withTimeout(5_000) { while (actions.shareCalls == 0) delay(10) }
        assertEquals("content://library/dune.epub", actions.sharedUri)
        assertEquals("Dune", actions.sharedTitle)
        assertEquals("application/epub+zip", actions.sharedMimeType)
    }

    @Test
    fun remoteBtihDetailOffersExactCopyMagnetAndReadyAssetOffersNone() = runBlocking {
        seedWork("w-dune", "Dune Messiah")
        seedAsset(
            "a-remote", "w-dune", mediaType = MediaType.AUDIOBOOK, format = AssetFormat.M4B,
            hashType = HashType.BTIH, hashValue = BOOK_HASH,
            localState = LocalState.REMOTE,
        )
        seedAsset(
            "a-ready", "w-dune",
            hashType = HashType.BTIH, hashValue = OTHER_HASH,
            localState = LocalState.READY, localUri = "content://library/dune.epub",
        )
        database.assetSourceDao().insert(
            AssetSource(
                id = "src-remote", assetId = "a-remote", sourceId = SourceId.ABB,
                sourceRef = "abb-ref", hashType = HashType.BTIH,
                firstSeenAt = 1_000L, lastSeenAt = 1_000L, isPrimary = true,
            ),
        )
        database.downloadJobDao().insert(
            DownloadJob(
                id = "job-remote", assetId = "a-remote", kind = DownloadKind.TORBOX,
                createdAt = 1_000L, updatedAt = 1_000L, state = DownloadState.FAILED,
            ),
        )

        val vm = viewModel()
        vm.setWork("w-dune")
        val detail = withTimeout(5_000) { vm.detail.first { it.readyDetail()?.workId == "w-dune" } }.readyDetail()!!

        val remote = detail.assets.single { it.assetId == "a-remote" }
        assertEquals(
            "magnet:?xt=urn:btih:$BOOK_HASH&dn=Dune%20Messiah",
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
        seedWork("w-labels", "Dune")
        seedAsset("a-labels", "w-labels", hashValue = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
        database.assetSourceDao().insert(
            AssetSource(
                id = "src-abb", assetId = "a-labels", sourceId = SourceId.ABB,
                sourceRef = "abb-ref", hashType = HashType.MD5, hashValue = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                firstSeenAt = 1_000L, lastSeenAt = 1_000L, isPrimary = true,
            ),
        )
        database.assetSourceDao().insert(
            AssetSource(
                id = "src-libgen", assetId = "a-labels", sourceId = SourceId.LIBGEN,
                sourceRef = "libgen-ref", hashType = HashType.MD5, hashValue = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                firstSeenAt = 1_001L, lastSeenAt = 1_001L, isPrimary = false,
            ),
        )
        labelProvider = SourceLabelProvider { id -> if (id == SourceId.ABB) "AudiobookBay" else null }

        val vm = viewModel()
        vm.setWork("w-labels")
        val detail = withTimeout(5_000) { vm.detail.first { it.readyDetail()?.workId == "w-labels" } }.readyDetail()!!

        assertEquals(listOf("AudiobookBay", "LIBGEN"), detail.assets.single().sourceLabels)
    }

    @Test
    fun deleteAssetLeavesOtherAssetAndDeletingLastOrWorkLandsDetailUnavailable() = runBlocking {
        seedWork("w-dune", "Dune")
        seedAsset("a-one", "w-dune", hashValue = "aaaa", localState = LocalState.READY, localUri = "content://library/one.epub")
        seedAsset("a-two", "w-dune", mediaType = MediaType.AUDIOBOOK, format = AssetFormat.M4B, hashValue = "bbbb", localState = LocalState.READY, localUri = "content://library/two.m4b")

        val vm = viewModel()
        vm.setWork("w-dune")
        withTimeout(5_000) { vm.detail.first { it.readyDetail()?.assets?.size == 2 } }

        vm.deleteAsset("a-one")
        val remaining = withTimeout(5_000) {
            vm.detail.first { it.readyDetail()?.assets?.map { a -> a.assetId } == listOf("a-two") }
        }.readyDetail()!!
        assertEquals(listOf("a-two"), remaining.assets.map { it.assetId })

        vm.deleteAsset("a-two")
        assertEquals(
            LibraryDetailUiState.Unavailable("w-dune"),
            withTimeout(5_000) { vm.detail.first { it is LibraryDetailUiState.Unavailable } },
        )
        assertEquals(emptyList<String>(), withTimeout(5_000) { vm.state.first { it.downloaded.isEmpty() } }.downloaded.map { it.title })

        seedWork("w-neuro", "Neuromancer")
        seedAsset("a-neuro", "w-neuro", hashValue = "cccc")
        vm.setWork("w-neuro")
        withTimeout(5_000) { vm.detail.first { it.readyDetail()?.workId == "w-neuro" } }
        vm.deleteWork("w-neuro")
        assertEquals(
            LibraryDetailUiState.Unavailable("w-neuro"),
            withTimeout(5_000) { vm.detail.first { it is LibraryDetailUiState.Unavailable } },
        )
    }

    @Test
    fun detailStartsLoadingSwitchingWorkNeverExposesPreviousAndUnknownIsUnavailableForThatId() = runBlocking {
        seedWork("w-a", "Alpha")
        seedAsset("a-a", "w-a")
        seedWork("w-b", "Beta")
        seedAsset("a-b", "w-b")

        val vm = viewModel()
        assertEquals(LibraryDetailUiState.Loading, vm.detail.value)
        assertNull(LibraryDetailUiState.Loading.detailForWork("w-a"))
        assertFalse(LibraryDetailUiState.Loading.isUnavailableForWork("w-a"))

        vm.setWork("w-a")
        val detailA = (withTimeout(5_000) { vm.detail.first { it.readyDetail()?.workId == "w-a" } }
            as LibraryDetailUiState.Ready).detail
        assertEquals(detailA, detailA.let { LibraryDetailUiState.Ready(it).detailForWork("w-a") })
        assertNull(LibraryDetailUiState.Ready(detailA).detailForWork("w-b"))
        assertFalse(LibraryDetailUiState.Unavailable("w-a").isUnavailableForWork("w-b"))

        vm.setWork("w-missing")
        assertEquals(
            LibraryDetailUiState.Unavailable("w-missing"),
            withTimeout(5_000) { vm.detail.first { it is LibraryDetailUiState.Unavailable } },
        )
    }

    @Test
    fun grayscaleSettingReachesDetailState() = runBlocking {
        val vm = viewModel()
        assertTrue(withTimeout(5_000) { vm.detailState.first { it.einkGrayscaleCovers } }.einkGrayscaleCovers)

        settings.setEinkGrayscaleCovers(false)
        assertFalse(withTimeout(5_000) { vm.detailState.first { !it.einkGrayscaleCovers } }.einkGrayscaleCovers)
    }

    @Test
    fun detailExtractsEmbeddedCoverFromReadyAudiobookOncePerWork() = runBlocking {
        seedWork("w-dune", "Dune")
        seedAsset(
            "a-dune", "w-dune", mediaType = MediaType.AUDIOBOOK, format = AssetFormat.M4B,
            localState = LocalState.READY, localUri = "content://library/dune.m4b",
        )
        val cover = EmbeddedCover(byteArrayOf(0x89.toByte(), 0x50), "png", "image/png")
        val extractor = FakeEmbeddedCoverExtractor(mapOf("content://library/dune.m4b" to cover))
        embeddedCovers = extractor

        val vm = viewModel()
        vm.setWork("w-dune")

        val detail = withTimeout(5_000) {
            vm.detail.first { it.readyDetail()?.embeddedCover == cover }
        }.readyDetail()!!
        assertEquals(cover, detail.embeddedCover)
        assertEquals(listOf("content://library/dune.m4b" to AssetFormat.M4B), extractor.calls)

        vm.ensureCover("w-dune")
        delay(200)
        assertEquals(1, extractor.calls.size)
    }

    @Test
    fun noCoverAnywhereLeavesDetailWithoutEmbeddedCoverAfterOneExtractionAttempt() = runBlocking {
        seedWork("w-dune", "Dune")
        seedAsset(
            "a-dune", "w-dune",
            localState = LocalState.READY, localUri = "content://library/dune.epub",
        )
        val extractor = FakeEmbeddedCoverExtractor()
        embeddedCovers = extractor

        val vm = viewModel()
        vm.setWork("w-dune")
        withTimeout(5_000) { while (extractor.calls.isEmpty()) delay(10) }
        val detail = withTimeout(5_000) { vm.detail.first { it.readyDetail()?.workId == "w-dune" } }.readyDetail()!!
        assertNull(detail.embeddedCover)
    }

    private fun LibraryDetailUiState.readyDetail(): LibraryWorkDetail? =
        (this as? LibraryDetailUiState.Ready)?.detail

    private suspend fun seedWork(id: String, title: String, coverUrl: String? = null) {
        database.workDao().insert(
            Work(
                id = id, title = title, coverUrl = coverUrl,
                createdAt = 1_000L, updatedAt = 1_000L,
            ),
        )
    }

    private suspend fun seedAsset(
        id: String,
        workId: String,
        mediaType: MediaType = MediaType.EBOOK,
        format: AssetFormat = AssetFormat.EPUB,
        hashType: HashType = HashType.MD5,
        hashValue: String = "hash-$id",
        localState: LocalState = LocalState.REMOTE,
        localUri: String? = null,
        updatedAt: Long = 1_000L,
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
                createdAt = 1_000L,
                updatedAt = updatedAt,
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

    private class RecordingFileActions : LibraryFileActions {
        var openResult = true
        var shareResult = true
        var openCalls = 0
        var shareCalls = 0
        var sharedUri: String? = null
        var sharedMimeType: String? = null
        var sharedTitle: String? = null

        override fun open(uri: String, mimeType: String): Boolean {
            openCalls++
            return openResult
        }

        override fun share(uri: String, mimeType: String, title: String): Boolean {
            shareCalls++
            sharedUri = uri
            sharedMimeType = mimeType
            sharedTitle = title
            return shareResult
        }
    }

    private class RecordingStarter(var result: Boolean = true) : DownloadServiceStarter {
        val calls: MutableList<String?> = mutableListOf()

        override fun start(jobId: String?): Boolean {
            calls += jobId
            return result
        }
    }
}
