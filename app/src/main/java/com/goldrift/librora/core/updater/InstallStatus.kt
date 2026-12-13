package com.goldrift.librora.core.updater

import android.content.pm.PackageInstaller
import com.goldrift.librora.core.security.Redactor
import com.goldrift.librora.data.settings.LibroraSettings
import kotlinx.coroutines.flow.first

sealed interface InstallStatusOutcome {
    data object PendingUserAction : InstallStatusOutcome
    data object Success : InstallStatusOutcome
    data class Failure(val message: String) : InstallStatusOutcome
}

fun mapInstallStatus(status: Int, message: String?): InstallStatusOutcome = when (status) {
    PackageInstaller.STATUS_PENDING_USER_ACTION -> InstallStatusOutcome.PendingUserAction
    PackageInstaller.STATUS_SUCCESS -> InstallStatusOutcome.Success
    PackageInstaller.STATUS_FAILURE,
    PackageInstaller.STATUS_FAILURE_BLOCKED,
    PackageInstaller.STATUS_FAILURE_ABORTED,
    PackageInstaller.STATUS_FAILURE_INVALID,
    PackageInstaller.STATUS_FAILURE_CONFLICT,
    PackageInstaller.STATUS_FAILURE_STORAGE,
    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE,
    PackageInstaller.STATUS_FAILURE_TIMEOUT,
    -> InstallStatusOutcome.Failure(
        message?.takeIf { it.isNotBlank() }?.let { Redactor.redactText(it) } ?: "Installation failed",
    )
    else -> InstallStatusOutcome.Failure("Installation failed")
}

suspend fun applyInstallStatusOutcome(outcome: InstallStatusOutcome, settings: LibroraSettings) {
    if (outcome != InstallStatusOutcome.Success) return
    val json = settings.snapshot.first().pendingUpdateManifestJson
    val parsed = json?.let { UpdateManifestParser.parse(it) }
    settings.setPendingUpdateManifestJson(null)
    if (parsed != null) {
        settings.setUpdateSeenVersionCode(parsed.versionCode)
    }
}
