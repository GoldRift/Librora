package com.goldrift.librora.ui.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.goldrift.librora.core.security.SecretCipher
import com.goldrift.librora.core.security.SecretStorage
import com.goldrift.librora.core.security.TorBoxApiKeyStore
import com.goldrift.librora.data.download.ClearCompletedDownloads
import com.goldrift.librora.data.download.FakeStorageFolder
import com.goldrift.librora.data.settings.AppearanceMode
import com.goldrift.librora.data.settings.BackupMode
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.settings.LibroraSettingsSnapshot
import com.goldrift.librora.domain.library.BackupExport
import com.goldrift.librora.domain.library.BackupExportException
import com.goldrift.librora.domain.library.BackupExportReport
import com.goldrift.librora.domain.library.BackupImport
import com.goldrift.librora.domain.library.BackupImportReport
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import com.goldrift.librora.data.torbox.TorBoxKeyTestResult
import com.goldrift.librora.data.torbox.TorBoxKeyTester
import com.goldrift.librora.domain.search.ClearSearchCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun einkToggleWritesOnThenOff() = runTest(dispatcher) {
        val fixture = Fixture()
        fixture.collectState(backgroundScope)

        fixture.viewModel.setEinkEnabled(true)
        advanceUntilIdle()
        assertTrue(fixture.settings.snapshot.first().einkEnabled)
        assertTrue(fixture.viewModel.state.value.einkEnabled)

        fixture.viewModel.setEinkEnabled(false)
        advanceUntilIdle()
        assertFalse(fixture.settings.snapshot.first().einkEnabled)
        assertFalse(fixture.viewModel.state.value.einkEnabled)
    }

    @Test
    fun grayscaleToggleWritesOnThenOff() = runTest(dispatcher) {
        val fixture = Fixture()
        fixture.collectState(backgroundScope)

        fixture.viewModel.setEinkGrayscaleCovers(false)
        advanceUntilIdle()
        assertFalse(fixture.settings.snapshot.first().einkGrayscaleCovers)
        assertFalse(fixture.viewModel.state.value.einkGrayscaleCovers)

        fixture.viewModel.setEinkGrayscaleCovers(true)
        advanceUntilIdle()
        assertTrue(fixture.settings.snapshot.first().einkGrayscaleCovers)
        assertTrue(fixture.viewModel.state.value.einkGrayscaleCovers)
    }

    @Test
    fun appearanceAndDynamicColorWritesLand() = runTest(dispatcher) {
        val fixture = Fixture()
        fixture.collectState(backgroundScope)

        fixture.viewModel.setAppearanceMode(AppearanceMode.DARK)
        fixture.viewModel.setDynamicColor(false)
        fixture.viewModel.setDownloadConcurrency(3)
        fixture.viewModel.setDownloadWifiOnly(true)
        advanceUntilIdle()

        val snapshot = fixture.settings.snapshot.first()
        assertEquals(AppearanceMode.DARK, snapshot.appearanceMode)
        assertFalse(snapshot.dynamicColor)
        assertEquals(3, snapshot.downloadConcurrency)
        assertTrue(snapshot.downloadWifiOnly)
        assertEquals(AppearanceMode.DARK, fixture.viewModel.state.value.appearanceMode)
        assertFalse(fixture.viewModel.state.value.dynamicColor)
    }

    @Test
    fun testAndSaveWithOkTesterPersistsKey() = runTest(dispatcher) {
        val fixture = Fixture(testerResult = TorBoxKeyTestResult.Ok)
        fixture.collectState(backgroundScope)

        fixture.viewModel.testAndSaveTorBoxKey("candidate-key")
        advanceUntilIdle()

        assertEquals(listOf("candidate-key"), fixture.tester.candidates)
        assertEquals("candidate-key", fixture.keyStore.read())
        assertTrue(fixture.keyStore.hasKey.value)
        assertTrue(fixture.viewModel.state.value.hasTorBoxKey)
        assertNull(fixture.viewModel.state.value.torBoxKeyMessage)
    }

    @Test
    fun testAndSaveWithRefusedTesterPersistsNothingAndSurfacesLiteralMessage() = runTest(dispatcher) {
        val fixture = Fixture(testerResult = TorBoxKeyTestResult.Refused("bad key literal"))
        fixture.collectState(backgroundScope)

        fixture.viewModel.testAndSaveTorBoxKey("candidate-key")
        advanceUntilIdle()

        assertNull(fixture.keyStore.read())
        assertFalse(fixture.keyStore.hasKey.value)
        assertFalse(fixture.viewModel.state.value.hasTorBoxKey)
        assertEquals("bad key literal", fixture.viewModel.state.value.torBoxKeyMessage)
    }

    @Test
    fun torBoxKeyTestingTrueWhileInFlightThenFalseOnOk() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val fixture = Fixture(testerResult = TorBoxKeyTestResult.Ok, testerGate = gate)
        fixture.collectState(backgroundScope)
        advanceUntilIdle()
        assertFalse(fixture.viewModel.state.value.torBoxKeyTesting)

        fixture.viewModel.testAndSaveTorBoxKey("candidate-key")
        runCurrent()

        assertEquals(listOf("candidate-key"), fixture.tester.candidates)
        assertTrue(fixture.viewModel.state.value.torBoxKeyTesting)

        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(fixture.viewModel.state.value.torBoxKeyTesting)
        assertEquals("candidate-key", fixture.keyStore.read())
        assertNull(fixture.viewModel.state.value.torBoxKeyMessage)
    }

    @Test
    fun torBoxKeyTestingTrueWhileInFlightThenFalseOnRefused() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val fixture = Fixture(testerResult = TorBoxKeyTestResult.Refused("bad key literal"), testerGate = gate)
        fixture.collectState(backgroundScope)
        advanceUntilIdle()

        fixture.viewModel.testAndSaveTorBoxKey("candidate-key")
        runCurrent()

        assertTrue(fixture.viewModel.state.value.torBoxKeyTesting)

        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(fixture.viewModel.state.value.torBoxKeyTesting)
        assertNull(fixture.keyStore.read())
        assertEquals("bad key literal", fixture.viewModel.state.value.torBoxKeyMessage)
    }

    @Test
    fun clearRemovesKey() = runTest(dispatcher) {
        val fixture = Fixture(testerResult = TorBoxKeyTestResult.Ok)
        fixture.collectState(backgroundScope)
        fixture.keyStore.save("saved-key")
        advanceUntilIdle()
        assertTrue(fixture.viewModel.state.value.hasTorBoxKey)

        fixture.viewModel.clearTorBoxKey()
        advanceUntilIdle()

        assertNull(fixture.keyStore.read())
        assertFalse(fixture.viewModel.state.value.hasTorBoxKey)
    }

    @Test
    fun clearCompletedCallsSeamExactlyOnce() = runTest(dispatcher) {
        val fixture = Fixture()

        fixture.viewModel.clearCompleted()
        advanceUntilIdle()

        assertEquals(1, fixture.clearCompletedCalls)
        assertEquals(0, fixture.clearCacheCalls)
    }

    @Test
    fun clearSearchCacheCallsSeamExactlyOnce() = runTest(dispatcher) {
        val fixture = Fixture()

        fixture.viewModel.clearSearchCache()
        advanceUntilIdle()

        assertEquals(1, fixture.clearCacheCalls)
        assertEquals(0, fixture.clearCompletedCalls)
    }

    @Test
    fun refusedFolderPickStoresNothingAndSurfacesRefusal() = runTest(dispatcher) {
        val fixture = Fixture(folder = FakeStorageFolder(tree = null, accessible = false, rememberSucceeds = false))
        fixture.collectState(backgroundScope)
        advanceUntilIdle()
        assertFalse(fixture.viewModel.state.value.folderAccessible)

        fixture.viewModel.rememberFolder("content://tree/refused")
        advanceUntilIdle()

        assertNull(fixture.folder.treeUri())
        assertEquals(SettingsFolderMessage.REFUSED, fixture.viewModel.state.value.folderMessage)
        assertFalse(fixture.viewModel.state.value.folderAccessible)
    }

    @Test
    fun grantedFolderPickRefreshesAccessibility() = runTest(dispatcher) {
        val fixture = Fixture(folder = FakeStorageFolder(tree = null, accessible = false))
        fixture.collectState(backgroundScope)
        advanceUntilIdle()
        assertFalse(fixture.viewModel.state.value.folderAccessible)

        fixture.viewModel.rememberFolder("content://tree/granted")
        advanceUntilIdle()

        assertEquals("content://tree/granted", fixture.folder.treeUri())
        assertTrue(fixture.viewModel.state.value.folderAccessible)
        assertNull(fixture.viewModel.state.value.folderMessage)
    }

    @Test
    fun backupModeSelectionPersistsAndExportReceivesIt() = runTest(dispatcher) {
        val fixture = Fixture()
        fixture.collectState(backgroundScope)
        fixture.viewModel.setDownloadConcurrency(3)
        advanceUntilIdle()

        fixture.viewModel.setBackupMode(BackupMode.BOTH)
        advanceUntilIdle()
        assertEquals(BackupMode.BOTH, fixture.settings.snapshot.first().backupMode)
        assertEquals(BackupMode.BOTH, fixture.viewModel.state.value.backupMode)

        fixture.viewModel.exportBackup(ByteArrayOutputStream())
        advanceUntilIdle()
        assertEquals(BackupMode.BOTH, fixture.backupExport.receivedMode)
        assertEquals(BackupMode.BOTH, fixture.backupExport.receivedSettings?.backupMode)
        assertEquals(3, fixture.backupExport.receivedSettings?.downloadConcurrency)
    }

    @Test
    fun successfulExportWritesBytesAndReportsCounts() = runTest(dispatcher) {
        val fixture = Fixture()
        fixture.backupExport.result = BackupExportReport(
            mode = BackupMode.BOTH, works = 2, assets = 4, assetSources = 5, tags = 6,
            workTags = 7, sourceStates = 8, filesWritten = 3,
            skippedFileNames = emptyList(), lines = listOf("metadata.json: Exported"),
        )
        fixture.collectState(backgroundScope)
        val output = ByteArrayOutputStream()

        fixture.viewModel.exportBackup(output)
        advanceUntilIdle()

        assertEquals("zip-bytes", output.toString(Charsets.UTF_8))
        assertEquals(2, fixture.viewModel.state.value.backupExportReport?.works)
        assertEquals(3, fixture.viewModel.state.value.backupExportReport?.filesWritten)
        assertEquals(listOf("metadata.json: Exported"), fixture.viewModel.state.value.backupReportLines)
        assertFalse(fixture.viewModel.state.value.backupExporting)
    }

    @Test
    fun exportFailureSurfacesRedactedMessage() = runTest(dispatcher) {
        val fixture = Fixture()
        fixture.backupExport.failure = BackupExportException("failed https://x.test/?token=secret123")
        fixture.collectState(backgroundScope)

        fixture.viewModel.exportBackup(ByteArrayOutputStream())
        advanceUntilIdle()

        val lines = fixture.viewModel.state.value.backupReportLines
        assertFalse(lines.any { it.contains("secret123") })
        assertTrue(lines.joinToString("\n").contains("[redacted]"))
        assertNull(fixture.viewModel.state.value.backupExportReport)
        assertFalse(fixture.viewModel.state.value.backupExporting)
    }

    @Test
    fun importSurfacesReportLinesInOrderAndDismissClears() = runTest(dispatcher) {
        val fixture = Fixture()
        fixture.backupImport.result = BackupImportReport(listOf("a.epub: Placed", "b.m4b: Already in library"))
        fixture.collectState(backgroundScope)

        fixture.viewModel.importBackup(ByteArrayInputStream("zip-input".toByteArray(Charsets.UTF_8)))
        advanceUntilIdle()

        assertEquals("zip-input", fixture.backupImport.receivedText)
        assertEquals(listOf("a.epub: Placed", "b.m4b: Already in library"), fixture.viewModel.state.value.backupReportLines)
        assertFalse(fixture.viewModel.state.value.backupImporting)

        fixture.viewModel.dismissBackupReport()
        advanceUntilIdle()
        assertEquals(emptyList<String>(), fixture.viewModel.state.value.backupReportLines)
        assertNull(fixture.viewModel.state.value.backupExportReport)
        assertFalse(fixture.viewModel.state.value.backupFolderGateVisible)
    }

    @Test
    fun refusedImportLeavesRefusalLineAndSettingsUnchanged() = runTest(dispatcher) {
        val fixture = Fixture()
        fixture.backupImport.result = BackupImportReport(listOf("backup: Refused, not a ZIP archive"), refused = true)
        fixture.collectState(backgroundScope)
        advanceUntilIdle()
        val before = fixture.settings.snapshot.first()

        fixture.viewModel.importBackup(ByteArrayInputStream("nope".toByteArray(Charsets.UTF_8)))
        advanceUntilIdle()

        assertEquals(listOf("backup: Refused, not a ZIP archive"), fixture.viewModel.state.value.backupReportLines)
        assertFalse(fixture.viewModel.state.value.backupFolderGateVisible)
        assertEquals(before, fixture.settings.snapshot.first())
        assertEquals(before.backupMode, fixture.viewModel.state.value.backupMode)
    }

    @Test
    fun folderGateVisibleOnlyForInaccessibleFolderRefusal() = runTest(dispatcher) {
        val fixture = Fixture()
        fixture.backupImport.result = BackupImportReport(
            listOf("backup: Refused, library folder is inaccessible"), refused = true,
        )
        fixture.collectState(backgroundScope)

        fixture.viewModel.importBackup(ByteArrayInputStream("zip".toByteArray(Charsets.UTF_8)))
        advanceUntilIdle()
        assertTrue(fixture.viewModel.state.value.backupFolderGateVisible)
        assertEquals(listOf("backup: Refused, library folder is inaccessible"), fixture.viewModel.state.value.backupReportLines)

        fixture.backupImport.result = BackupImportReport(listOf("metadata.json: Exported"))
        fixture.viewModel.importBackup(ByteArrayInputStream("zip".toByteArray(Charsets.UTF_8)))
        advanceUntilIdle()
        assertFalse(fixture.viewModel.state.value.backupFolderGateVisible)
        assertEquals(listOf("metadata.json: Exported"), fixture.viewModel.state.value.backupReportLines)
    }

    @Test
    fun reportBackupFailureRedactsMessageAndClearsFlags() = runTest(dispatcher) {
        val fixture = Fixture()
        fixture.collectState(backgroundScope)
        fixture.backupImport.result = BackupImportReport(listOf("backup: Refused, library folder is inaccessible"), refused = true)
        fixture.viewModel.importBackup(ByteArrayInputStream("zip".toByteArray(Charsets.UTF_8)))
        advanceUntilIdle()
        assertTrue(fixture.viewModel.state.value.backupFolderGateVisible)

        fixture.viewModel.reportBackupFailure("failed https://x.test/?token=secret123")
        advanceUntilIdle()

        assertEquals(listOf("failed https://x.test/?token=[redacted]"), fixture.viewModel.state.value.backupReportLines)
        assertFalse(fixture.viewModel.state.value.backupExporting)
        assertFalse(fixture.viewModel.state.value.backupImporting)
        assertNull(fixture.viewModel.state.value.backupExportReport)
        assertFalse(fixture.viewModel.state.value.backupFolderGateVisible)
    }

    @Test
    fun suggestedBackupNameUsesModeAndFixedClockDate() = runTest(dispatcher) {
        val fixture = Fixture()
        fixture.collectState(backgroundScope)
        fixture.viewModel.setBackupMode(BackupMode.BOTH)
        advanceUntilIdle()

        assertEquals("librora-backup-both-2025-01-01.zip", fixture.viewModel.suggestedBackupName())
    }

    private class FakeBackupExport : BackupExport {
        var result: BackupExportReport = BackupExportReport(
            mode = BackupMode.METADATA_ONLY, works = 0, assets = 0, assetSources = 0, tags = 0,
            workTags = 0, sourceStates = 0, filesWritten = 0,
            skippedFileNames = emptyList(), lines = listOf("metadata.json: Exported"),
        )
        var failure: Exception? = null
        var receivedMode: BackupMode? = null
        var receivedSettings: LibroraSettingsSnapshot? = null
        override suspend fun export(output: OutputStream, mode: BackupMode, settings: LibroraSettingsSnapshot): BackupExportReport {
            receivedMode = mode
            receivedSettings = settings
            failure?.let { throw it }
            output.write("zip-bytes".toByteArray(Charsets.UTF_8))
            return result
        }
    }

    private class FakeBackupImport : BackupImport {
        var result: BackupImportReport = BackupImportReport(emptyList())
        var failure: Exception? = null
        var receivedText: String? = null
        override suspend fun import(input: java.io.InputStream): BackupImportReport {
            receivedText = input.readBytes().decodeToString()
            failure?.let { throw it }
            return result
        }
    }

    private class FakeStorage : SecretStorage {
        var payload: String? = null
        override fun read(): String? = payload
        override fun write(payload: String) { this.payload = payload }
        override fun clear() { payload = null }
    }

    private object IdentityCipher : SecretCipher {
        override fun encrypt(plaintext: String): ByteArray = plaintext.toByteArray(Charsets.UTF_8)
        override fun decrypt(ciphertext: ByteArray): String = ciphertext.toString(Charsets.UTF_8)
    }

    private class FakeTester(var result: TorBoxKeyTestResult, private val gate: CompletableDeferred<Unit>? = null) : TorBoxKeyTester {
        val candidates = mutableListOf<String>()
        override suspend fun test(candidate: String): TorBoxKeyTestResult {
            candidates += candidate
            gate?.await()
            return result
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

    private class Fixture(
        testerResult: TorBoxKeyTestResult = TorBoxKeyTestResult.Ok,
        folder: FakeStorageFolder = FakeStorageFolder(),
        testerGate: CompletableDeferred<Unit>? = null,
    ) {
        val settings = LibroraSettings(FakePreferencesDataStore())
        val keyStore = TorBoxApiKeyStore(IdentityCipher, FakeStorage())
        val tester = FakeTester(testerResult, testerGate)
        val folder: FakeStorageFolder = folder
        var clearCompletedCalls = 0
        var clearCacheCalls = 0

        val backupExport = FakeBackupExport()
        val backupImport = FakeBackupImport()

        val viewModel = SettingsViewModel(
            settings = settings,
            keyStore = keyStore,
            tester = tester,
            folder = this.folder,
            clearCompletedDownloads = ClearCompletedDownloads { clearCompletedCalls++ },
            clearSearchCache = ClearSearchCache { clearCacheCalls++ },
            backupExport = backupExport,
            backupImport = backupImport,
            now = { 1735689600000L },
        )

        fun collectState(scope: kotlinx.coroutines.CoroutineScope) {
            scope.launch { viewModel.state.collect { } }
        }
    }
}
