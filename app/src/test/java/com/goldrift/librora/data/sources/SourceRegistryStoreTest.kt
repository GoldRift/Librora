package com.goldrift.librora.data.sources

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.AssetSource
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.extensions.ExtensionInstallResult
import com.goldrift.librora.data.extensions.ExtensionOrigin
import com.goldrift.librora.data.extensions.ExtensionProbe
import com.goldrift.librora.data.extensions.ExtensionSettingsRepository
import com.goldrift.librora.data.extensions.ExtensionSourceAdapter
import com.goldrift.librora.data.extensions.FileExtensionStore
import com.goldrift.librora.data.extensions.JsExtensionContext
import com.goldrift.librora.data.extensions.JsRuntime
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
class SourceRegistryStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val fixture = SourceId("com.example.books")
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private lateinit var database: LibroraDatabase
    private lateinit var rootDir: File
    private lateinit var settingsRepository: ExtensionSettingsRepository
    private var packageCounter = 0

    private val runtime = object : JsRuntime {
        override suspend fun call(context: JsExtensionContext, entry: String, request: Map<String, Any?>): Any? = null
    }

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LibroraDatabase::class.java,
        ).build()
        rootDir = temp.newFolder("extensions")
        val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { File(temp.root, "extension_settings.preferences_pb") },
        )
        settingsRepository = ExtensionSettingsRepository(dataStore)
    }

    @After
    fun tearDown() {
        database.close()
        scope.cancel()
    }

    private fun store(): FileExtensionStore =
        FileExtensionStore(rootDir, database.installedExtensionDao(), ExtensionProbe { _, _ -> true }, clock = { 42L })

    private fun registry(
        store: FileExtensionStore,
        legacyAdapters: List<SourceAdapter> = emptyList(),
        sourceStateRepository: SourceStateRepository = SourceStateRepository(database.sourceStateDao()),
    ): SourceRegistry = SourceRegistry(legacyAdapters, store, sourceStateRepository, runtime, settingsRepository)

    private fun writePackage(id: String, mediaType: String, capabilities: List<String>): File {
        packageCounter++
        val dir = File(temp.root, "pkg-$packageCounter").apply { mkdirs() }
        val caps = capabilities.joinToString(",") { "\"$it\"" }
        val host = id.lowercase().replace('.', '-') + ".example"
        File(dir, "manifest.json").writeText(
            """{"id":"$id","name":"$id","version":"1.0.0","apiVersion":1,"mediaTypes":["$mediaType"],"hosts":["$host"],"capabilities":[$caps],"pagination":"page"}""",
        )
        File(dir, "main.js").writeText("function search() { return []; }")
        return dir
    }

    private suspend fun installAll(store: FileExtensionStore) {
        val packages = listOf(
            writePackage("LIBGEN", "ebook", listOf("search", "detail")),
            writePackage("ZLIBRARY", "ebook", listOf("search")),
            writePackage("ABB", "audiobook", listOf("search", "resolveDownload")),
            writePackage("com.example.books", "ebook", listOf("search")),
        )
        for (pkg in packages) {
            val result = store.install(pkg, ExtensionOrigin.Seed)
            assertTrue(result.toString(), result is ExtensionInstallResult.Installed)
        }
    }

    private class FakeLegacyAdapter(override val sourceId: SourceId) : SourceAdapter {
        override val capabilities: Set<SourceCapability> = setOf(SourceCapability.SEARCH)
        override suspend fun search(request: SourceSearchRequest): SourceResult = SourceResult.Empty
        override suspend fun detail(item: SourceItem): SourceResult = SourceResult.Empty
    }

    @Test
    fun installedExtensionsServeInSeedThenReverseDnsOrder() = runBlocking {
        val store = store()
        installAll(store)

        // Fresh store + registry over the same directory exercises the cachedList() restart path.
        val fresh = store()
        val registry = registry(fresh, legacyAdapters = listOf(FakeLegacyAdapter(SourceId.LIBGEN)))

        assertEquals(
            listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB, fixture),
            registry.all().map { it.sourceId },
        )
        assertTrue(registry.find(SourceId.LIBGEN) is ExtensionSourceAdapter)
        assertEquals(
            setOf(SourceCapability.SEARCH, SourceCapability.DETAIL),
            registry.find(SourceId.LIBGEN)?.capabilities,
        )
        assertEquals(setOf(SourceCapability.SEARCH), registry.find(SourceId.ZLIBRARY)?.capabilities)
        assertEquals(
            setOf(SourceCapability.SEARCH, SourceCapability.DOWNLOAD),
            registry.find(SourceId.ABB)?.capabilities,
        )
        assertEquals(listOf("com-example-books.example"), registry.manifestFor(fixture)?.hosts)
    }

    @Test
    fun storeBackedSourceStatesSynthesizeDefaultsForInstalledIds() = runBlocking {
        val store = store()
        installAll(store)

        val repository = SourceStateRepository(database.sourceStateDao(), store, listOf(FakeLegacyAdapter(SourceId.LIBGEN), FakeLegacyAdapter(SourceId.ZLIBRARY), FakeLegacyAdapter(SourceId.ABB)))
        val all = repository.getAll()

        assertEquals(listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB, fixture), all.map { it.sourceId })
        assertTrue(all.all { it.enabled })
        assertTrue(all.all { it.health == com.goldrift.librora.core.database.SourceState.UNKNOWN_HEALTH })
    }

    @Test
    fun removeHidesFixtureButSeededAssetSourceSurvives() = runBlocking {
        val store = store()
        installAll(store)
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
            sourceId = fixture,
            sourceRef = "ref-1",
            hashType = HashType.MD5,
            hashValue = "0123456789abcdef0123456789abcdef",
            firstSeenAt = 1L,
            lastSeenAt = 1L,
            isPrimary = true,
        )
        database.assetSourceDao().insert(assetSource)
        val registry = registry(store)
        assertEquals(fixture, registry.all().last().sourceId)

        assertTrue(store.remove(fixture))
        assertNull(registry.find(fixture))
        assertEquals(listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB), registry.all().map { it.sourceId })
        registry.refresh()

        assertNull(registry.find(fixture))
        assertEquals(
            listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB),
            registry.enabled().map { it.sourceId },
        )
        assertEquals(listOf(assetSource), database.assetSourceDao().getByAssetId("asset-1"))
    }

    @Test
    fun remotelyDisabledExcludesFixtureAndReEnableRestoresIt() = runBlocking {
        val store = store()
        installAll(store)
        val registry = registry(store)

        store.setRemotelyDisabled(fixture, true)
        assertNull(registry.find(fixture))
        assertEquals(listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB), registry.all().map { it.sourceId })
        registry.refresh()

        assertNull(registry.find(fixture))
        assertEquals(
            listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB),
            registry.all().map { it.sourceId },
        )
        assertEquals(
            listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB),
            registry.enabled().map { it.sourceId },
        )

        store.setRemotelyDisabled(fixture, false)
        registry.refresh()

        assertEquals(fixture, registry.find(fixture)?.sourceId)
        assertEquals(fixture, registry.all().last().sourceId)
    }

    @Test
    fun enabledRespectsStoredDisabledAndDefaultsMissingRowsToEnabled() = runBlocking {
        val store = store()
        installAll(store)
        val states = SourceStateRepository(database.sourceStateDao())
        states.setEnabled(SourceId.LIBGEN, false)
        val registry = registry(store, sourceStateRepository = states)

        assertEquals(
            listOf(SourceId.ZLIBRARY, SourceId.ABB, fixture),
            registry.enabled().map { it.sourceId },
        )
    }

    @Test
    fun installAfterConstructionVisibleWithoutRefresh() = runBlocking {
        val store = store()
        val registry = registry(store)
        assertEquals(emptyList<SourceId>(), registry.all().map { it.sourceId })

        store.install(writePackage("com.example.books", "ebook", listOf("search")), ExtensionOrigin.Seed)

        assertEquals(listOf(fixture), registry.all().map { it.sourceId })
        assertEquals(fixture, registry.find(fixture)?.sourceId)
        assertEquals(listOf("com-example-books.example"), registry.manifestFor(fixture)?.hosts)
    }

    @Test
    fun remotelyDisabledSurvivesRestartBeforeAnyRefresh() = runBlocking {
        val store = store()
        store.install(writePackage("com.example.books", "ebook", listOf("search")), ExtensionOrigin.Seed)
        store.setRemotelyDisabled(fixture, true)
        assertTrue(File(rootDir, "com.example.books/.remotely-disabled").exists())

        val fresh = store()
        assertEquals(true, fresh.cachedList().single().entity.remotelyDisabled)
        val freshRegistry = registry(fresh)
        assertNull(freshRegistry.find(fixture))
        assertEquals(emptyList<SourceId>(), freshRegistry.all().map { it.sourceId })

        fresh.setRemotelyDisabled(fixture, false)
        assertTrue(!File(rootDir, "com.example.books/.remotely-disabled").exists())
        val reenabledRegistry = registry(fresh)
        assertEquals(listOf(fixture), reenabledRegistry.all().map { it.sourceId })
        assertEquals(fixture, reenabledRegistry.find(fixture)?.sourceId)
    }

    @Test
    fun storeBackedRepoDefaultsIncludeLegacyAdaptersWhenStoreEmpty() = runBlocking {
        val store = store()
        val legacy = listOf(FakeLegacyAdapter(SourceId.LIBGEN), FakeLegacyAdapter(SourceId.ZLIBRARY), FakeLegacyAdapter(SourceId.ABB))
        val repository = SourceStateRepository(database.sourceStateDao(), store, legacy)

        val empty = repository.getAll()
        assertEquals(listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB), empty.map { it.sourceId })
        assertTrue(empty.all { it.enabled })

        store.install(writePackage("com.example.books", "ebook", listOf("search")), ExtensionOrigin.Seed)
        val withFixture = repository.getAll()
        assertEquals(listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB, fixture), withFixture.map { it.sourceId })
        assertTrue(withFixture.all { it.enabled })
    }
}
