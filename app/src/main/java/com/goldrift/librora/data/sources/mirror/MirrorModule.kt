package com.goldrift.librora.data.sources.mirror

import android.content.Context
import com.goldrift.librora.core.network.HostRateLimiter
import com.goldrift.librora.core.network.SourceHttpClient
import com.goldrift.librora.core.network.SourceUrlValidator
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object MirrorModule {
    @Provides
    @Singleton
    fun provideSourceUrlValidator(): SourceUrlValidator = SourceUrlValidator()

    @Provides
    @Singleton
    fun provideHostRateLimiter(): HostRateLimiter = HostRateLimiter()

    @Provides
    @Singleton
    fun provideSourceHttpClient(
        validator: SourceUrlValidator,
        rateLimiter: HostRateLimiter,
    ): SourceHttpClient = SourceHttpClient(validator = validator, rateLimiter = rateLimiter)

    @Provides
    @Singleton
    fun provideSlumMirrorParser(validator: SourceUrlValidator): SlumMirrorParser =
        SlumMirrorParser(validator)

    @Provides
    @Singleton
    fun provideSlumMirrorStore(@ApplicationContext context: Context): SlumMirrorStore =
        FileSlumMirrorStore(File(context.filesDir, "slum_mirrors.txt"))

    @Provides
    @Singleton
    fun provideSlumMirrorCatalogue(
        client: SourceHttpClient,
        parser: SlumMirrorParser,
        store: SlumMirrorStore,
    ): SlumMirrorCatalogue = SlumMirrorCatalogue(client = client, parser = parser, store = store)
}
