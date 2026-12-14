package com.goldrift.librora.data.extensions

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.goldrift.librora.core.database.InstalledExtensionDao
import com.goldrift.librora.data.sources.SourceStateRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object ExtensionsModule {

    @Provides
    @Singleton
    fun provideJsRuntime(): JsRuntime = QuickJsRuntime()

    @Provides
    @Singleton
    fun provideExtensionProbe(runtime: JsRuntime): ExtensionProbe =
        ExtensionProbe { manifest, script ->
            runtime.probe(
                JsExtensionContext(
                    manifest,
                    script,
                    ExtensionSourceAdapter.defaultSettingsValues(manifest),
                    ExtensionCookieJar(),
                ),
            )
        }

    @Provides
    @Singleton
    fun provideExtensionSettingsRepository(dataStore: DataStore<Preferences>): ExtensionSettingsRepository =
        ExtensionSettingsRepository(dataStore)

    @Provides
    @Singleton
    fun provideRepoTrustStore(dataStore: DataStore<Preferences>): RepoTrustStore =
        RepoTrustStore(dataStore)

    @Provides
    @Singleton
    fun provideRepoTransport(): RepoTransport = OkHttpRepoTransport()

    @Provides
    @Singleton
    fun provideSignedRepoIndexVerifier(trustStore: RepoTrustStore): SignedRepoIndexVerifier =
        SignedRepoIndexVerifier(trustStore)

    @Provides
    @Singleton
    fun provideExtensionUpdater(
        @ApplicationContext context: Context,
        store: ExtensionStore,
        trustStore: RepoTrustStore,
        verifier: SignedRepoIndexVerifier,
        transport: RepoTransport,
        sourceStateRepository: SourceStateRepository,
    ): ExtensionUpdater = ExtensionUpdater(
        store = store,
        trustStore = trustStore,
        verifier = verifier,
        transport = transport,
        sourceStates = sourceStateRepository,
        tempDir = File(context.cacheDir, "extension-updates"),
        clock = { System.currentTimeMillis() },
    )

    @Provides
    @Singleton
    fun provideRepoChecker(updater: ExtensionUpdater): RepoChecker = updater

    @Provides
    @Singleton
    fun provideDevExtensionLoader(store: ExtensionStore): DevExtensionLoader =
        DevExtensionLoader(store)

    @Provides
    @Singleton
    fun provideSeedAssetLoader(@ApplicationContext context: Context): SeedAssetLoader =
        SeedAssetLoader { path ->
            try {
                context.assets.open(path).use { it.readBytes() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }

    @Provides
    @Singleton
    fun provideSeedExtensionInstaller(
        @ApplicationContext context: Context,
        store: ExtensionStore,
        dataStore: DataStore<Preferences>,
        assetLoader: SeedAssetLoader,
    ): SeedExtensionInstaller = SeedExtensionInstaller(
        store = store,
        dataStore = dataStore,
        assets = assetLoader,
        stagingDir = File(context.cacheDir, "seed-extensions"),
    )

    @Provides
    @Singleton
    fun provideExtensionStore(
        @ApplicationContext context: Context,
        dao: InstalledExtensionDao,
        probe: ExtensionProbe,
        extensionSettingsRepository: ExtensionSettingsRepository,
    ): ExtensionStore = FileExtensionStore(
        File(context.filesDir, "extensions"),
        dao,
        probe,
        onInstalled = { manifest -> extensionSettingsRepository.migrateLegacyAbbBaseUrl(manifest) },
    )
}
