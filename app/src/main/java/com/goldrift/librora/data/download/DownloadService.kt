package com.goldrift.librora.data.download

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.annotation.RequiresApi
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The `dataSync` foreground service that owns the active downloads. It is user initiated, the
 * Downloads screen stays the control surface, and Android's 6 h / 24 h dataSync quota can end it at
 * any moment, so every action it handles is durable on its own.
 */
@AndroidEntryPoint
class DownloadService : Service() {
    @Inject
    lateinit var runner: DownloadServiceRunner

    @Inject
    lateinit var notifications: DownloadNotifications

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val foreground = ServiceForeground()

    override fun onCreate() {
        super.onCreate()
        notifications.ensureChannel()
        runner.attach(foreground)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = DownloadServiceAction.from(intent?.action, intent?.getStringExtra(EXTRA_JOB_ID))
        if (action == null) {
            // An action this service does not know is refused; it must not crash or hold it open.
            stopSelf(startId)
            return START_NOT_STICKY
        }
        scope.launch { runCatching { runner.handle(action) } }
        return START_NOT_STICKY
    }

    /** The dataSync quota is spent: park the offsets, drop the foreground and end the service. */
    override fun onTimeout(startId: Int) = handleQuotaSpent()

    /** API 35 dispatches the exhausted type with the timeout; both overloads share one handler. */
    override fun onTimeout(startId: Int, fgsType: Int) = handleQuotaSpent()

    private fun handleQuotaSpent() {
        scope.launch {
            runCatching { runner.timeout() }
            stopSelf()
        }
    }

    override fun onDestroy() {
        runner.shutdown()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private inner class ServiceForeground : DownloadForeground {
        override fun start(notification: Notification): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return startOrRefuse(notification)
            enterForeground(notification)
            return true
        }

        override fun update(notification: Notification) {
            runCatching { enterForeground(notification) }
        }

        /** Nothing is left to run, so the notification goes and the service ends. */
        override fun stop() {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }

        private fun enterForeground(notification: Notification) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(FOREGROUND_NOTIFICATION_ID, notification, DATA_SYNC)
            } else {
                startForeground(FOREGROUND_NOTIFICATION_ID, notification)
            }
        }

        @RequiresApi(Build.VERSION_CODES.S)
        private fun startOrRefuse(notification: Notification): Boolean = try {
            startForeground(FOREGROUND_NOTIFICATION_ID, notification, DATA_SYNC)
            true
        } catch (refused: ForegroundServiceStartNotAllowedException) {
            // The quota is spent or the app is in the background: the job waits for a manual resume.
            false
        }
    }

    companion object {
        /** Its own id, so a job notification whose hashCode collides cannot replace it. */
        private const val FOREGROUND_NOTIFICATION_ID = 0x4C42

        const val EXTRA_JOB_ID = "com.goldrift.librora.extra.JOB_ID"

        private const val DATA_SYNC = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC

        fun intent(context: Context, action: String, jobId: String? = null): Intent =
            Intent(context, DownloadService::class.java).setAction(action).apply {
                jobId?.let { putExtra(EXTRA_JOB_ID, it) }
            }

        /**
         * The one path that asks for a foreground service: the user asked for a download. False
         * means the platform refused the start, which the spent dataSync quota and a background
         * start both do: the job stays queued and the Downloads screen offers Resume.
         */
        fun start(context: Context, jobId: String? = null): Boolean = try {
            context.startForegroundService(intent(context, DownloadServiceAction.ACTION_START, jobId))
            true
        } catch (refused: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException on API 31+, which extends this one.
            false
        }
    }
}
