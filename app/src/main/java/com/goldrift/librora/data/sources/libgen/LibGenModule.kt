package com.goldrift.librora.data.sources.libgen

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
abstract class LibGenModule {
    @Binds
    @IntoSet
    abstract fun bindLibGenSourceAdapter(adapter: LibGenSourceAdapter): SourceAdapter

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
