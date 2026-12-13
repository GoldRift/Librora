package com.goldrift.librora.domain.search

import com.goldrift.librora.data.sources.SourceRegistry
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers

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

        @Provides
        fun provideClearSearchCache(cache: SearchCache): ClearSearchCache =
            ClearSearchCache { cache.clear() }

        @Provides
        @Singleton
        fun provideSearchOrchestrator(
            registry: SourceRegistry,
            concurrencyGate: SearchConcurrencyGate,
            hostResolver: SearchHostResolver,
        ): SearchOrchestrator = SearchOrchestrator(
            registry = registry,
            concurrencyGate = concurrencyGate,
            hostResolver = hostResolver,
            workContext = Dispatchers.IO,
        )
    }
}
