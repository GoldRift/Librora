package com.goldrift.librora

import android.app.Application
import com.goldrift.librora.core.updater.UpdateChecker
import com.goldrift.librora.data.download.DownloadReconciler
import com.goldrift.librora.data.extensions.ExtensionUpdater
import com.goldrift.librora.data.extensions.SeedExtensionInstaller
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.sources.mirror.SlumMirrorCatalogue
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@HiltAndroidApp
class LibroraApplication : Application() {
    @Inject
    lateinit var reconciler: DownloadReconciler

    @Inject
    lateinit var mirrorCatalogue: SlumMirrorCatalogue

    @Inject
    lateinit var updateChecker: UpdateChecker

    @Inject
    lateinit var settings: LibroraSettings

    @Inject
    lateinit var extensionUpdater: ExtensionUpdater

    @Inject
    lateinit var seedExtensionInstaller: SeedExtensionInstaller

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // Reconciliation repairs rows and `.part` files, so a failure must not cost the user the app.
        scope.launch { runCatching { reconciler.reconcile() } }
        // Otherwise the first search fetches the catalogue inside its ten-second source budget, and
        // an unreachable open-slum.org makes every scraped source refuse.
        scope.launch { runCatching { mirrorCatalogue.mirrors() } }
        scope.launch { runCatching { if (settings.automaticUpdateCheck.first()) updateChecker.check(manual = false) } }
        // Seed before the updater check so auto-update never races the first install.
        // Throttled to 6h inside ExtensionUpdater; a failure here must not cost the launch.
        scope.launch {
            runCatching { seedExtensionInstaller.installIfNeeded() }
            runCatching { extensionUpdater.checkAll(manual = false) }
        }
    }
}
