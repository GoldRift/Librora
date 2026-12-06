package com.goldrift.librora.core.security

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object SecurityModule {
    @Provides
    @Singleton
    fun provideSecretCipher(): SecretCipher = AndroidKeystoreSecretCipher()

    @Provides
    @Singleton
    fun provideSecretStorage(@ApplicationContext context: Context): SecretStorage =
        SharedPreferencesSecretStorage(context)

    @Provides
    @Singleton
    fun provideTorBoxApiKeyStore(
        cipher: SecretCipher,
        storage: SecretStorage,
    ): TorBoxApiKeyStore = TorBoxApiKeyStore(cipher, storage)
}
