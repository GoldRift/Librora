package com.goldrift.librora.data.torbox

import com.goldrift.librora.core.security.TorBoxApiKeyStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object TorBoxModule {
    /**
     * The key is read on every call, never kept in a field: the user can clear it in Settings at any
     * moment, and with no key TorBox is not offered at all.
     */
    @Provides
    @Singleton
    fun provideTorBoxClient(apiKeyStore: TorBoxApiKeyStore): TorBoxClient =
        TorBoxClient(apiKey = { apiKeyStore.read() })

    @Provides
    @Singleton
    fun provideTorBoxKeyTester(): TorBoxKeyTester = DefaultTorBoxKeyTester()
}
