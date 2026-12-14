package com.goldrift.librora.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.goldrift.librora.BuildConfig
import com.goldrift.librora.R
import com.goldrift.librora.core.design.LibroraAlertDialog
import com.goldrift.librora.core.design.LibroraBadgeShape
import com.goldrift.librora.core.design.LibroraDialogTextButton
import com.goldrift.librora.core.design.LibroraDimens
import com.goldrift.librora.core.design.LibroraIcons
import com.goldrift.librora.core.design.LibroraOutlinedButton
import com.goldrift.librora.core.design.LibroraScreen
import com.goldrift.librora.core.design.LibroraSectionHeader
import com.goldrift.librora.core.design.LibroraSegmentedGroup
import com.goldrift.librora.core.design.LibroraSegmentedRow
import com.goldrift.librora.core.design.LibroraShapeBadge
import com.goldrift.librora.core.design.LibroraSwitch
import com.goldrift.librora.core.design.LibroraTheme
import com.goldrift.librora.core.design.LocalEinkEnabled
import com.goldrift.librora.core.design.libroraSegmentedItemColors
import com.goldrift.librora.data.settings.AppearanceMode
import com.goldrift.librora.data.settings.BackupMode
import com.goldrift.librora.ui.eink.EinkToggle
import com.goldrift.librora.ui.sources.SourcesActions
import com.goldrift.librora.ui.sources.SourcesSection
import com.goldrift.librora.ui.sources.SourcesUiState
import com.goldrift.librora.ui.sources.SourcesViewModel
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun SettingsRoute(
    viewModel: SettingsViewModel,
    sourcesViewModel: SourcesViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val sourcesState by sourcesViewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { viewModel.rememberFolder(it.toString()) }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            val stream = runCatching { context.contentResolver.openOutputStream(uri) }.getOrNull()
            if (stream != null) {
                viewModel.exportBackup(stream)
            } else {
                viewModel.reportBackupFailure(context.getString(R.string.settings_backup_export_failed))
            }
        }
    }
    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }
    val installSettingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        pendingImportUri = uri
    }
    SettingsScreen(
        state = state,
        onEinkChange = viewModel::setEinkEnabled,
        onEinkGrayscaleCoversChange = viewModel::setEinkGrayscaleCovers,
        onAppearanceModeChange = viewModel::setAppearanceMode,
        onDynamicColorChange = viewModel::setDynamicColor,
        onDownloadConcurrencyChange = viewModel::setDownloadConcurrency,
        onDownloadWifiOnlyChange = viewModel::setDownloadWifiOnly,
        onPickFolder = { folderPicker.launch(null) },
        onTestAndSaveTorBoxKey = viewModel::testAndSaveTorBoxKey,
        onClearTorBoxKey = viewModel::clearTorBoxKey,
        onClearCompleted = viewModel::clearCompleted,
        onClearSearchCache = viewModel::clearSearchCache,
        onDismissFolderMessage = viewModel::dismissFolderMessage,
        onBackupModeChange = viewModel::setBackupMode,
        onExportBackup = { exportLauncher.launch(viewModel.suggestedBackupName()) },
        onImportBackup = { importLauncher.launch(arrayOf("application/zip")) },
        importConfirmVisible = pendingImportUri != null,
        onConfirmImport = {
            val uri = pendingImportUri
            pendingImportUri = null
            if (uri != null) {
                val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
                if (stream != null) {
                    viewModel.importBackup(stream)
                } else {
                    viewModel.reportBackupFailure(context.getString(R.string.settings_backup_import_failed))
                }
            }
        },
        onCancelImport = { pendingImportUri = null },
        onDismissBackupReport = viewModel::dismissBackupReport,
        onAutomaticUpdateCheckChange = viewModel::setAutomaticUpdateCheck,
        onCheckForUpdate = viewModel::checkForUpdate,
        onOpenUpdateDialog = viewModel::openUpdateDialog,
        onCloseUpdateDialog = viewModel::closeUpdateDialog,
        onDownloadUpdate = viewModel::startUpdateDownload,
        onCancelUpdateDownload = viewModel::cancelUpdateDownload,
        onOpenInstallPermissionSettings = {
            installSettingsLauncher.launch(
                Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName)),
            )
        },
        sourcesState = sourcesState,
        sourcesActions = SourcesActions(
            onRepoUrlChange = sourcesViewModel::onRepoUrlChange,
            onAddRepo = sourcesViewModel::addRepo,
            onRemoveRepo = sourcesViewModel::removeRepo,
            onRefreshNow = sourcesViewModel::refreshNow,
            onConfirmPendingKey = sourcesViewModel::confirmPendingKey,
            onDismissPendingKey = sourcesViewModel::dismissPendingKey,
            onToggleEnabled = sourcesViewModel::toggleEnabled,
            onSetSetting = sourcesViewModel::setSourceSetting,
            onRequestRemove = sourcesViewModel::requestRemove,
            onConfirmRemove = sourcesViewModel::confirmRemove,
            onCancelRemove = sourcesViewModel::cancelRemove,
            onRollback = sourcesViewModel::rollback,
        ),
        onBack = onBack,
        modifier = modifier,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onEinkChange: (Boolean) -> Unit,
    onEinkGrayscaleCoversChange: (Boolean) -> Unit,
    onAppearanceModeChange: (AppearanceMode) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onDownloadConcurrencyChange: (Int) -> Unit,
    onDownloadWifiOnlyChange: (Boolean) -> Unit,
    onPickFolder: () -> Unit,
    onTestAndSaveTorBoxKey: (String) -> Unit,
    onClearTorBoxKey: () -> Unit,
    onClearCompleted: () -> Unit,
    onClearSearchCache: () -> Unit,
    onDismissFolderMessage: () -> Unit,
    onBackupModeChange: (BackupMode) -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    importConfirmVisible: Boolean,
    onConfirmImport: () -> Unit,
    onCancelImport: () -> Unit,
    onDismissBackupReport: () -> Unit,
    onAutomaticUpdateCheckChange: (Boolean) -> Unit,
    onCheckForUpdate: () -> Unit,
    onOpenUpdateDialog: () -> Unit,
    onCloseUpdateDialog: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onCancelUpdateDownload: () -> Unit,
    onOpenInstallPermissionSettings: () -> Unit,
    sourcesState: SourcesUiState,
    sourcesActions: SourcesActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showClearKey by remember { mutableStateOf(false) }
    var showSources by remember { mutableStateOf(false) }
    var showLicenses by remember { mutableStateOf(false) }
    var cacheCleared by remember { mutableStateOf(false) }
    var finishedCleared by remember { mutableStateOf(false) }
    LaunchedEffect(cacheCleared) {
        if (cacheCleared) {
            delay(3_000)
            cacheCleared = false
        }
    }
    LaunchedEffect(finishedCleared) {
        if (finishedCleared) {
            delay(3_000)
            finishedCleared = false
        }
    }

    LibroraScreen(
        title = stringResource(R.string.settings_title),
        modifier = modifier,
        onBack = onBack,
    ) {
        // TorBox
        LibroraSectionHeader(title = stringResource(R.string.settings_torbox_section))
        if (state.hasTorBoxKey) {
            LibroraSegmentedGroup {
                LibroraSegmentedRow(
                    index = 0,
                    count = 1,
                    headline = stringResource(R.string.settings_torbox_saved),
                )
            }
            Spacer(Modifier.height(12.dp))
            LibroraOutlinedButton(
                text = stringResource(R.string.settings_torbox_clear),
                onClick = { showClearKey = true },
            )
        } else {
            TorBoxKeyEntry(
                torBoxKeyMessage = state.torBoxKeyMessage,
                testing = state.torBoxKeyTesting,
                onTestAndSave = onTestAndSaveTorBoxKey,
            )
        }

        Spacer(Modifier.height(LibroraDimens.SectionSpacing))

        // Downloads
        LibroraSectionHeader(title = stringResource(R.string.settings_downloads_section))
        LibroraSegmentedGroup {
            SettingsChoiceGroupRow(
                index = 0,
                count = 3,
                label = stringResource(R.string.settings_download_concurrency_label),
                options = listOf(1, 2, 3).map { it.toString() },
                selectedIndex = listOf(1, 2, 3).indexOf(state.downloadConcurrency).coerceAtLeast(0),
                enabled = true,
                onSelect = { onDownloadConcurrencyChange(listOf(1, 2, 3)[it]) },
            )
            SettingsSwitchRow(
                index = 1,
                count = 3,
                headline = stringResource(R.string.settings_download_wifi_only_label),
                supporting = stringResource(R.string.settings_download_wifi_only_description),
                checked = state.downloadWifiOnly,
                enabled = true,
                onCheckedChange = onDownloadWifiOnlyChange,
            )
            LibroraSegmentedRow(
                index = 2,
                count = 3,
                headline = stringResource(R.string.settings_download_folder_label),
                supporting = stringResource(
                    if (state.folderAccessible) R.string.settings_download_folder_accessible
                    else if (state.downloadFolderUri != null) R.string.settings_download_folder_not_accessible
                    else R.string.settings_download_folder_not_chosen,
                ),
            )
        }
        Spacer(Modifier.height(12.dp))
        LibroraOutlinedButton(
            text = stringResource(
                if (state.downloadFolderUri == null) R.string.settings_download_choose_folder
                else R.string.settings_download_change_folder,
            ),
            onClick = onPickFolder,
        )
        if (state.folderMessage == SettingsFolderMessage.REFUSED) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.settings_download_folder_refused),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.height(12.dp))
        LibroraSegmentedGroup {
            LibroraSegmentedRow(
                index = 0,
                count = 1,
                headline = stringResource(R.string.downloads_clear_finished),
                supporting = if (finishedCleared) stringResource(R.string.settings_clear_finished_cleared) else null,
                trailingContent = { SettingsChevron() },
                onClick = {
                    onClearCompleted()
                    finishedCleared = true
                },
            )
        }

        Spacer(Modifier.height(LibroraDimens.SectionSpacing))

        // Backup
        LibroraSectionHeader(title = stringResource(R.string.settings_backup_section))
        val backupBusy = state.backupExporting || state.backupImporting
        val backupModes = listOf(BackupMode.METADATA_ONLY, BackupMode.FILES_ONLY, BackupMode.BOTH)
        LibroraSegmentedGroup {
            SettingsChoiceGroupRow(
                index = 0,
                count = 1,
                label = null,
                options = listOf(
                    stringResource(R.string.settings_backup_mode_metadata_only),
                    stringResource(R.string.settings_backup_mode_files_only),
                    stringResource(R.string.settings_backup_mode_both),
                ),
                selectedIndex = backupModes.indexOf(state.backupMode).coerceAtLeast(0),
                enabled = !backupBusy,
                onSelect = { onBackupModeChange(backupModes[it]) },
                wrapInEink = true,
            )
        }
        Spacer(Modifier.height(12.dp))
        SettingsActionButton(
            text = stringResource(if (state.backupExporting) R.string.settings_backup_exporting else R.string.settings_backup_export),
            enabled = !backupBusy,
            onClick = onExportBackup,
        )
        Spacer(Modifier.height(12.dp))
        SettingsOutlinedActionButton(
            text = stringResource(if (state.backupImporting) R.string.settings_backup_importing else R.string.settings_backup_import),
            enabled = !backupBusy,
            onClick = onImportBackup,
        )
        if (state.backupReportLines.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            SettingsBackupReportBlock(
                lines = state.backupReportLines,
                folderGateVisible = state.backupFolderGateVisible,
                onDismiss = onDismissBackupReport,
            )
        }

        Spacer(Modifier.height(LibroraDimens.SectionSpacing))

        // Updates
        LibroraSectionHeader(title = stringResource(R.string.settings_updates_section))
        if (!state.updateSupported) {
            LibroraSegmentedGroup {
                LibroraSegmentedRow(
                    index = 0,
                    count = 1,
                    headline = stringResource(R.string.settings_updates_not_supported),
                )
            }
        } else {
            val pending = state.pendingUpdate
            LibroraSegmentedGroup {
                SettingsSwitchRow(
                    index = 0,
                    count = if (pending != null) 3 else 2,
                    headline = stringResource(R.string.settings_updates_automatic_label),
                    supporting = stringResource(R.string.settings_updates_automatic_description),
                    checked = state.automaticUpdateCheck,
                    enabled = true,
                    onCheckedChange = onAutomaticUpdateCheckChange,
                )
                LibroraSegmentedRow(
                    index = 1,
                    count = if (pending != null) 3 else 2,
                    headline = stringResource(R.string.settings_updates_installed_version, state.installedVersionName),
                )
                if (pending != null) {
                    LibroraSegmentedRow(
                        index = 2,
                        count = 3,
                        headline = stringResource(R.string.settings_updates_available),
                        supporting = stringResource(R.string.settings_updates_available_version, pending.version),
                        trailingContent = { SettingsChevron() },
                        onClick = onOpenUpdateDialog,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            SettingsActionButton(
                text = stringResource(if (state.updateChecking) R.string.settings_updates_checking else R.string.settings_updates_check_now),
                enabled = !state.updateChecking && !state.updateDownloading,
                onClick = onCheckForUpdate,
            )
            if (state.updateMessage != null) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = state.updateMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        Spacer(Modifier.height(LibroraDimens.SectionSpacing))

        SourcesSection(state = sourcesState, actions = sourcesActions)
        Spacer(Modifier.height(LibroraDimens.SectionSpacing))

        // Display
        LibroraSectionHeader(title = stringResource(R.string.settings_display_section))
        val appearanceEnabled = !state.einkEnabled
        val appearanceModes = listOf(AppearanceMode.LIGHT, AppearanceMode.DARK, AppearanceMode.SYSTEM)
        LibroraSegmentedGroup {
            EinkToggle(enabled = state.einkEnabled, onEnabledChange = onEinkChange, index = 0, count = 4)
            SettingsSwitchRow(
                index = 1,
                count = 4,
                headline = stringResource(R.string.settings_eink_grayscale_covers_label),
                supporting = stringResource(R.string.settings_eink_grayscale_covers_description),
                checked = state.einkGrayscaleCovers,
                enabled = state.einkEnabled,
                onCheckedChange = onEinkGrayscaleCoversChange,
                switchModifier = Modifier.testTag("settings_eink_grayscale_covers_switch"),
            )
            SettingsChoiceGroupRow(
                index = 2,
                count = 4,
                label = stringResource(R.string.settings_appearance_label),
                options = listOf(
                    stringResource(R.string.settings_appearance_light),
                    stringResource(R.string.settings_appearance_dark),
                    stringResource(R.string.settings_appearance_system),
                ),
                selectedIndex = appearanceModes.indexOf(state.appearanceMode).coerceAtLeast(0),
                enabled = appearanceEnabled,
                onSelect = { onAppearanceModeChange(appearanceModes[it]) },
            )
            SettingsSwitchRow(
                index = 3,
                count = 4,
                headline = stringResource(R.string.settings_dynamic_color_label),
                supporting = stringResource(R.string.settings_dynamic_color_description),
                checked = state.dynamicColor,
                enabled = appearanceEnabled,
                onCheckedChange = onDynamicColorChange,
                switchModifier = Modifier.testTag("settings_dynamic_color_switch"),
            )
        }

        Spacer(Modifier.height(LibroraDimens.SectionSpacing))

        // Advanced
        LibroraSectionHeader(title = stringResource(R.string.settings_advanced_section))
        LibroraSegmentedGroup {
            LibroraSegmentedRow(
                index = 0,
                count = 1,
                headline = stringResource(R.string.settings_clear_search_cache_label),
                supporting = if (cacheCleared) stringResource(R.string.settings_clear_search_cache_cleared) else null,
                trailingContent = { SettingsChevron() },
                onClick = {
                    onClearSearchCache()
                    cacheCleared = true
                },
            )
        }

        Spacer(Modifier.height(LibroraDimens.SectionSpacing))

        // About
        LibroraSectionHeader(title = stringResource(R.string.settings_about_section))
        LibroraSegmentedGroup {
            LibroraSegmentedRow(
                index = 0,
                count = 4,
                headline = stringResource(R.string.settings_version_label),
                supporting = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            )
            LibroraSegmentedRow(
                index = 1,
                count = 4,
                headline = stringResource(R.string.legal_notice_title),
                supporting = stringResource(R.string.legal_notice_body),
                leadingContent = {
                    LibroraShapeBadge(
                        icon = LibroraIcons.Shield,
                        badgeShape = LibroraBadgeShape.Arch,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                },
            )
            LibroraSegmentedRow(
                index = 2,
                count = 4,
                headline = stringResource(R.string.settings_sources_row),
                trailingContent = { SettingsChevron() },
                onClick = { showSources = true },
            )
            LibroraSegmentedRow(
                index = 3,
                count = 4,
                headline = stringResource(R.string.settings_licenses_row),
                trailingContent = { SettingsChevron() },
                onClick = { showLicenses = true },
            )
        }
    }

    if (showClearKey) {
        LibroraAlertDialog(
            onDismissRequest = { showClearKey = false },
            title = { Text(text = stringResource(R.string.settings_torbox_clear_title)) },
            text = { Text(text = stringResource(R.string.settings_torbox_clear_body)) },
            confirmButton = {
                LibroraDialogTextButton(onClick = {
                    onClearTorBoxKey()
                    showClearKey = false
                }) { Text(text = stringResource(R.string.settings_torbox_clear_confirm)) }
            },
            dismissButton = {
                LibroraDialogTextButton(onClick = { showClearKey = false }) {
                    Text(text = stringResource(R.string.settings_torbox_clear_cancel))
                }
            },
        )
    }

    if (importConfirmVisible) {
        LibroraAlertDialog(
            onDismissRequest = onCancelImport,
            title = { Text(text = stringResource(R.string.settings_backup_import_confirm_title)) },
            text = { Text(text = stringResource(R.string.settings_backup_import_confirm_body)) },
            confirmButton = {
                LibroraDialogTextButton(onClick = onConfirmImport) {
                    Text(text = stringResource(R.string.settings_backup_import_confirm_action))
                }
            },
            dismissButton = {
                LibroraDialogTextButton(onClick = onCancelImport) {
                    Text(text = stringResource(R.string.settings_torbox_clear_cancel))
                }
            },
        )
    }

    if (showSources) {
        LibroraAlertDialog(
            onDismissRequest = { showSources = false },
            title = { Text(text = stringResource(R.string.settings_sources_row)) },
            text = { Text(text = stringResource(R.string.settings_sources_body)) },
            confirmButton = {
                LibroraDialogTextButton(onClick = { showSources = false }) {
                    Text(text = stringResource(R.string.settings_close))
                }
            },
        )
    }

    if (showLicenses) {
        LibroraAlertDialog(
            onDismissRequest = { showLicenses = false },
            title = { Text(text = stringResource(R.string.settings_licenses_title)) },
            text = {
                Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                    Text(text = stringResource(R.string.settings_licenses_body))
                }
            },
            confirmButton = {
                LibroraDialogTextButton(onClick = { showLicenses = false }) {
                    Text(text = stringResource(R.string.settings_close))
                }
            },
        )
    }
    SettingsUpdateDialog(
        state = state,
        onCloseUpdateDialog = onCloseUpdateDialog,
        onDownloadUpdate = onDownloadUpdate,
        onCancelUpdateDownload = onCancelUpdateDownload,
        onOpenInstallPermissionSettings = onOpenInstallPermissionSettings,
    )
}

@Composable
private fun SettingsUpdateDialog(
    state: SettingsUiState,
    onCloseUpdateDialog: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onCancelUpdateDownload: () -> Unit,
    onOpenInstallPermissionSettings: () -> Unit,
) {
    val pending = state.pendingUpdate
    if (!state.updateDialogVisible || pending == null) return
    val percent = if (pending.apkSize > 0) {
        (state.updateProgressBytes * 100 / pending.apkSize).toInt().coerceIn(0, 100)
    } else {
        0
    }
    LibroraAlertDialog(
        onDismissRequest = onCloseUpdateDialog,
        title = { Text(text = stringResource(R.string.settings_updates_dialog_title, pending.version)) },
        text = {
            Column(
                Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(text = stringResource(R.string.settings_updates_dialog_size, formatUpdateSize(pending.apkSize)))
                if (pending.notes.isNotBlank()) {
                    Text(text = pending.notes)
                }
                if (state.updatePermissionMissing) {
                    Text(text = stringResource(R.string.settings_updates_permission_body))
                }
                if (state.updateDownloading) {
                    if (LocalEinkEnabled.current) {
                        Text(text = stringResource(R.string.progress_percent, percent))
                    } else {
                        LinearProgressIndicator(
                            progress = { percent / 100f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(text = stringResource(R.string.progress_percent, percent))
                    }
                }
                if (state.updateMessage != null) {
                    Text(
                        text = state.updateMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            if (state.updatePermissionMissing) {
                LibroraDialogTextButton(onClick = onOpenInstallPermissionSettings) {
                    Text(text = stringResource(R.string.settings_updates_open_install_settings))
                }
            } else {
                LibroraDialogTextButton(onClick = onDownloadUpdate, enabled = !state.updateDownloading) {
                    Text(text = stringResource(R.string.settings_updates_download_install))
                }
            }
        },
        dismissButton = {
            LibroraDialogTextButton(
                onClick = if (state.updateDownloading) onCancelUpdateDownload else onCloseUpdateDialog,
            ) {
                Text(text = stringResource(R.string.settings_torbox_clear_cancel))
            }
        },
    )
}

internal fun formatUpdateSize(bytes: Long): String =
    if (bytes >= 1024L * 1024L) {
        String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
    } else {
        String.format(Locale.US, "%d KB", bytes / 1024L)
    }

@Composable
private fun SettingsBackupReportBlock(
    lines: List<String>,
    folderGateVisible: Boolean,
    onDismiss: () -> Unit,
) {
    val eink = LocalEinkEnabled.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = if (eink) MaterialTheme.shapes.small else MaterialTheme.shapes.large,
        color = if (eink) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (eink) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSecondaryContainer,
        border = if (eink) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            lines.forEach { line ->
                Text(text = line, style = MaterialTheme.typography.bodyMedium)
            }
            if (folderGateVisible) {
                Text(
                    text = stringResource(R.string.settings_backup_folder_gate),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = LibroraDimens.MinTapTarget),
            ) {
                Text(text = stringResource(R.string.settings_dismiss))
            }
        }
    }
}

@Composable
internal fun TorBoxKeyEntry(
    torBoxKeyMessage: String?,
    testing: Boolean,
    onTestAndSave: (String) -> Unit,
) {
    var candidate by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = candidate,
        onValueChange = { candidate = it },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(text = stringResource(R.string.settings_torbox_api_key_label)) },
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        singleLine = true,
        trailingIcon = {
            TextButton(onClick = { shown = !shown }) {
                Text(
                    text = stringResource(if (shown) R.string.settings_torbox_hide_key else R.string.settings_torbox_show_key),
                )
            }
        },
    )
    if (torBoxKeyMessage != null) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = torBoxKeyMessage,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
    Spacer(Modifier.height(12.dp))
    SettingsActionButton(
        text = stringResource(if (testing) R.string.settings_torbox_testing else R.string.settings_torbox_test_and_save),
        enabled = candidate.isNotBlank() && !testing,
        onClick = { onTestAndSave(candidate) },
    )
}

@Composable
private fun SettingsOutlinedActionButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    if (LocalEinkEnabled.current) {
        val disabledColor = Color(0xFF767676)
        Surface(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = LibroraDimens.MinTapTarget),
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.background,
            contentColor = if (enabled) MaterialTheme.colorScheme.onBackground else disabledColor,
            border = BorderStroke(1.dp, if (enabled) MaterialTheme.colorScheme.outline else disabledColor),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), contentAlignment = Alignment.Center) {
                Text(text = text, style = MaterialTheme.typography.labelLarge)
            }
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = LibroraDimens.MinTapTarget),
        ) { Text(text = text) }
    }
}

@Composable
private fun SettingsActionButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    if (LocalEinkEnabled.current) {
        val disabledColor = Color(0xFF767676)
        Surface(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = LibroraDimens.MinTapTarget),
            shape = MaterialTheme.shapes.small,
            color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.background,
            contentColor = if (enabled) MaterialTheme.colorScheme.onPrimary else disabledColor,
            border = if (enabled) null else BorderStroke(1.dp, disabledColor),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), contentAlignment = Alignment.Center) {
                Text(text = text, style = MaterialTheme.typography.labelLarge)
            }
        }
    } else {
        Button(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = LibroraDimens.MinTapTarget),
        ) { Text(text = text) }
    }
}

@Composable
private fun SettingsSwitchRow(
    index: Int,
    count: Int,
    headline: String,
    supporting: String?,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    switchModifier: Modifier = Modifier,
) {
    LibroraSegmentedRow(
        index = index,
        count = count,
        headline = headline,
        supporting = supporting,
        onClick = if (enabled) ({ onCheckedChange(!checked) }) else null,
        trailingContent = {
            LibroraSwitch(
                checked = checked,
                onCheckedChange = { if (enabled) onCheckedChange(it) },
                enabled = enabled,
                modifier = switchModifier,
            )
        },
    )
}

@Composable
private fun SettingsChevron() {
    Icon(
        imageVector = LibroraIcons.ChevronRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
private fun SettingsChoiceGroupRow(
    index: Int,
    count: Int,
    label: String?,
    options: List<String>,
    selectedIndex: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
    wrapInEink: Boolean = false,
) {
    if (LocalEinkEnabled.current) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (index > 0) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 1.dp)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (label != null) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (enabled) MaterialTheme.colorScheme.onBackground else Color(0xFF767676),
                    )
                }
                if (wrapInEink) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        options.forEachIndexed { idx, text ->
                            SettingsChoiceChip(
                                text = text,
                                selected = idx == selectedIndex,
                                enabled = enabled,
                                onClick = { onSelect(idx) },
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        options.forEachIndexed { idx, text ->
                            SettingsChoiceChip(
                                text = text,
                                selected = idx == selectedIndex,
                                enabled = enabled,
                                onClick = { onSelect(idx) },
                            )
                        }
                    }
                }
            }
        }
        return
    }

    SegmentedListItem(
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        colors = libroraSegmentedItemColors(),
        modifier = Modifier.fillMaxWidth(),
        content = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (label != null) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.titleMediumEmphasized,
                    )
                    Spacer(Modifier.height(10.dp))
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                ) {
                    options.forEachIndexed { idx, text ->
                        val checked = idx == selectedIndex
                        ToggleButton(
                            checked = checked,
                            onCheckedChange = { if (it) onSelect(idx) },
                            enabled = enabled,
                            shapes = when (idx) {
                                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                            },
                            colors = ToggleButtonDefaults.colors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .semantics { role = Role.RadioButton },
                        ) {
                            Text(
                                text = text,
                                style = MaterialTheme.typography.labelMedium,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun SettingsChoiceChip(
    text: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    if (LocalEinkEnabled.current) {
        val disabledColor = Color(0xFF767676)
        val containerColor = when {
            !enabled -> MaterialTheme.colorScheme.background
            selected -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.background
        }
        val contentColor = when {
            !enabled -> disabledColor
            selected -> MaterialTheme.colorScheme.onPrimary
            else -> MaterialTheme.colorScheme.onBackground
        }
        val borderColor = if (enabled) MaterialTheme.colorScheme.outline else disabledColor
        Surface(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier
                .heightIn(min = LibroraDimens.MinTapTarget)
                .semantics {
                    role = Role.RadioButton
                    this.selected = selected
                },
            shape = MaterialTheme.shapes.small,
            color = containerColor,
            contentColor = contentColor,
            border = BorderStroke(1.dp, borderColor),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selected) {
                    Icon(imageVector = LibroraIcons.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                Text(text = text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    } else {
        FilterChip(
            selected = selected,
            onClick = onClick,
            enabled = enabled,
            label = { Text(text = text, maxLines = 1) },
            leadingIcon = if (selected) {
                { Icon(imageVector = LibroraIcons.Check, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
            } else null,
        )
    }
}

@Composable
private fun SettingsPreviewContent(state: SettingsUiState) {
    SettingsScreen(
        state = state,
        onEinkChange = {},
        onEinkGrayscaleCoversChange = {},
        onAppearanceModeChange = {},
        onDynamicColorChange = {},
        onDownloadConcurrencyChange = {},
        onDownloadWifiOnlyChange = {},
        onPickFolder = {},
        onTestAndSaveTorBoxKey = {},
        onClearTorBoxKey = {},
        onClearCompleted = {},
        onClearSearchCache = {},
        onDismissFolderMessage = {},
        onBackupModeChange = {},
        onExportBackup = {},
        onImportBackup = {},
        importConfirmVisible = false,
        onConfirmImport = {},
        onCancelImport = {},
        onDismissBackupReport = {},
        onAutomaticUpdateCheckChange = {},
        onCheckForUpdate = {},
        onOpenUpdateDialog = {},
        onCloseUpdateDialog = {},
        onDownloadUpdate = {},
        onCancelUpdateDownload = {},
        onOpenInstallPermissionSettings = {},
        sourcesState = SourcesUiState(),
        sourcesActions = SourcesActions(),
        onBack = {},
    )
}

@Preview(showBackground = true)
@Composable
private fun SettingsPreview() {
    LibroraTheme(eink = false, dynamicColor = false) {
        SettingsPreviewContent(SettingsUiState(einkEnabled = false))
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsDarkPreview() {
    LibroraTheme(eink = false, darkTheme = true, dynamicColor = false) {
        SettingsPreviewContent(SettingsUiState(einkEnabled = false))
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsEinkPreview() {
    LibroraTheme(eink = true) {
        SettingsPreviewContent(SettingsUiState(einkEnabled = true))
    }
}