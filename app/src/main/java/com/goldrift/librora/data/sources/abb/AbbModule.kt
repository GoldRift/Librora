package com.goldrift.librora.data.sources.abb

import com.goldrift.librora.core.network.HostRateLimiter
import com.goldrift.librora.core.network.SourceHttpClient
import com.goldrift.librora.core.network.SourceUrlValidator
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class AbbClient

@Module
@InstallIn(SingletonComponent::class)
object AbbModule {
    @Provides
    @Singleton
    @AbbClient
    fun provideAbbSourceHttpClient(
        validator: SourceUrlValidator,
        rateLimiter: HostRateLimiter,
    ): SourceHttpClient = AbbSourceHttpClient.create(validator = validator, rateLimiter = rateLimiter)
}
