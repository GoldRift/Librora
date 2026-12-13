package com.goldrift.librora.data.sources.zlibrary

import com.goldrift.librora.core.network.HostRateLimiter
import com.goldrift.librora.core.network.SourceUrlValidator
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class ZLibraryModule {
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
