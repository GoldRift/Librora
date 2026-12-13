package com.goldrift.librora.data.extensions

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.goldrift.librora.core.database.InstalledExtensionDao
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
