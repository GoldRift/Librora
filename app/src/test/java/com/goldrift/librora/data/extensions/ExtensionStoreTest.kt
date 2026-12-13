package com.goldrift.librora.data.extensions

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.AssetSource
import com.goldrift.librora.core.database.InstalledExtension
import com.goldrift.librora.core.database.InstalledExtensionDao
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ExtensionStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var database: LibroraDatabase
    private lateinit var rootDir: File
    private var packageCounter = 0

    private val probe = ExtensionProbe { _, script -> !script.contains("PROBE_FAIL") }

    private val exampleId = SourceId("com.example.books")

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LibroraDatabase::class.java,
        ).build()
        rootDir = temp.newFolder("extensions")
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun store(): FileExtensionStore =
        FileExtensionStore(rootDir, database.installedExtensionDao(), probe, clock = { 42L })

    private fun upsertThrowingStore(): FileExtensionStore {
        val delegate = database.installedExtensionDao()
        val throwing = object : InstalledExtensionDao {
            override suspend fun insert(extension: InstalledExtension) = delegate.insert(extension)
            override suspend fun upsert(extension: InstalledExtension): Unit = throw RuntimeException("dao write failed")
            override suspend fun deleteById(sourceId: SourceId) = delegate.deleteById(sourceId)
            override suspend fun getById(sourceId: SourceId) = delegate.getById(sourceId)
            override suspend fun getAll() = delegate.getAll()
            override fun observeAll() = delegate.observeAll()
            override suspend fun setRemotelyDisabled(sourceId: SourceId, disabled: Boolean) =
                delegate.setRemotelyDisabled(sourceId, disabled)
        }
        return FileExtensionStore(rootDir, throwing, probe, clock = { 42L })
    }

    private fun writePackage(
        version: String = "1.0.0",
        script: String = "function search() { return []; }",
        apiVersion: Int = 1,
        id: String = "com.example.books",
        manifestJson: String? = null,
        withScript: Boolean = true,
    ): File {
        packageCounter++
        val dir = File(temp.root, "pkg-$packageCounter").apply { mkdirs() }
        val json = manifestJson ?: """
            {
              "id": "$id",
              "name": "Example Books",
              "version": "$version",
              "apiVersion": $apiVersion,
              "mediaTypes": ["ebook"],
              "hosts": ["example.com"],
              "capabilities": ["search"],
              "pagination": "page"
            }
        """.trimIndent()
        File(dir, "manifest.json").writeText(json)
        if (withScript) File(dir, "main.js").writeText(script)
        return dir
    }

    private fun sourceDir(id: SourceId = exampleId): File = File(rootDir, id.value)

    @Test
    fun installRedactsSecretsFromNameOriginAndManifestJson() = runBlocking {
        val manifestJson = """{"id":"com.example.books","name":"Ex Bearer SECRETB https://dl.test/requestdl?token=SECRETR","version":"1.0.0","apiVersion":1,"mediaTypes":["ebook"],"hosts":["example.com"],"capabilities":["search"],"pagination":"page"}"""
        val packageDir = writePackage(manifestJson = manifestJson)
        val origin = ExtensionOrigin.Repository("https://repo.test/index?token=SECRET1&api_key=SECRET2")

        val result = store().install(packageDir, origin)

        assertTrue(result is ExtensionInstallResult.Installed)
        val stored = database.installedExtensionDao().getById(exampleId)!!
        assertEquals("Ex Bearer [redacted] https://dl.test/requestdl?token=[redacted]", stored.name)
        assertEquals("https://repo.test/index?token=[redacted]&api_key=[redacted]", stored.origin)
        assertEquals(
            """{"id":"com.example.books","name":"Ex Bearer [redacted] https://dl.test/requestdl?token=[redacted]","version":"1.0.0","apiVersion":1,"mediaTypes":["ebook"],"hosts":["example.com"],"capabilities":["search"],"pagination":"page"}""",
            stored.manifestJson,
        )
        // The stored manifestJson is parsed back on read, so it must stay parseable.
        assertEquals(listOf(exampleId), store().list().map { it.entity.sourceId })
    }

    @Test
    fun installThenFreshStoreListsSourceAndCachedListWorksBeforeSuspend() = runBlocking {
        val store = store()
        val result = store.install(writePackage(), ExtensionOrigin.Seed)
        assertTrue(result is ExtensionInstallResult.Installed)
        val installed = (result as ExtensionInstallResult.Installed).installedPackage
        assertEquals("1.0.0", installed.entity.version)
        assertEquals("seed", installed.entity.origin)
        assertEquals(42L, installed.entity.installedAt)
        assertEquals(File(sourceDir(), "1.0.0"), installed.directory)
        assertEquals("1.0.0", File(sourceDir(), "current.txt").readText())

        val fresh = store()
        val cached = fresh.cachedList()
        assertEquals(1, cached.size)
        assertEquals(exampleId, cached[0].entity.sourceId)
        assertEquals(listOf("example.com"), cached[0].manifest.hosts)
        assertEquals(setOf(ExtensionCapability.SEARCH), cached[0].manifest.capabilities)

        val listed = fresh.list()
        assertEquals(1, listed.size)
        assertEquals(42L, listed[0].entity.installedAt)
    }

    @Test
    fun probeFailingV2LeavesV1CurrentAndNoStaging() = runBlocking {
        val store = store()
        store.install(writePackage(version = "1.0.0"), ExtensionOrigin.Seed)
        val result = store.install(
            writePackage(version = "2.0.0", script = "// PROBE_FAIL\nfunction search() {}"),
            ExtensionOrigin.Repository("https://example.com/repo"),
        )
        assertTrue(result is ExtensionInstallResult.Refused)
        assertEquals(
            ExtensionInstallRefusal.ProbeFailed,
            (result as ExtensionInstallResult.Refused).reason,
        )
        assertEquals("1.0.0", File(sourceDir(), "current.txt").readText())
        assertEquals("1.0.0", store.installed(exampleId)?.entity?.version)
        assertFalse(File(sourceDir(), "2.0.0").exists())
        assertTrue(sourceDir().listFiles().orEmpty().none { it.name.startsWith(".staging-") })
    }

    @Test
    fun rollbackAfterV1ToV2RestoresLiteralPreviousVersion() = runBlocking {
        val store = store()
        store.install(writePackage(version = "1.0.0"), ExtensionOrigin.Seed)
        store.install(writePackage(version = "2.0.0"), ExtensionOrigin.Seed)
        assertEquals("2.0.0", store.installed(exampleId)?.entity?.version)
        assertTrue(File(sourceDir(), "1.0.0").isDirectory)

        val rolled = store.rollback(exampleId)
        assertTrue(rolled is ExtensionRollbackResult.RolledBack)
        val pkg = (rolled as ExtensionRollbackResult.RolledBack).installedPackage
        assertEquals("1.0.0", pkg.entity.version)
        assertEquals("1.0.0", store.installed(exampleId)?.entity?.version)
        assertEquals("1.0.0", File(sourceDir(), "current.txt").readText())
        assertEquals("2.0.0", File(sourceDir(), "previous.txt").readText())
    }

    @Test
    fun removeDeletesFilesAndRowButAssetSourceSurvives() = runBlocking {
        val store = store()
        store.install(writePackage(), ExtensionOrigin.Seed)
        database.workDao().insert(
            Work(id = "work-1", title = "Dune", sortTitle = "dune", createdAt = 1L, updatedAt = 1L),
        )
        database.assetDao().insert(
            Asset(
                id = "asset-1",
                workId = "work-1",
                mediaType = MediaType.EBOOK,
                format = AssetFormat.EPUB,
                canonicalHashType = HashType.MD5,
                canonicalHashValue = "0123456789abcdef0123456789abcdef",
                contentKey = "EBOOK:MD5:0123456789abcdef0123456789abcdef",
                createdAt = 1L,
                updatedAt = 1L,
                localState = LocalState.REMOTE,
            ),
        )
        val assetSource = AssetSource(
            id = "as-1",
            assetId = "asset-1",
            sourceId = exampleId,
            sourceRef = "ref-1",
            hashType = HashType.MD5,
            hashValue = "0123456789abcdef0123456789abcdef",
            firstSeenAt = 1L,
            lastSeenAt = 1L,
            isPrimary = true,
        )
        database.assetSourceDao().insert(assetSource)

        assertTrue(store.remove(exampleId))
        assertFalse(sourceDir().exists())
        assertNull(database.installedExtensionDao().getById(exampleId))
        assertNull(store.installed(exampleId))
        assertEquals(listOf(assetSource), database.assetSourceDao().getByAssetId("asset-1"))
        assertFalse(store.remove(exampleId))
    }

    @Test
    fun manifestRefusedAndUnsupportedApiLeaveStoreUntouched() = runBlocking {
        val store = store()
        val bad = store.install(writePackage(manifestJson = "{ not json"), ExtensionOrigin.Seed)
        assertTrue(bad is ExtensionInstallResult.Refused)
        assertTrue((bad as ExtensionInstallResult.Refused).reason is ExtensionInstallRefusal.ManifestRefused)
        assertNull(database.installedExtensionDao().getById(exampleId))
        assertFalse(sourceDir().exists())

        store.install(writePackage(version = "1.0.0"), ExtensionOrigin.Seed)
        val unsupported = store.install(writePackage(version = "2.0.0", apiVersion = 99), ExtensionOrigin.Seed)
        assertTrue(unsupported is ExtensionInstallResult.Refused)
        val refused = (unsupported as ExtensionInstallResult.Refused).reason
        assertTrue(refused is ExtensionInstallRefusal.ManifestRefused)
        assertTrue(
            (refused as ExtensionInstallRefusal.ManifestRefused).result is ExtensionManifestResult.UnsupportedApi,
        )
        assertEquals("1.0.0", File(sourceDir(), "current.txt").readText())
        assertFalse(File(sourceDir(), "2.0.0").exists())
    }

    @Test
    fun setRemotelyDisabledPersistsAndSurvivesRefreshFromFreshStore() = runBlocking {
        val store = store()
        store.setRemotelyDisabled(exampleId, true)
        assertNull(database.installedExtensionDao().getById(exampleId))

        store.install(writePackage(), ExtensionOrigin.Seed)
        store.setRemotelyDisabled(exampleId, true)
        assertEquals(true, database.installedExtensionDao().getById(exampleId)?.remotelyDisabled)
        assertEquals(true, store.cachedList().single().entity.remotelyDisabled)

        val fresh = store()
        assertEquals(true, fresh.cachedList().single().entity.remotelyDisabled)
        val refreshed = fresh.refresh()
        assertEquals(1, refreshed.size)
        assertEquals(true, refreshed.single().entity.remotelyDisabled)
        assertEquals(true, fresh.cachedList().single().entity.remotelyDisabled)
    }

    @Test
    fun missingMainJsRefusedUntouchedAndNewerVersionKeepsPreviousDir() = runBlocking {
        val store = store()
        val missing = store.install(writePackage(withScript = false), ExtensionOrigin.Seed)
        assertTrue(missing is ExtensionInstallResult.Refused)
        assertTrue((missing as ExtensionInstallResult.Refused).reason is ExtensionInstallRefusal.PackageDirInvalid)
        assertFalse(sourceDir().exists())

        store.install(writePackage(version = "1.0.0"), ExtensionOrigin.Seed)
        store.install(writePackage(version = "1.1.0"), ExtensionOrigin.Seed)
        assertTrue(File(sourceDir(), "1.0.0").isDirectory)
        assertEquals("1.1.0", store.installed(exampleId)?.entity?.version)
        assertNotNull(store.installed(exampleId))
    }

    @Test
    fun rollbackWithoutPreviousOrInstallIsTyped() = runBlocking {
        val store = store()
        assertEquals(ExtensionRollbackResult.NotInstalled, store.rollback(exampleId))
        store.install(writePackage(), ExtensionOrigin.Seed)
        assertEquals(ExtensionRollbackResult.NoPreviousVersion, store.rollback(exampleId))
        assertEquals("1.0.0", store.installed(exampleId)?.entity?.version)
    }

    @Test
    fun installingAbbMigratesLegacyBaseUrlIntoExtensionSettingsAndClearsLegacyKey() = runBlocking {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(temp.root, "extension_settings.preferences_pb") },
            )
            val extensionSettings = ExtensionSettingsRepository(dataStore)
            dataStore.edit { it[stringPreferencesKey("sources.abb_base_url")] = "https://www.audiobookbay.lu" }
            val wiredStore = FileExtensionStore(
                rootDir,
                database.installedExtensionDao(),
                probe,
                clock = { 42L },
                onInstalled = { manifest -> extensionSettings.migrateLegacyAbbBaseUrl(manifest) },
            )
            val manifestJson = """
                {
                  "id": "ABB",
                  "name": "AudiobookBay",
                  "version": "1.0.0",
                  "apiVersion": 1,
                  "mediaTypes": ["audiobook"],
                  "hosts": ["audiobookbay.lu", "www.audiobookbay.lu"],
                  "capabilities": ["search"],
                  "pagination": "page",
                  "settings": [
                    {"key": "baseUrl", "label": "Base URL", "type": "url", "default": "https://audiobookbay.lu", "allowedHosts": ["audiobookbay.lu", "www.audiobookbay.lu"]}
                  ]
                }
            """.trimIndent()
            val result = wiredStore.install(writePackage(id = "ABB", manifestJson = manifestJson), ExtensionOrigin.Seed)
            assertTrue(result is ExtensionInstallResult.Installed)
            val manifest = (result as ExtensionInstallResult.Installed).installedPackage.manifest
            assertEquals("https://www.audiobookbay.lu", extensionSettings.values(SourceId.ABB, manifest)["baseUrl"])
            assertTrue(dataStore.data.first().asMap().keys.none { it.name == "sources.abb_base_url" })
        } finally {
            scope.cancel()
            scope.coroutineContext.job.join()
        }
    }

    @Test
    fun pointerRowDivergencePrefersOnDiskManifest() = runBlocking {
        val store = store()
        store.install(writePackage(version = "1.0.0"), ExtensionOrigin.Seed)
        store.install(writePackage(version = "2.0.0"), ExtensionOrigin.Seed)
        val row = database.installedExtensionDao().getById(exampleId)!!
        database.installedExtensionDao().upsert(row.copy(version = "1.0.0"))

        val listed = store.list()
        assertEquals("2.0.0", listed.single().entity.version)
        assertEquals(SemVer(2, 0, 0), listed.single().manifest.version)
        assertEquals("2.0.0", store.installed(exampleId)?.entity?.version)
    }

    @Test
    fun rollbackDaoFailureReturnsTypedFailedAndKeepsCurrentPointer() = runBlocking {
        val store = store()
        store.install(writePackage(version = "1.0.0"), ExtensionOrigin.Seed)
        store.install(writePackage(version = "2.0.0"), ExtensionOrigin.Seed)
        val delegate = database.installedExtensionDao()
        val throwing = object : InstalledExtensionDao {
            override suspend fun insert(extension: InstalledExtension) = delegate.insert(extension)
            override suspend fun upsert(extension: InstalledExtension): Unit = throw RuntimeException("token=SECRET")
            override suspend fun deleteById(sourceId: SourceId) = delegate.deleteById(sourceId)
            override suspend fun getById(sourceId: SourceId) = delegate.getById(sourceId)
            override suspend fun getAll() = delegate.getAll()
            override fun observeAll() = delegate.observeAll()
            override suspend fun setRemotelyDisabled(sourceId: SourceId, disabled: Boolean) = delegate.setRemotelyDisabled(sourceId, disabled)
        }
        val failingStore = FileExtensionStore(rootDir, throwing, probe, clock = { 42L })
        val result = failingStore.rollback(exampleId)
        assertEquals(ExtensionRollbackResult.Failed("rollback failed"), result)
        assertEquals("2.0.0", File(sourceDir(), "current.txt").readText())
        assertEquals("1.0.0", File(sourceDir(), "previous.txt").readText())
    }

    @Test
    fun sameVersionReinstallDaoFailureAfterSwapRestoresPreviousPackageBytes() = runBlocking {
        val scriptA = "function search() { return ['A']; }"
        val scriptB = "function search() { return ['B']; }"
        val installed = store().install(writePackage(version = "1.0.0", script = scriptA), ExtensionOrigin.Seed)
        assertTrue(installed is ExtensionInstallResult.Installed)
        val rowBefore = database.installedExtensionDao().getById(exampleId)!!
        val manifestB = """
            {
              "id": "com.example.books",
              "name": "Example Books B",
              "version": "1.0.0",
              "apiVersion": 1,
              "mediaTypes": ["ebook"],
              "hosts": ["example.com"],
              "capabilities": ["search"],
              "pagination": "page"
            }
        """.trimIndent()
        val result = upsertThrowingStore().install(
            writePackage(version = "1.0.0", script = scriptB, manifestJson = manifestB),
            ExtensionOrigin.Repository("https://example.com/repo.json"),
        )
        val refusal = (result as? ExtensionInstallResult.Refused)?.reason
        assertTrue(refusal is ExtensionInstallRefusal.WriteFailed)
        assertEquals("1.0.0", File(sourceDir(), "current.txt").readText())
        assertEquals(scriptA, File(File(sourceDir(), "1.0.0"), "main.js").readText())
        val rowAfter = database.installedExtensionDao().getById(exampleId)!!
        assertEquals(rowBefore.manifestJson, rowAfter.manifestJson)
        assertEquals(rowBefore.origin, rowAfter.origin)
        assertEquals(rowBefore.installedAt, rowAfter.installedAt)
        val pkg = store().installed(exampleId)
        assertNotNull(pkg)
        assertEquals("Example Books", pkg!!.manifest.name)
        assertEquals("seed", pkg.entity.origin)
        assertEquals(scriptA, File(pkg.directory, "main.js").readText())
    }

    @Test
    fun differentVersionInstallDaoFailureAfterSwapLeavesPreviousPackageIntact() = runBlocking {
        val scriptA = "function search() { return ['A']; }"
        val scriptB = "function search() { return ['B']; }"
        store().install(writePackage(version = "1.0.0", script = scriptA), ExtensionOrigin.Seed)
        val result = upsertThrowingStore().install(
            writePackage(version = "2.0.0", script = scriptB),
            ExtensionOrigin.Seed,
        )
        val refusal = (result as? ExtensionInstallResult.Refused)?.reason
        assertTrue(refusal is ExtensionInstallRefusal.WriteFailed)
        assertEquals("1.0.0", File(sourceDir(), "current.txt").readText())
        assertEquals(scriptA, File(File(sourceDir(), "1.0.0"), "main.js").readText())
        assertFalse(File(sourceDir(), "2.0.0").exists())
        assertEquals("1.0.0", store().installed(exampleId)?.entity?.version)
    }

    @Test
    fun markerOnlyDivergenceReportsRemotelyDisabledAndRowWinsWhenMarkerGone() = runBlocking {
        val dao = database.installedExtensionDao()
        val store = store()
        store.install(writePackage(version = "1.0.0"), ExtensionOrigin.Seed)
        store.setRemotelyDisabled(exampleId, true)
        // Simulate crash divergence: marker present, DAO row says enabled.
        dao.setRemotelyDisabled(exampleId, false)
        val fresh = store()
        assertTrue(fresh.list().single().entity.remotelyDisabled)
        assertTrue(fresh.installed(exampleId)?.entity?.remotelyDisabled == true)
        // Inverse: marker deleted, row says disabled — row still wins.
        File(sourceDir(), ".remotely-disabled").delete()
        dao.setRemotelyDisabled(exampleId, true)
        val fresh2 = store()
        assertTrue(fresh2.list().single().entity.remotelyDisabled)
        assertTrue(fresh2.installed(exampleId)?.entity?.remotelyDisabled == true)
    }
}
