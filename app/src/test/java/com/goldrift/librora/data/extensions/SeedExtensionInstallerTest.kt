package com.goldrift.librora.data.extensions

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.SourceRegistry
import com.goldrift.librora.data.sources.SourceStateRepository
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SeedExtensionInstallerTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var database: LibroraDatabase
    private lateinit var rootDir: File
    private lateinit var stagingDir: File
    private lateinit var dataStore: DataStore<Preferences>
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val stubRuntime = object : JsRuntime {
        override suspend fun call(
            context: JsExtensionContext,
            entry: String,
            request: Map<String, Any?>,
        ): Any? = null
    }

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LibroraDatabase::class.java,
        ).build()
        rootDir = temp.newFolder("extensions")
        stagingDir = File(temp.root, "seed-staging")
        dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { File(temp.root, "librora_settings.preferences_pb") },
        )
    }

    @After
    fun tearDown() {
        database.close()
        scope.cancel()
    }

    private fun seedDir(): File {
        val fromProperty = System.getProperty("seedExtensions.dir")?.let { File(it) }
        val dir = listOfNotNull(fromProperty, File("build/generated/seed-assets/seed-extensions"))
            .firstOrNull { it.isDirectory }
        assertTrue(
            "seed extensions dir not found: seedExtensions.dir=" + System.getProperty("seedExtensions.dir") +
                ", fallback build/generated/seed-assets/seed-extensions (run :app:packageSeedExtensions)",
            dir != null,
        )
        return dir!!
    }

    private fun realAssetLoader(): SeedAssetLoader {
        val dir = seedDir()
        return SeedAssetLoader { path ->
            val file = File(dir, path.removePrefix("seed-extensions/"))
            if (file.isFile) file.readBytes() else null
        }
    }

    private fun store(): FileExtensionStore =
        FileExtensionStore(rootDir, database.installedExtensionDao(), ExtensionProbe { _, _ -> true })

    private fun installer(store: ExtensionStore, loader: SeedAssetLoader = realAssetLoader()) =
        SeedExtensionInstaller(store, dataStore, loader, stagingDir)

    private fun registry(store: FileExtensionStore): SourceRegistry = SourceRegistry(
        emptyList(),
        store,
        SourceStateRepository(database.sourceStateDao()),
        stubRuntime,
        ExtensionSettingsRepository(dataStore),
    )

    @Test
    fun freshStoreInstallsExactlyThreeSeedsInOrderAndRegistryEnablesThem() = runBlocking {
        val store = store()

        val outcome = installer(store).installIfNeeded()

        assertEquals(
            SeedInstallOutcome.Installed(listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB)),
            outcome,
        )
        assertEquals(
            listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB),
            store.list().map { it.entity.sourceId },
        )
        assertTrue(store.list().all { it.entity.origin == ExtensionOrigin.Seed.storageValue })

        val freshStore = store()
        assertEquals(
            listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB),
            registry(freshStore).enabled().map { it.sourceId },
        )
        Unit
    }

    @Test
    fun removedSeedNeverResurrectedAfterRestart() = runBlocking {
        val store = store()
        assertTrue(installer(store).installIfNeeded() is SeedInstallOutcome.Installed)
        assertTrue(store.remove(SourceId.ZLIBRARY))

        val restartedStore = store()
        val outcome = installer(restartedStore).installIfNeeded()

        assertEquals(SeedInstallOutcome.AlreadySeeded, outcome)
        assertEquals(
            listOf(SourceId.LIBGEN, SourceId.ABB),
            restartedStore.list().map { it.entity.sourceId },
        )
        Unit
    }

    @Test
    fun tamperedZipRefusesAndMarkerStaysUnsetSoRetryCanInstall() = runBlocking {
        val store = store()
        val real = realAssetLoader()
        val tampered = SeedAssetLoader { path ->
            val bytes = real.open(path)
            if (path.endsWith("LIBGEN.zip") && bytes != null) bytes + 1.toByte() else bytes
        }

        val outcome = installer(store, tampered).installIfNeeded()

        assertTrue("expected Refused, was $outcome", outcome is SeedInstallOutcome.Refused)
        assertEquals(emptyList<InstalledPackage>(), store.list())

        val retry = installer(store).installIfNeeded()
        assertEquals(
            SeedInstallOutcome.Installed(listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB)),
            retry,
        )
        assertEquals(
            listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB),
            store.list().map { it.entity.sourceId },
        )
        Unit
    }
}
