package com.goldrift.librora.data.download

import android.content.Context
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.sources.SourceRegistry
import com.goldrift.librora.data.torbox.TorBoxClient
import com.goldrift.librora.data.torbox.TorBoxJobManager
import com.goldrift.librora.domain.library.AssetMergeRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DownloadModule {
    @Provides
    @Singleton
    fun provideDownloadFiles(@ApplicationContext context: Context): DownloadFiles =
        FileSystemDownloadFiles(partDirectory(context))

    @Provides
    @Singleton
    fun provideFreeSpaceProbe(@ApplicationContext context: Context): FreeSpaceProbe =
        FileSystemFreeSpaceProbe(partDirectory(context))

    @Provides
    @Singleton
    fun provideNetworkPolicy(@ApplicationContext context: Context): NetworkPolicy =
        AndroidNetworkPolicy(context)

    @Provides
    @Singleton
    fun provideStorageFolder(
        @ApplicationContext context: Context,
        settings: LibroraSettings,
    ): StorageFolder = AndroidStorageFolder(context.contentResolver, settings)

    @Provides
    @Singleton
    fun provideAndroidSafeDocumentWriter(
        @ApplicationContext context: Context,
        folder: StorageFolder,
    ): AndroidSafeDocumentWriter = AndroidSafeDocumentWriter(context.contentResolver, folder)

    @Provides
    @Singleton
    fun provideSafeDocumentWriter(writer: AndroidSafeDocumentWriter): SafeDocumentWriter = writer

    @Provides
    @Singleton
    fun provideDocumentProbe(writer: AndroidSafeDocumentWriter): DocumentProbe = writer

    @Provides
    @Singleton
    fun providePickedDocuments(@ApplicationContext context: Context): PickedDocuments =
        AndroidPickedDocuments(context.contentResolver)

    @Provides
    @Singleton
    fun provideCoverFetcher(): CoverFetcher = OkHttpCoverFetcher()

    @Provides
    @Singleton
    fun provideCoverDocumentStore(
        @ApplicationContext context: Context,
        folder: StorageFolder,
    ): CoverDocumentStore = AndroidCoverDocumentStore(context.contentResolver, folder)

    @Provides
    @Singleton
    fun provideCoverStore(
        fetcher: CoverFetcher,
        documents: CoverDocumentStore,
    ): CoverStore = DefaultCoverStore(fetcher, documents)

    @Provides
    @Singleton
    fun provideLibraryFileActions(@ApplicationContext context: Context): LibraryFileActions =
        AndroidLibraryFileActions(context)

    @Provides
    @Singleton
    fun provideDownloadTransport(): DownloadTransport = OkHttpDownloadTransport()

    @Provides
    @Singleton
    fun provideDownloadLinkRefresher(
        client: TorBoxClient,
        database: LibroraDatabase,
        registry: SourceRegistry,
    ): DownloadLinkRefresher = DispatchDownloadLinkRefresher(
        torbox = TorBoxDownloadLinkRefresher(client),
        http = SourceDownloadLinkRefresher(SourceDownloadResolver(database, registry)),
    )

    @Provides
    @Singleton
    fun provideDownloadEngine(
        database: LibroraDatabase,
        transport: DownloadTransport,
        files: DownloadFiles,
        writer: SafeDocumentWriter,
        refresher: DownloadLinkRefresher,
        freeSpace: FreeSpaceProbe,
        network: NetworkPolicy,
    ): DownloadEngine = DownloadEngine(
        database = database,
        transport = transport,
        files = files,
        writer = writer,
        refresher = refresher,
        freeSpace = freeSpace,
        network = network,
    )

    /** The task the service runs. It is unscoped: each service instance owns its own runs. */
    @Provides
    fun provideDownloadServiceRunner(
        database: LibroraDatabase,
        controller: DownloadController,
        engine: DownloadEngine,
        torbox: TorBoxJobManager,
        requests: DownloadRequestSource,
        settings: LibroraSettings,
        notifications: DownloadNotifications,
    ): DownloadServiceRunner = DownloadServiceRunner(
        database = database,
        controller = controller,
        engine = engine,
        torbox = torbox,
        requests = requests,
        settings = settings,
        notifications = notifications,
    )

    @Provides
    @Singleton
    fun provideDownloadRequestSource(
        client: TorBoxClient,
        database: LibroraDatabase,
        registry: SourceRegistry,
        torbox: TorBoxJobManager,
        assets: AssetMergeRepository,
    ): DownloadRequestSource = DispatchDownloadRequestSource(
        torbox = TorBoxDownloadRequestSource(client, database),
        http = SourceDownloadRequestSource(
            resolver = SourceDownloadResolver(database, registry),
            database = database,
            torbox = torbox,
            assets = assets,
        ),
    )

    @Provides
    @Singleton
    fun provideDownloadActionIntents(@ApplicationContext context: Context): DownloadActionIntents =
        DownloadServiceActionIntents(context)

    @Provides
    @Singleton
    fun provideDownloadServiceStarter(
        @ApplicationContext context: Context,
    ): DownloadServiceStarter = AndroidDownloadServiceStarter(context)

    @Provides
    @Singleton
    fun provideDownloadController(
        database: LibroraDatabase,
        settings: LibroraSettings,
        engine: DownloadEngine,
        files: DownloadFiles,
        notifications: DownloadNotifications,
    ): DownloadController = DownloadController(
        database = database,
        settings = settings,
        engine = engine,
        files = files,
        notifications = notifications,
    )

    @Provides
    fun provideClearCompletedDownloads(controller: DownloadController): ClearCompletedDownloads =
        ClearCompletedDownloads { controller.clearFinished() }

    @Provides
    @Singleton
    fun provideDownloadReconciler(
        database: LibroraDatabase,
        files: DownloadFiles,
        folder: StorageFolder,
        documents: DocumentProbe,
    ): DownloadReconciler = DownloadReconciler(
        database = database,
        files = files,
        folder = folder,
        documents = documents,
    )

    @Provides
    fun provideNow(): () -> Long = { System.currentTimeMillis() }

    private fun partDirectory(context: Context): File = File(context.filesDir, "downloads/parts")
}
