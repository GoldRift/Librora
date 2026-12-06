package com.goldrift.librora.domain.search

import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class SearchModule {
    @Binds
    abstract fun bindSearchHostResolver(resolver: SourceIdHostResolver): SearchHostResolver

    companion object {
        // Dagger cannot call the default-argument constructor, so the gate needs an explicit provider.
        @Provides
        @Singleton
        fun provideSearchConcurrencyGate(): SearchConcurrencyGate = SearchConcurrencyGate()

        @Provides
        @Singleton
        fun provideClock(): Clock = Clock.systemUTC()

        // Same reason as the gate: the cache constructor has default arguments.
        @Provides
        @Singleton
        fun provideSearchCache(clock: Clock): SearchCache = SearchCache(clock)
    }
}
