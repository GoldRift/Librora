package com.goldrift.librora.core.updater

import android.content.Context
import android.os.Build
import com.goldrift.librora.data.settings.LibroraSettings
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object UpdaterModule {

    @Provides
    @Singleton
    fun provideUpdaterTransport(): UpdaterTransport = OkHttpUpdaterTransport()

    @Provides
    @Singleton
    fun provideInstalledVersionProvider(@ApplicationContext context: Context): InstalledVersionProvider =
        AndroidInstalledVersionProvider(context)

    @Provides
    @Singleton
    fun provideUpdateChecker(
        settings: LibroraSettings,
        transport: UpdaterTransport,
        installedVersionProvider: InstalledVersionProvider,
        clock: Clock,
    ): UpdateChecker = UpdateChecker(settings, transport, installedVersionProvider, clock)

    @Provides
    @Singleton
    fun providePackageInstallSessionPort(@ApplicationContext context: Context): PackageInstallSessionPort =
        AndroidPackageInstallSessionPort(context)

    @Provides
    @Singleton
    fun provideInstallPermissionProvider(@ApplicationContext context: Context): InstallPermissionProvider =
        AndroidInstallPermissionProvider(context)

    @Provides
    @Singleton
    fun provideApkInstaller(
        transport: UpdaterTransport,
        port: PackageInstallSessionPort,
        permissionProvider: InstallPermissionProvider,
    ): ApkInstaller = ApkInstaller(
        transport,
        port,
        permissionProvider,
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
    )
}
