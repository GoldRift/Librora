
package com.goldrift.librora.ui.sources

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import androidx.datastore.preferences.core.Preferences
import com.goldrift.librora.core.database.AssetSource
import com.goldrift.librora.core.database.InstalledExtension
import com.goldrift.librora.core.database.SourceState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.extensions.ExtensionCapability
import com.goldrift.librora.data.extensions.ExtensionManifest
import com.goldrift.librora.data.extensions.ExtensionOrigin
import com.goldrift.librora.data.extensions.ExtensionPagination
import com.goldrift.librora.data.extensions.ExtensionRollbackResult
import com.goldrift.librora.data.extensions.ExtensionSettingField
import com.goldrift.librora.data.extensions.ExtensionSettingsRepository
import com.goldrift.librora.data.extensions.ExtensionStore
import com.goldrift.librora.data.extensions.InstalledPackage
import com.goldrift.librora.data.extensions.PinnedRepoKey
import com.goldrift.librora.data.extensions.RepoCheckOutcome
import com.goldrift.librora.data.extensions.RepoChecker
import com.goldrift.librora.data.extensions.RepoTrustStore
import com.goldrift.librora.data.extensions.SemVer
import com.goldrift.librora.data.sources.SourceStateRepository
import com.goldrift.librora.domain.search.FakeSourceStateDao
import java.io.File
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class SourcesViewModelTest {
    @get:Rule val temp = TemporaryFolder()
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun abbManifest() = ExtensionManifest(
        id = SourceId.ABB, name = "AudiobookBay", version = SemVer(1, 0, 0), apiVersion = 1,
        mediaTypes = listOf(MediaType.AUDIOBOOK), hosts = listOf("audiobookbay.lu"),
        capabilities = setOf(ExtensionCapability.SEARCH), pagination = ExtensionPagination.PAGE,
        filters = emptySet(),
        settings = listOf(
            ExtensionSettingField.Url(
                key = "baseUrl", label = "Base URL", default = "https://audiobookbay.lu",
                allowedHosts = listOf("audiobookbay.lu", "www.audiobookbay.lu"),
            ),
        ),
    )

    private fun versionOf(m: ExtensionManifest) = "" + m.version.major + "." + m.version.minor + "." + m.version.patch

    private fun pkg(
        manifest: ExtensionManifest,
        remotelyDisabled: Boolean = false,
        origin: ExtensionOrigin = ExtensionOrigin.Seed,
    ): InstalledPackage {
        val dir = File(temp.root, manifest.id.value + "/" + versionOf(manifest)).apply { mkdirs() }
        val entity = InstalledExtension(
            sourceId = manifest.id, name = manifest.name, version = versionOf(manifest),
            apiVersion = manifest.apiVersion, origin = origin.storageValue,
            signerFingerprint = null, manifestJson = "{}", installedAt = 0L,
            remotelyDisabled = remotelyDisabled,
        )
        return InstalledPackage(entity, manifest, dir)
    }

    @Test fun addRepoNeedsConfirmationPinsOnlyOnConfirmThenRechecks() = runTest(dispatcher) {
        val f = Fixture()
        f.collect(backgroundScope)
        val der = ecDer()
        val url = "https://example.com/index.json"
        f.gateway.checkRepoOutcomes += RepoCheckOutcome.NeedsConfirmation(url, "key-1", "fp-1", der)
        f.gateway.checkRepoOutcomes += RepoCheckOutcome.Checked(url, emptyList(), emptyList())
        f.viewModel.onRepoUrlChange(url)
        f.viewModel.addRepo()
        advanceUntilIdle()

        val pending = f.viewModel.state.value.pendingConfirmation
        assertEquals(url, pending?.repoUrl)
        assertEquals("key-1", pending?.keyId)
        assertEquals("fp-1", pending?.fingerprint)
        assertNull(f.trustStore.pinnedKey("key-1"))

        f.viewModel.confirmPendingKey()
        advanceUntilIdle()

        assertEquals(listOf("key-1"), f.gateway.confirmedKeyIds)
        assertArrayEquals(der, f.gateway.confirmedDers.single())
        assertEquals(der.toList(), f.trustStore.pinnedKey("key-1")?.publicKeyDer?.toList())
        assertEquals(listOf(url to true, url to true), f.gateway.checkCalls)
        assertNull(f.viewModel.state.value.pendingConfirmation)
        f.close()
    }

    @Test fun toggleEnabledWritesSourceState() = runTest(dispatcher) {
        val f = Fixture(packages = listOf(pkg(abbManifest())))
        f.collect(backgroundScope)
        advanceUntilIdle()
        f.viewModel.toggleEnabled(SourceId.ABB, false)
        advanceUntilIdle()
        assertEquals(false, f.dao.getById(SourceId.ABB)?.enabled)
        assertEquals(false, f.viewModel.state.value.sources.single().enabled)
        f.viewModel.toggleEnabled(SourceId.ABB, true)
        advanceUntilIdle()
        assertEquals(true, f.dao.getById(SourceId.ABB)?.enabled)
        f.close()
    }

    @Test fun invalidAbbBaseUrlRefusesVisiblyAndPersistsNothing() = runTest(dispatcher) {
        val manifest = abbManifest()
        val f = Fixture(packages = listOf(pkg(manifest)))
        f.collect(backgroundScope)
        advanceUntilIdle()
        val before = f.settingsRepo.values(SourceId.ABB, manifest)
        f.viewModel.setSourceSetting(SourceId.ABB, "baseUrl", "https://evil.example")
        advanceUntilIdle()
        val row = f.viewModel.state.value.sources.single()
        assertTrue(row.fieldErrors["baseUrl"].orEmpty().isNotBlank())
        assertEquals(before, f.settingsRepo.values(SourceId.ABB, manifest))
        f.close()
    }

    @Test fun confirmRemoveDeletesPackageOnly() = runTest(dispatcher) {
        val manifest = abbManifest()
        val f = Fixture(packages = listOf(pkg(manifest)))
        f.collect(backgroundScope)
        advanceUntilIdle()
        f.assetSources += AssetSource(
            id = "row-1", assetId = "asset-1", sourceId = SourceId.ABB, sourceRef = "ref-1",
            hashType = HashType.MD5, firstSeenAt = 1L, lastSeenAt = 1L, isPrimary = true,
        )
        f.viewModel.requestRemove(SourceId.ABB)
        f.viewModel.confirmRemove()
        advanceUntilIdle()
        assertEquals(listOf(SourceId.ABB), f.store.removed)
        assertTrue(f.viewModel.state.value.sources.isEmpty())
        assertEquals(1, f.assetSources.size)
        f.close()
    }

    @Test fun removeRepoDeletesItsExtensionsAndKeepsOthers() = runTest(dispatcher) {
        val repoUrl = "https://example.com/index.json"
        val otherRepo = "https://other.example/index.json"
        val fromRepo = abbManifest().copy(id = SourceId.LIBGEN, name = "From Repo")
        val fromOther = abbManifest().copy(id = SourceId.ZLIBRARY, name = "From Other Repo")
        val f = Fixture(
            packages = listOf(
                pkg(fromRepo, origin = ExtensionOrigin.Repository(repoUrl)),
                pkg(fromOther, origin = ExtensionOrigin.Repository(otherRepo)),
                pkg(abbManifest()),
            ),
        )
        f.trustStore.addRepo(repoUrl)
        f.trustStore.addRepo(otherRepo)
        f.collect(backgroundScope)
        advanceUntilIdle()

        f.viewModel.removeRepo(repoUrl)
        advanceUntilIdle()

        assertEquals(listOf(SourceId.LIBGEN), f.store.removed)
        assertEquals(listOf(otherRepo), f.trustStore.repos())
        assertEquals(
            listOf(SourceId.ZLIBRARY, SourceId.ABB),
            f.viewModel.state.value.sources.map { it.manifest.id },
        )
        f.close()
    }

    @Test fun remotelyDisabledRefusesReEnableWithRepositoryReason() = runTest(dispatcher) {
        val manifest = abbManifest()
        val f = Fixture(packages = listOf(pkg(manifest, remotelyDisabled = true)))
        f.dao.upsert(SourceState(sourceId = SourceId.ABB, enabled = false))
        f.collect(backgroundScope)
        advanceUntilIdle()
        f.viewModel.toggleEnabled(SourceId.ABB, true)
        advanceUntilIdle()
        assertEquals(SourcesMessage.REMOTELY_DISABLED_REFUSED, f.viewModel.state.value.message)
        assertEquals(false, f.dao.getById(SourceId.ABB)?.enabled)
        f.close()
    }

    private fun ecDer(): ByteArray =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
            .generateKeyPair().public.encoded

    private inner class Fixture(
        packages: List<InstalledPackage> = emptyList(),
        val dao: FakeSourceStateDao = FakeSourceStateDao(emptyList()),
        val store: FakeStore = FakeStore(packages.toMutableList()),
    ) {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val dataStore: DataStore<Preferences> = FakePreferencesDataStore()
        val trustStore = RepoTrustStore(dataStore)
        val settingsRepo = ExtensionSettingsRepository(dataStore)
        val gateway = FakeRepoChecker(trustStore)
        val assetSources = mutableListOf<AssetSource>()
        val viewModel: SourcesViewModel

        init {
            val states = SourceStateRepository(
                dao,
                { store.list().filter { it.entity.remotelyDisabled }.map { it.entity.sourceId }.toSet() },
                { store.list().map { it.entity.sourceId } },
            )
            viewModel = SourcesViewModel(
                store = store,
                sourceStates = states,
                trustStore = trustStore,
                settingsRepository = settingsRepo,
                repoChecker = gateway,
            )
        }

        fun collect(scope: CoroutineScope) { scope.launch { viewModel.state.collect {} } }
        suspend fun close() { scope.cancel(); scope.coroutineContext.job.join() }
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

    private class FakeStore(val packages: MutableList<InstalledPackage>) : ExtensionStore {
        val removed = mutableListOf<SourceId>()
        override suspend fun install(packageDir: File, origin: ExtensionOrigin, signerFingerprint: String?) =
            error("unused")
        override suspend fun installed(sourceId: SourceId) = packages.firstOrNull { it.entity.sourceId == sourceId }
        override suspend fun list(): List<InstalledPackage> = packages.toList()
        override suspend fun remove(sourceId: SourceId): Boolean {
            removed += sourceId
            return packages.removeAll { it.entity.sourceId == sourceId }
        }
        override suspend fun rollback(sourceId: SourceId) = ExtensionRollbackResult.NoPreviousVersion
        override fun cachedList() = packages.toList()
        override suspend fun refresh() = packages.toList()
        override suspend fun setRemotelyDisabled(sourceId: SourceId, disabled: Boolean) {
            val i = packages.indexOfFirst { it.entity.sourceId == sourceId }
            if (i >= 0) packages[i] = packages[i].copy(entity = packages[i].entity.copy(remotelyDisabled = disabled))
        }
    }

    private class FakeRepoChecker(private val trustStore: RepoTrustStore) : RepoChecker {
        val checkRepoOutcomes = ArrayDeque<RepoCheckOutcome>()
        val checkCalls = mutableListOf<Pair<String, Boolean>>()
        val confirmedKeyIds = mutableListOf<String>()
        val confirmedDers = mutableListOf<ByteArray>()
        var checkAllOutcomes: List<RepoCheckOutcome> = emptyList()

        override suspend fun checkRepo(repoUrl: String, manual: Boolean): RepoCheckOutcome {
            checkCalls += repoUrl to manual
            return checkRepoOutcomes.removeFirst()
        }
        override suspend fun confirmKey(keyId: String, publicKeyDer: ByteArray): PinnedRepoKey {
            confirmedKeyIds += keyId
            confirmedDers += publicKeyDer.copyOf()
            return trustStore.pinKey(keyId, publicKeyDer)
        }
        override suspend fun checkAll(manual: Boolean): List<RepoCheckOutcome> = checkAllOutcomes
    }
}
