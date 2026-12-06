package com.goldrift.librora.data.sources

import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds

@Module
@InstallIn(SingletonComponent::class)
abstract class SourceModule {
    // Declares the empty set so SourceRegistry can be injected before any adapter exists.
    // Each adapter module adds a @Binds @IntoSet binding later.
    @Multibinds
    abstract fun sourceAdapters(): Set<@JvmSuppressWildcards SourceAdapter>
}
