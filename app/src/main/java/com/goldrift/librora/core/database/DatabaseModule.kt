package com.goldrift.librora.core.database

import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideLibroraDatabase(@ApplicationContext context: Context): LibroraDatabase =
        Room.databaseBuilder(context, LibroraDatabase::class.java, LibroraDatabase.NAME)
            .addMigrations(
                LibroraDatabase.MIGRATION_1_2,
                LibroraDatabase.MIGRATION_2_3,
                LibroraDatabase.MIGRATION_3_4,
            )
            .build()

    @Provides
    fun provideWorkDao(database: LibroraDatabase): WorkDao = database.workDao()

    @Provides
    fun provideAssetDao(database: LibroraDatabase): AssetDao = database.assetDao()

    @Provides
    fun provideAssetSourceDao(database: LibroraDatabase): AssetSourceDao = database.assetSourceDao()

    @Provides
    fun provideDownloadJobDao(database: LibroraDatabase): DownloadJobDao = database.downloadJobDao()

    @Provides
    fun provideSourceStateDao(database: LibroraDatabase): SourceStateDao = database.sourceStateDao()

    @Provides
    fun provideSearchHistoryDao(database: LibroraDatabase): SearchHistoryDao =
        database.searchHistoryDao()

    @Provides
    fun provideTorBoxTorrentCacheDao(database: LibroraDatabase): TorBoxTorrentCacheDao =
        database.torBoxTorrentCacheDao()

    @Provides
    fun provideInstalledExtensionDao(database: LibroraDatabase): InstalledExtensionDao =
        database.installedExtensionDao()
}
