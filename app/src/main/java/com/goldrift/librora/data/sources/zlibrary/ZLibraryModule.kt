package com.goldrift.librora.data.sources.zlibrary

import com.goldrift.librora.core.network.HostRateLimiter
import com.goldrift.librora.core.network.SourceUrlValidator
import com.goldrift.librora.data.sources.SourceAdapter
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class ZLibraryModule {
    @Binds
    @IntoSet
    abstract fun bindZLibrarySourceAdapter(adapter: ZLibrarySourceAdapter): SourceAdapter

    @Binds
    abstract fun bindZLibraryMirrorSource(source: SlumZLibraryMirrorSource): ZLibraryMirrorSource

    companion object {
        @Provides
        @Singleton
        fun provideZLibraryHttpClientProvider(
            validator: SourceUrlValidator,
            rateLimiter: HostRateLimiter,
        ): ZLibraryHttpClientProvider =
            ZLibrarySourceHttpClientProvider(validator = validator, rateLimiter = rateLimiter)
    }
}
