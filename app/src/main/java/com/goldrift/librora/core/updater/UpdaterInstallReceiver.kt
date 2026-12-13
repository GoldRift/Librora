package com.goldrift.librora.core.updater

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.widget.Toast
import com.goldrift.librora.data.settings.LibroraSettings
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class UpdaterInstallReceiver : BroadcastReceiver() {

    @Inject
    lateinit var settings: LibroraSettings

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(
            PackageInstaller.EXTRA_STATUS,
            PackageInstaller.STATUS_FAILURE,
        )
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        when (val outcome = mapInstallStatus(status, message)) {
            InstallStatusOutcome.PendingUserAction -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(confirm)
                }
            }
            InstallStatusOutcome.Success -> scope.launch {
                applyInstallStatusOutcome(outcome, settings)
            }
            is InstallStatusOutcome.Failure -> Toast.makeText(
                context,
                outcome.message,
                Toast.LENGTH_LONG,
            ).show()
        }
    }
}
