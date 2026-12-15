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
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.settings.LibroraSettingsSnapshot
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import com.goldrift.librora.data.torbox.TorBoxKeyTestResult
import com.goldrift.librora.data.torbox.TorBoxKeyTester
import com.goldrift.librora.domain.search.ClearSearchCache
import com.goldrift.librora.core.updater.ApkInstaller
import com.goldrift.librora.core.updater.InstallPermissionProvider
import com.goldrift.librora.core.updater.InstalledVersion
import com.goldrift.librora.core.updater.InstalledVersionProvider
import com.goldrift.librora.core.updater.PackageInstallSessionPort
import com.goldrift.librora.core.updater.UpdateChecker
import com.goldrift.librora.core.updater.UpdateManifest
import com.goldrift.librora.core.updater.UpdateManifestParser
import com.goldrift.librora.core.updater.UpdaterFetch
import com.goldrift.librora.core.updater.UpdaterTransport
import java.io.IOException
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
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
    fun openingDialogMarksSeenAndClearsBadge() = runTest(dispatcher) {
        val fixture = Fixture()
        fixture.collectState(backgroundScope)
        fixture.seedPending()
        advanceUntilIdle()
        assertEquals(10204, fixture.viewModel.state.value.pendingUpdate?.versionCode)
        assertTrue(fixture.checker.updateAvailable.first())
        fixture.viewModel.openUpdateDialog()
        advanceUntilIdle()
        assertEquals(10204, fixture.settings.updateSeenVersionCode.first())
        assertFalse(fixture.checker.updateAvailable.first())
        assertTrue(fixture.viewModel.state.value.updateDialogVisible)
    }

    @Test
    fun manualCheckFailureSurfacesRedactedMessage() = runTest(dispatcher) {
        val fixture = Fixture()
        fixture.collectState(backgroundScope)
        fixture.transport.failure = IOException("boom https://x/?token=SECRET")
        fixture.viewModel.checkForUpdate()
        advanceUntilIdle()
        assertEquals("boom https://x/?token=[redacted]", fixture.viewModel.state.value.updateMessage)
        assertFalse(fixture.viewModel.state.value.updateChecking)
    }

    @Test
    fun unsupportedSkipsNetworkAndShowsUnsupported() = runTest(dispatcher) {
        val fixture = Fixture(installed = InstalledVersion("1.2.3", 10203, false))
        fixture.collectState(backgroundScope)
        advanceUntilIdle()
        assertFalse(fixture.viewModel.state.value.updateSupported)
        fixture.viewModel.checkForUpdate()
        advanceUntilIdle()
        assertEquals(0, fixture.transport.fetchCount)
        assertNull(fixture.viewModel.state.value.pendingUpdate)
    }

    @Test
    fun permissionMissingBlocksDownloadAndCreatesNoSession() = runTest(dispatcher) {
        val fixture = Fixture(canInstall = false)
        fixture.collectState(backgroundScope)
        fixture.seedPending()
        advanceUntilIdle()
        fixture.viewModel.openUpdateDialog()
        advanceUntilIdle()
        assertTrue(fixture.viewModel.state.value.updatePermissionMissing)
        fixture.viewModel.startUpdateDownload()
        advanceUntilIdle()
        assertEquals(0, fixture.port.createCount)
        assertFalse(fixture.viewModel.state.value.updateDownloading)
    }

    @Test
    fun downloadSuccessCommitsOnceAndClosesDialog() = runTest(dispatcher) {
        val fixture = Fixture()
        fixture.collectState(backgroundScope)
        fixture.seedPending()
        advanceUntilIdle()
        fixture.viewModel.openUpdateDialog()
        advanceUntilIdle()
        fixture.viewModel.startUpdateDownload()
        advanceUntilIdle()
        assertEquals(1, fixture.port.createCount)
        assertEquals(1, fixture.port.commitCount)
        assertFalse(fixture.viewModel.state.value.updateDownloading)
        assertFalse(fixture.viewModel.state.value.updateDialogVisible)
    }

    @Test
    fun cancelDuringFetchStopsWithoutCommitAndKeepsPending() = runTest(dispatcher) {
        val fixture = Fixture()
        fixture.collectState(backgroundScope)
        fixture.seedPending()
        advanceUntilIdle()
        fixture.viewModel.openUpdateDialog()
        advanceUntilIdle()
        fixture.transport.gate = CompletableDeferred<Unit>()
        fixture.viewModel.startUpdateDownload()
        runCurrent()
        assertTrue(fixture.viewModel.state.value.updateDownloading)
        fixture.viewModel.cancelUpdateDownload()
        advanceUntilIdle()
        assertFalse(fixture.viewModel.state.value.updateDownloading)
        assertEquals(0, fixture.port.commitCount)
        assertEquals(10204, fixture.viewModel.state.value.pendingUpdate?.versionCode)
    }

    @Test
    fun formatUpdateSizeLiterals() {
        assertEquals("0 KB", formatUpdateSize(0L))
        assertEquals("0 KB", formatUpdateSize(1023L))
        assertEquals("1 KB", formatUpdateSize(1024L))
        assertEquals("512 KB", formatUpdateSize(524288L))
        assertEquals("1.0 MB", formatUpdateSize(1048576L))
        assertEquals("11.8 MB", formatUpdateSize(12345678L))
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

    private class FakeInstalled(var installed: InstalledVersion) : InstalledVersionProvider {
        override fun get(): InstalledVersion = installed
    }

    private class FakePermission(var canInstall: Boolean) : InstallPermissionProvider {
        override fun canRequestPackageInstalls(): Boolean = canInstall
    }

    private class FakeTransport : UpdaterTransport {
        var fetchCount = 0
        var failure: IOException? = null
        var gate: CompletableDeferred<Unit>? = null
        var apkBytes: ByteArray = ByteArray(0)
        override suspend fun fetch(url: String): UpdaterFetch {
            fetchCount++
            gate?.await()
            failure?.let { throw it }
            return if (url.contains("latest.json")) {
                val json = "{\"version\":\"1.2.3\",\"versionCode\":10203,\"notes\":\"Bug fixes\",\"apk\":{\"url\":\"https://github.com/GoldRift/Librora/releases/download/v1.2.3/librora.apk\",\"size\":12345678,\"sha256\":\"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef\"}}"
                val b = json.toByteArray(Charsets.UTF_8)
                UpdaterFetch(b, b.size.toLong())
            } else {
                UpdaterFetch(apkBytes, apkBytes.size.toLong())
            }
        }
    }

    private class FakePort : PackageInstallSessionPort {
        var createCount = 0
        var commitCount = 0
        var abandonCount = 0
        val written = ByteArrayOutputStream()
        override fun createSession(packageName: String, sizeBytes: Long): Int { createCount++; return 7 }
        override fun openWrite(sessionId: Int): OutputStream = written
        override fun fsync(stream: OutputStream) = Unit
        override fun commit(sessionId: Int, mutable: Boolean) { commitCount++ }
        override fun abandon(sessionId: Int) { abandonCount++ }
    }

    private class FakeClock : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = Instant.ofEpochMilli(1760000000000L)
    }

    private class Fixture(
        testerResult: TorBoxKeyTestResult = TorBoxKeyTestResult.Ok,
        folder: FakeStorageFolder = FakeStorageFolder(),
        testerGate: CompletableDeferred<Unit>? = null,
        installed: InstalledVersion = InstalledVersion("1.2.3", 10203, true),
        canInstall: Boolean = true,
    ) {
        val settings = LibroraSettings(FakePreferencesDataStore())
        val keyStore = TorBoxApiKeyStore(IdentityCipher, FakeStorage())
        val tester = FakeTester(testerResult, testerGate)
        val folder: FakeStorageFolder = folder
        var clearCompletedCalls = 0
        var clearCacheCalls = 0
        val apkBytes: ByteArray = ByteArray(20000) { (it % 251).toByte() }
        val transport = FakeTransport().apply { apkBytes = this@Fixture.apkBytes }
        val port = FakePort()
        val installedProvider = FakeInstalled(installed)
        val permissionProvider = FakePermission(canInstall)
        val checker = UpdateChecker(settings, transport, installedProvider, FakeClock())
        val installer = ApkInstaller(transport, port, permissionProvider, true)

        val viewModel = SettingsViewModel(
            settings = settings,
            keyStore = keyStore,
            tester = tester,
            folder = this.folder,
            clearCompletedDownloads = ClearCompletedDownloads { clearCompletedCalls++ },
            clearSearchCache = ClearSearchCache { clearCacheCalls++ },
            updateChecker = checker,
            apkInstaller = installer,
            installedVersionProvider = installedProvider,
            installPermissionProvider = permissionProvider,
        )

        suspend fun seedPending() {
            val sha = MessageDigest.getInstance("SHA-256").digest(apkBytes).joinToString("") { "%02x".format(it) }
            val manifest = UpdateManifest(
                version = "1.2.4", versionCode = 10204, notes = "Bug fixes",
                apkUrl = "https://github.com/GoldRift/Librora/releases/download/v1.2.4/librora.apk",
                apkSize = apkBytes.size.toLong(), apkSha256 = sha,
            )
            settings.setPendingUpdateManifestJson(UpdateManifestParser.toJson(manifest))
        }

        fun collectState(scope: kotlinx.coroutines.CoroutineScope) {
            scope.launch { viewModel.state.collect { } }
        }
    }
}
