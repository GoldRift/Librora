package com.goldrift.librora.data.sources.libgen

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
abstract class LibGenModule {
    @Binds
    abstract fun bindLibGenMirrorSource(source: SlumLibGenMirrorSource): LibGenMirrorSource

    companion object {
        @Provides
        @Singleton
        fun provideLibGenHttpClientProvider(
            validator: SourceUrlValidator,
            rateLimiter: HostRateLimiter,
        ): LibGenHttpClientProvider =
            LibGenSourceHttpClientProvider(validator = validator, rateLimiter = rateLimiter)
    }
}
