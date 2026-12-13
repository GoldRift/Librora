package com.goldrift.librora.data.sources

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
    fun provideSourceLabelProvider(registry: SourceRegistry): SourceLabelProvider =
        RegistrySourceLabelProvider(registry)
}
