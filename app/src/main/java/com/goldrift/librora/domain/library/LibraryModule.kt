package com.goldrift.librora.domain.library

import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.data.download.DownloadController
import com.goldrift.librora.data.sources.SourceRegistry
import com.goldrift.librora.data.torbox.TorBoxJobManager
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class LibraryModule {
    @Binds
    abstract fun bindLibraryAdd(add: AddToLibrary): LibraryAdd

    companion object {
        // AddToLibrary carries a clock default that Dagger cannot supply, so the module builds it
        // the way DownloadModule builds DownloadController.
        @Provides
        @Singleton
        fun provideAddToLibrary(
            database: LibroraDatabase,
            assets: AssetMergeRepository,
            registry: SourceRegistry,
            downloads: DownloadController,
            torbox: TorBoxJobManager,
        ): AddToLibrary = AddToLibrary(
            database = database,
            assets = assets,
            registry = registry,
            downloads = downloads,
            torbox = torbox,
        )
    }
}
