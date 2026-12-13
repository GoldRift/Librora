package com.goldrift.librora.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.goldrift.librora.core.security.Redactor
import com.goldrift.librora.core.security.TorBoxApiKeyStore
import com.goldrift.librora.data.download.ClearCompletedDownloads
import com.goldrift.librora.data.download.StorageFolder
import com.goldrift.librora.data.settings.AppearanceMode
import com.goldrift.librora.data.settings.BackupMode
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.settings.LibroraSettingsSnapshot
import com.goldrift.librora.data.torbox.TorBoxKeyTestResult
import com.goldrift.librora.data.torbox.TorBoxKeyTester
import com.goldrift.librora.domain.library.BackupExport
import com.goldrift.librora.domain.library.BackupExportException
import com.goldrift.librora.domain.library.BackupExportReport
import com.goldrift.librora.domain.library.BackupImport
import com.goldrift.librora.core.updater.ApkInstaller
import com.goldrift.librora.core.updater.InstallOutcome
import com.goldrift.librora.core.updater.InstallPermissionProvider
import com.goldrift.librora.core.updater.InstalledVersionProvider
import com.goldrift.librora.core.updater.UpdateCheckResult
import com.goldrift.librora.core.updater.UpdateChecker
import com.goldrift.librora.core.updater.UpdateManifest
import com.goldrift.librora.core.updater.UpdateManifestParser
import com.goldrift.librora.domain.search.ClearSearchCache
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

enum class SettingsFolderMessage { REFUSED }

data class SettingsUiState(
    val einkEnabled: Boolean = false,
    val einkGrayscaleCovers: Boolean = true,
    val appearanceMode: AppearanceMode = AppearanceMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val downloadConcurrency: Int = LibroraSettingsSnapshot().downloadConcurrency,
    val downloadWifiOnly: Boolean = false,
    val downloadFolderUri: String? = null,
    val hasTorBoxKey: Boolean = false,
    val folderAccessible: Boolean = false,
    val folderMessage: SettingsFolderMessage? = null,
    val torBoxKeyMessage: String? = null,
    val torBoxKeyTesting: Boolean = false,
    val backupMode: BackupMode = BackupMode.METADATA_ONLY,
    val backupExporting: Boolean = false,
    val backupImporting: Boolean = false,
    val backupReportLines: List<String> = emptyList(),
    val backupExportReport: BackupExportReport? = null,
    val backupFolderGateVisible: Boolean = false,
    val automaticUpdateCheck: Boolean = true,
    val updateSupported: Boolean = true,
    val installedVersionName: String = "",
    val pendingUpdate: UpdateManifest? = null,
    val updateChecking: Boolean = false,
    val updateMessage: String? = null,
    val updateDialogVisible: Boolean = false,
    val updateDownloading: Boolean = false,
    val updateProgressBytes: Long = 0,
    val updatePermissionMissing: Boolean = false,
)

private data class UpdateUiState(
    val checking: Boolean = false,
    val message: String? = null,
    val dialogVisible: Boolean = false,
    val downloading: Boolean = false,
    val progressBytes: Long = 0,
    val permissionMissing: Boolean = false,
)

private data class BackupUiState(
    val exporting: Boolean = false,
    val importing: Boolean = false,
    val lines: List<String> = emptyList(),
    val exportReport: BackupExportReport? = null,
    val folderGateVisible: Boolean = false,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: LibroraSettings,
    private val keyStore: TorBoxApiKeyStore,
    private val tester: TorBoxKeyTester,
    private val folder: StorageFolder,
    private val clearCompletedDownloads: ClearCompletedDownloads,
    private val clearSearchCache: ClearSearchCache,
    private val backupExport: BackupExport,
    private val backupImport: BackupImport,
    private val now: () -> Long,
    private val updateChecker: UpdateChecker,
    private val apkInstaller: ApkInstaller,
    private val installedVersionProvider: InstalledVersionProvider,
    private val installPermissionProvider: InstallPermissionProvider,
) : ViewModel() {

    private val revision = MutableStateFlow(0)
    private val folderMessageState = MutableStateFlow<SettingsFolderMessage?>(null)
    private val torBoxKeyMessageState = MutableStateFlow<String?>(null)
    private val torBoxKeyTestingState = MutableStateFlow(false)
    private val backupState = MutableStateFlow(BackupUiState())
    private val updateState = MutableStateFlow(UpdateUiState())
    private var installJob: Job? = null

    val state: StateFlow<SettingsUiState> = combine(
        settings.snapshot,
        keyStore.hasKey,
        combine(revision, folderMessageState, torBoxKeyMessageState, torBoxKeyTestingState) { _, folderMessage, keyMessage, testing ->
            Triple(folderMessage, keyMessage, testing)
        },
        backupState,
        updateState,
    ) { snapshot, hasKey, (folderMessage, keyMessage, testing), backup, update ->
        SettingsUiState(
            einkEnabled = snapshot.einkEnabled,
            einkGrayscaleCovers = snapshot.einkGrayscaleCovers,
            appearanceMode = snapshot.appearanceMode,
            dynamicColor = snapshot.dynamicColor,
            downloadConcurrency = snapshot.downloadConcurrency,
            downloadWifiOnly = snapshot.downloadWifiOnly,
            downloadFolderUri = snapshot.downloadFolderUri,
            hasTorBoxKey = hasKey,
            folderAccessible = folder.isAccessible(),
            folderMessage = folderMessage,
            torBoxKeyMessage = keyMessage,
            torBoxKeyTesting = testing,
            backupMode = snapshot.backupMode,
            backupExporting = backup.exporting,
            backupImporting = backup.importing,
            backupReportLines = backup.lines,
            backupExportReport = backup.exportReport,
            backupFolderGateVisible = backup.folderGateVisible,
            automaticUpdateCheck = snapshot.automaticUpdateCheck,
            updateSupported = installedVersionProvider.get().canSelfUpdate,
            installedVersionName = installedVersionProvider.get().versionName,
            pendingUpdate = snapshot.pendingUpdateManifestJson?.let { UpdateManifestParser.parse(it) }
                ?.takeIf { it.versionCode > installedVersionProvider.get().versionCode },
            updateChecking = update.checking,
            updateMessage = update.message,
            updateDialogVisible = update.dialogVisible,
            updateDownloading = update.downloading,
            updateProgressBytes = update.progressBytes,
            updatePermissionMissing = update.permissionMissing,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun setEinkEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.setEinkEnabled(enabled) }
    }

    fun setEinkGrayscaleCovers(value: Boolean) {
        viewModelScope.launch { settings.setEinkGrayscaleCovers(value) }
    }

    fun setAppearanceMode(mode: AppearanceMode) {
        viewModelScope.launch { settings.setAppearanceMode(mode) }
    }

    fun setDynamicColor(value: Boolean) {
        viewModelScope.launch { settings.setDynamicColor(value) }
    }

    fun setDownloadConcurrency(value: Int) {
        viewModelScope.launch { settings.setDownloadConcurrency(value) }
    }

    fun setDownloadWifiOnly(value: Boolean) {
        viewModelScope.launch { settings.setDownloadWifiOnly(value) }
    }

    fun testAndSaveTorBoxKey(candidate: String) {
        viewModelScope.launch {
            torBoxKeyTestingState.value = true
            try {
                when (val result = tester.test(candidate)) {
                    TorBoxKeyTestResult.Ok -> {
                        keyStore.save(candidate)
                        torBoxKeyMessageState.value = null
                    }

                    is TorBoxKeyTestResult.Refused -> torBoxKeyMessageState.value = result.message
                }
            } finally {
                torBoxKeyTestingState.value = false
            }
        }
    }

    fun clearTorBoxKey() {
        keyStore.clear()
        torBoxKeyMessageState.value = null
    }

    fun rememberFolder(treeUri: String) {
        viewModelScope.launch {
            val granted = folder.remember(treeUri)
            folderMessageState.value = if (granted) null else SettingsFolderMessage.REFUSED
            revision.value++
        }
    }

    fun dismissFolderMessage() {
        folderMessageState.value = null
    }

    fun clearCompleted() {
        viewModelScope.launch { clearCompletedDownloads.clearCompletedDownloads() }
    }

    fun clearSearchCache() {
        clearSearchCache.clearSearchCache()
    }

    fun setBackupMode(mode: BackupMode) {
        viewModelScope.launch { settings.setBackupMode(mode) }
    }

    fun exportBackup(output: OutputStream) {
        viewModelScope.launch {
            backupState.value = BackupUiState(exporting = true)
            try {
                val snapshot = settings.snapshot.first()
                val report = backupExport.export(output, snapshot.backupMode, snapshot)
                backupState.value = BackupUiState(lines = report.lines, exportReport = report)
            } catch (failure: BackupExportException) {
                backupState.value = BackupUiState(lines = listOf(Redactor.redactText(failure.message ?: failure.javaClass.simpleName)))
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                backupState.value = BackupUiState(lines = listOf(Redactor.redactText(failure.message ?: failure.javaClass.simpleName)))
            } finally {
                runCatching { output.close() }
                if (backupState.value.exporting) backupState.value = backupState.value.copy(exporting = false)
            }
        }
    }

    fun importBackup(input: InputStream) {
        viewModelScope.launch {
            backupState.value = BackupUiState(importing = true)
            try {
                val report = backupImport.import(input)
                backupState.value = BackupUiState(
                    lines = report.lines,
                    // Gate copy keys off the domain refusal line; the domain stays authoritative.
                    folderGateVisible = report.lines.any { it.contains("library folder is inaccessible") },
                )
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                backupState.value = BackupUiState(lines = listOf(Redactor.redactText(failure.message ?: failure.javaClass.simpleName)))
            } finally {
                runCatching { input.close() }
                if (backupState.value.importing) backupState.value = backupState.value.copy(importing = false)
            }
        }
    }

    fun reportBackupFailure(message: String) {
        backupState.value = BackupUiState(lines = listOf(Redactor.redactText(message)))
    }

    fun dismissBackupReport() {
        backupState.value = backupState.value.copy(lines = emptyList(), exportReport = null, folderGateVisible = false)
    }

    fun setAutomaticUpdateCheck(value: Boolean) {
        viewModelScope.launch { settings.setAutomaticUpdateCheck(value) }
    }

    fun checkForUpdate() {
        if (!installedVersionProvider.get().canSelfUpdate) return
        viewModelScope.launch {
            updateState.value = updateState.value.copy(checking = true, message = null)
            try {
                when (val result = updateChecker.check(manual = true)) {
                    is UpdateCheckResult.Failed -> updateState.value = updateState.value.copy(message = result.message)
                    else -> updateState.value = updateState.value.copy(message = null)
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                updateState.value = updateState.value.copy(checking = false)
            }
        }
    }

    fun openUpdateDialog() {
        val pending = state.value.pendingUpdate ?: return
        updateState.value = updateState.value.copy(
            dialogVisible = true,
            permissionMissing = !installPermissionProvider.canRequestPackageInstalls(),
        )
        viewModelScope.launch { settings.setUpdateSeenVersionCode(pending.versionCode) }
    }

    fun closeUpdateDialog() {
        if (updateState.value.downloading) installJob?.cancel()
        updateState.value = updateState.value.copy(dialogVisible = false, downloading = false, progressBytes = 0)
    }

    fun startUpdateDownload() {
        val pending = state.value.pendingUpdate ?: return
        if (updateState.value.permissionMissing) return
        if (installJob?.isActive == true) return
        installJob = viewModelScope.launch {
            updateState.value = updateState.value.copy(downloading = true, progressBytes = 0, message = null)
            try {
                when (val outcome = apkInstaller.install(pending) { bytes, _ ->
                    updateState.value = updateState.value.copy(progressBytes = bytes)
                }) {
                    InstallOutcome.Committed -> updateState.value =
                        updateState.value.copy(downloading = false, dialogVisible = false)
                    InstallOutcome.NeedsPermission -> updateState.value =
                        updateState.value.copy(permissionMissing = true, downloading = false)
                    is InstallOutcome.Failed -> updateState.value =
                        updateState.value.copy(message = outcome.message, downloading = false)
                }
            } catch (e: CancellationException) {
                updateState.value = updateState.value.copy(downloading = false, progressBytes = 0)
                throw e
            }
        }
    }

    fun cancelUpdateDownload() {
        installJob?.cancel()
    }
    fun suggestedBackupName(): String {
        val date = Instant.ofEpochMilli(now()).atZone(ZoneOffset.UTC).toLocalDate()
        return "librora-backup-${state.value.backupMode.storageValue}-$date.zip"
    }
}
