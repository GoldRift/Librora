package com.goldrift.librora.data.sources.abb

import com.goldrift.librora.core.network.HostRateLimiter
import com.goldrift.librora.core.network.SourceHttpClient
import com.goldrift.librora.core.network.SourceUrlValidator
import com.goldrift.librora.data.settings.LibroraSettings
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class AbbClient

@Module
@InstallIn(SingletonComponent::class)
abstract class AbbModule {
    companion object {
        @Provides
        @Singleton
        @AbbClient
        fun provideAbbSourceHttpClient(
            validator: SourceUrlValidator,
            rateLimiter: HostRateLimiter,
        ): SourceHttpClient = AbbSourceHttpClient.create(validator = validator, rateLimiter = rateLimiter)

        // The base URL is a user setting, so it is read per operation instead of being captured once.
        @Provides
        @Singleton
        fun provideAbbBaseUrlProvider(settings: LibroraSettings): AbbBaseUrlProvider =
            AbbBaseUrlProvider { settings.abbBaseUrl.first() }
    }
}
