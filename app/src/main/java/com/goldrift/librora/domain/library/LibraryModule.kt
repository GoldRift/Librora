package com.goldrift.librora.domain.library

import android.content.Context
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.data.download.DocumentProbe
import com.goldrift.librora.data.download.DownloadController
import com.goldrift.librora.data.download.PickedDocuments
import com.goldrift.librora.data.download.SafeDocumentWriter
import com.goldrift.librora.data.sources.SourceRegistry
import com.goldrift.librora.data.torbox.TorBoxJobManager
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class LibraryModule {
    @Binds
    abstract fun bindLibraryAdd(add: AddToLibrary): LibraryAdd

    @Binds
    abstract fun bindLibraryImport(importer: LibraryImporter): LibraryImport

    @Binds
    abstract fun bindFolderClaim(importer: LibraryImporter): FolderClaim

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

        // LibraryImporter carries a temp-file factory Dagger cannot supply, so the module builds
        // it the same way it builds AddToLibrary above.
        @Provides
        @Singleton
        fun provideLibraryImporter(
            @ApplicationContext context: Context,
            database: LibroraDatabase,
            documents: PickedDocuments,
            writer: SafeDocumentWriter,
            probe: DocumentProbe,
        ): LibraryImporter {
            val importDir = File(context.filesDir, "imports").apply { mkdirs() }
            return LibraryImporter(
                database = database,
                documents = documents,
                writer = writer,
                probe = probe,
                tempFile = { File.createTempFile("import-", ".part", importDir) },
            )
        }
    }
}
