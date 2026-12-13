package com.goldrift.librora.data.download

import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import java.util.concurrent.TimeUnit

object DownloadReconcileSchedule {
    const val UNIQUE_WORK_NAME = "download-reconcile"
    const val INTERVAL_MINUTES = 15L
    val POLICY: ExistingPeriodicWorkPolicy = ExistingPeriodicWorkPolicy.KEEP

    fun periodicRequest(): PeriodicWorkRequest =
        PeriodicWorkRequestBuilder<DownloadReconcileWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES).build()
}
