package com.goldrift.librora

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import androidx.work.WorkManager
import com.goldrift.librora.core.updater.UpdateChecker
import com.goldrift.librora.data.download.DownloadReconcileSchedule
import com.goldrift.librora.data.download.DownloadReconciler
import com.goldrift.librora.data.extensions.ExtensionUpdater
import com.goldrift.librora.BuildConfig
import com.goldrift.librora.data.extensions.DevExtensionLoader
import com.goldrift.librora.data.extensions.SeedExtensionInstaller
import com.goldrift.librora.data.settings.LibroraSettings
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@HiltAndroidApp
class LibroraApplication : Application(), Configuration.Provider {
    @Inject
    lateinit var reconciler: DownloadReconciler

    @Inject
    lateinit var updateChecker: UpdateChecker

    @Inject
    lateinit var settings: LibroraSettings

    @Inject
    lateinit var extensionUpdater: ExtensionUpdater

    @Inject
    lateinit var seedExtensionInstaller: SeedExtensionInstaller

    @Inject
    lateinit var devExtensionLoader: DevExtensionLoader

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // Reconciliation repairs rows and `.part` files, so a failure must not cost the user the app.
        scope.launch { runCatching { reconciler.reconcile() } }
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            DownloadReconcileSchedule.UNIQUE_WORK_NAME,
            DownloadReconcileSchedule.POLICY,
            DownloadReconcileSchedule.periodicRequest(),
        )
        scope.launch { runCatching { if (settings.automaticUpdateCheck.first()) updateChecker.check(manual = false) } }
        // Seed before the updater check so auto-update never races the first install.
        // Throttled to 6h inside ExtensionUpdater; a failure here must not cost the launch.
        scope.launch {
            runCatching { seedExtensionInstaller.installIfNeeded() }
            // Debug loop: a pushed dev folder wins over the seed on every launch, no signing.
            if (BuildConfig.DEBUG) {
                val devRoot = getExternalFilesDir("extensions-dev")
                if (devRoot != null) runCatching { devExtensionLoader.loadFrom(devRoot) }
            }
            runCatching { extensionUpdater.checkAll(manual = false) }
        }
    }
}
