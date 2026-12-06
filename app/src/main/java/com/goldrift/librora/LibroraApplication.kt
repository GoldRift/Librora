package com.goldrift.librora

import android.app.Application
import com.goldrift.librora.data.download.DownloadReconciler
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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // Reconciliation repairs rows and `.part` files, so a failure must not cost the user the app.
        scope.launch { runCatching { reconciler.reconcile() } }
    }
}
