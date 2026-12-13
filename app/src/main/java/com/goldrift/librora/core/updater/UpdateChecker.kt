package com.goldrift.librora.core.updater

import com.goldrift.librora.core.security.Redactor
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.settings.LibroraSettingsSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.Clock

sealed interface UpdateCheckResult {
    data object Unsupported : UpdateCheckResult
    data object UpToDate : UpdateCheckResult
    data class UpdateAvailable(val manifest: UpdateManifest) : UpdateCheckResult
    data class Failed(val message: String) : UpdateCheckResult
}

class UpdateChecker(
    private val settings: LibroraSettings,
    private val transport: UpdaterTransport,
    private val installedVersionProvider: InstalledVersionProvider,
    private val clock: Clock,
) {

    val updateAvailable: Flow<Boolean> = settings.snapshot.map { snap ->
        val pending = snap.pendingUpdateManifestJson?.let { UpdateManifestParser.parse(it) }
        pending != null && pending.versionCode != snap.updateSeenVersionCode
    }

    suspend fun check(manual: Boolean): UpdateCheckResult {
        val installed = installedVersionProvider.get()
        if (!installed.canSelfUpdate) return UpdateCheckResult.Unsupported

        val snapshot = settings.snapshot.first()
        val now = clock.millis()
        if (!manual) {
            val last = snapshot.lastUpdateCheckAtMillis
            if (last != null && now - last < CHECK_INTERVAL_MILLIS) {
                return persistedPending(snapshot, installed.versionCode)
            }
        }

        var manifest: UpdateManifest? = null
        var failureMessage = "Update check failed"
        try {
            val fetch = transport.fetch(MANIFEST_URL)
            manifest = UpdateManifestParser.parse(String(fetch.bytes, Charsets.UTF_8))
            if (manifest == null) failureMessage = "Malformed update manifest"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failureMessage = e.message ?: "Update check failed"
        }

        settings.setLastUpdateCheckAtMillis(now)

        if (manifest != null) {
            return if (manifest.versionCode <= installed.versionCode) {
                settings.setPendingUpdateManifestJson(null)
                UpdateCheckResult.UpToDate
            } else {
                settings.setPendingUpdateManifestJson(UpdateManifestParser.toJson(manifest))
                UpdateCheckResult.UpdateAvailable(manifest)
            }
        }

        return if (!manual) {
            persistedPending(snapshot, installed.versionCode)
        } else {
            UpdateCheckResult.Failed(Redactor.redactText(failureMessage))
        }
    }

    private fun persistedPending(snapshot: LibroraSettingsSnapshot, installedVersionCode: Int): UpdateCheckResult {
        val pending = snapshot.pendingUpdateManifestJson?.let { UpdateManifestParser.parse(it) }
        return if (pending != null && pending.versionCode > installedVersionCode) {
            UpdateCheckResult.UpdateAvailable(pending)
        } else {
            UpdateCheckResult.UpToDate
        }
    }

    companion object {
        const val MANIFEST_URL = "https://github.com/GoldRift/Librora/releases/latest/download/latest.json"
        const val CHECK_INTERVAL_MILLIS = 24L * 60 * 60 * 1000
    }
}
