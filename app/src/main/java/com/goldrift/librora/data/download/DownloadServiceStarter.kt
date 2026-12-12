package com.goldrift.librora.data.download

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/**
 * Starts the download foreground service. Returns false when the platform refuses the start;
 * callers ignore false (the job stays queued or paused, never marked failed by the caller).
 */
fun interface DownloadServiceStarter {
    fun start(jobId: String?): Boolean
}

class AndroidDownloadServiceStarter @Inject constructor(
    @ApplicationContext private val context: Context,
) : DownloadServiceStarter {
    override fun start(jobId: String?): Boolean = DownloadService.start(context, jobId)
}
