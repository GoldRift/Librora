package com.goldrift.librora.data.sources

import com.goldrift.librora.data.sources.abb.AbbSourceAdapter
import com.goldrift.librora.data.sources.libgen.LibGenSourceAdapter
import com.goldrift.librora.data.sources.zlibrary.ZLibrarySourceAdapter
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object SourceModule {
    @Provides
    @Singleton
    fun provideLegacySourceAdapters(
        libgen: LibGenSourceAdapter,
        zlibrary: ZLibrarySourceAdapter,
        abb: AbbSourceAdapter,
    ): List<@JvmSuppressWildcards SourceAdapter> = listOf(libgen, zlibrary, abb)

    @Provides
    @Singleton
    fun provideSourceLabelProvider(registry: SourceRegistry): SourceLabelProvider =
        RegistrySourceLabelProvider(registry)
}
