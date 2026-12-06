package com.goldrift.librora

import android.app.Application
import com.goldrift.librora.data.download.DownloadReconciler
import com.goldrift.librora.data.sources.mirror.SlumMirrorCatalogue
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@HiltAndroidApp
class LibroraApplication : Application() {
    @Inject
    lateinit var reconciler: DownloadReconciler

    @Inject
    lateinit var mirrorCatalogue: SlumMirrorCatalogue

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // Reconciliation repairs rows and `.part` files, so a failure must not cost the user the app.
        scope.launch { runCatching { reconciler.reconcile() } }
        // Otherwise the first search fetches the catalogue inside its ten-second source budget, and
        // an unreachable open-slum.org makes every scraped source refuse.
        scope.launch { runCatching { mirrorCatalogue.mirrors() } }
    }
}
