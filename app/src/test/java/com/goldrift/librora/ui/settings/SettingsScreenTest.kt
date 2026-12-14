package com.goldrift.librora.ui.settings

import com.goldrift.librora.ui.sources.SourcesActions
import com.goldrift.librora.ui.sources.SourcesUiState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.goldrift.librora.core.design.LibroraTheme
import com.goldrift.librora.core.updater.UpdateManifest
import com.goldrift.librora.data.settings.BackupMode
import com.goldrift.librora.ui.screenshot.ScreenshotCaptureTestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SettingsScreenTest : ScreenshotCaptureTestBase() {

    private fun setSettings(
        state: SettingsUiState,
        onTestAndSaveTorBoxKey: (String) -> Unit = {},
        onClearTorBoxKey: () -> Unit = {},
        onClearCompleted: () -> Unit = {},
        onClearSearchCache: () -> Unit = {},
        onPickFolder: () -> Unit = {},
        onBackupModeChange: (BackupMode) -> Unit = {},
        onExportBackup: () -> Unit = {},
        onImportBackup: () -> Unit = {},
        importConfirmVisible: Boolean = false,
        onConfirmImport: () -> Unit = {},
        onCancelImport: () -> Unit = {},
        onDismissBackupReport: () -> Unit = {},
        onAutomaticUpdateCheckChange: (Boolean) -> Unit = {},
        onCheckForUpdate: () -> Unit = {},
        onOpenUpdateDialog: () -> Unit = {},
        onCloseUpdateDialog: () -> Unit = {},
        onDownloadUpdate: () -> Unit = {},
        onCancelUpdateDownload: () -> Unit = {},
        onOpenInstallPermissionSettings: () -> Unit = {},
    ) {
        composeRule.setContent {
            LibroraTheme(eink = false, darkTheme = false, dynamicColor = false) {
                SettingsScreen(
                    state = state,
                    onEinkChange = {},
                    onEinkGrayscaleCoversChange = {},
                    onAppearanceModeChange = {},
                    onDynamicColorChange = {},
                    onDownloadConcurrencyChange = {},
                    onDownloadWifiOnlyChange = {},
                    onPickFolder = onPickFolder,
                    onTestAndSaveTorBoxKey = onTestAndSaveTorBoxKey,
                    onClearTorBoxKey = onClearTorBoxKey,
                    onClearCompleted = onClearCompleted,
                    onClearSearchCache = onClearSearchCache,
                    onDismissFolderMessage = {},
                    onBackupModeChange = onBackupModeChange,
                    onExportBackup = onExportBackup,
                    onImportBackup = onImportBackup,
                    importConfirmVisible = importConfirmVisible,
                    onConfirmImport = onConfirmImport,
                    onCancelImport = onCancelImport,
                    onDismissBackupReport = onDismissBackupReport,
                    onAutomaticUpdateCheckChange = onAutomaticUpdateCheckChange,
                    onCheckForUpdate = onCheckForUpdate,
                    onOpenUpdateDialog = onOpenUpdateDialog,
                    onCloseUpdateDialog = onCloseUpdateDialog,
                    onDownloadUpdate = onDownloadUpdate,
                    onCancelUpdateDownload = onCancelUpdateDownload,
                    onOpenInstallPermissionSettings = onOpenInstallPermissionSettings,
                    sourcesState = SourcesUiState(),
                    sourcesActions = SourcesActions(),
                    onBack = {},
                )
            }
        }
    }

    @Test
    fun appearanceDarkDisabledInEinkEnabledOutside() {
        setSettings(SettingsUiState(einkEnabled = true))
        composeRule.onNodeWithText("Dark").assertIsNotEnabled()
        composeRule.onNodeWithTag("settings_dynamic_color_switch").assertIsNotEnabled()
    }

    @Test
    fun appearanceDarkEnabledOutsideEink() {
        setSettings(SettingsUiState(einkEnabled = false))
        composeRule.onNodeWithText("Dark").assertIsEnabled()
        composeRule.onNodeWithTag("settings_dynamic_color_switch").assertIsEnabled()
        composeRule.onNodeWithTag("settings_eink_grayscale_covers_switch").assertIsNotEnabled()
    }

    @Test
    fun grayscaleCoversEnabledInEink() {
        setSettings(SettingsUiState(einkEnabled = true))
        composeRule.onNodeWithTag("settings_eink_grayscale_covers_switch").assertIsEnabled()
    }

    @Test
    fun folderRowChooseWhenNull() {
        setSettings(SettingsUiState(downloadFolderUri = null))
        composeRule.onNodeWithText("Choose folder").assertExists()
        composeRule.onNodeWithText("Change folder").assertDoesNotExist()
    }

    @Test
    fun folderRowChangeWhenSet() {
        setSettings(SettingsUiState(downloadFolderUri = "content://tree/x", folderAccessible = true))
        composeRule.onNodeWithText("Change folder").assertExists()
        composeRule.onNodeWithText("Choose folder").assertDoesNotExist()
    }

    @Test
    fun testAndSaveDisabledBlankEnabledAfterTypingInvokesOnceWithCandidate() {
        val candidates = mutableListOf<String>()
        setSettings(SettingsUiState(), onTestAndSaveTorBoxKey = { candidates += it })
        composeRule.onNodeWithText("Test and save").assertIsNotEnabled()
        composeRule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("candidate-key")
        composeRule.onNodeWithText("Test and save").assertIsEnabled()
        composeRule.onNodeWithText("Test and save").performClick()
        assertEquals(listOf("candidate-key"), candidates)
    }

    @Test
    fun refusalShowsMessageRetainsCandidateHasNoKey() {
        var current by mutableStateOf(SettingsUiState())
        val candidates = mutableListOf<String>()
        composeRule.setContent {
            LibroraTheme(eink = false, darkTheme = false, dynamicColor = false) {
                SettingsScreen(
                    state = current,
                    onEinkChange = {},
                    onEinkGrayscaleCoversChange = {},
                    onAppearanceModeChange = {},
                    onDynamicColorChange = {},
                    onDownloadConcurrencyChange = {},
                    onDownloadWifiOnlyChange = {},
                    onPickFolder = {},
                    onTestAndSaveTorBoxKey = { candidate ->
                        candidates += candidate
                        current = current.copy(torBoxKeyMessage = "bad key literal")
                    },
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
        }
        composeRule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("candidate-key")
        composeRule.onNodeWithText("Test and save").performClick()
        composeRule.onNodeWithText("bad key literal").assertExists()
        assertEquals(listOf("candidate-key"), candidates)
        assertFalse(current.hasTorBoxKey)
        composeRule.onNodeWithText("candidate-key").assertExists()
    }

    @Test
    fun okShowsSavedAndRemovesFieldAndButton() {
        var current by mutableStateOf(SettingsUiState())
        composeRule.setContent {
            LibroraTheme(eink = false, darkTheme = false, dynamicColor = false) {
                SettingsScreen(
                    state = current,
                    onEinkChange = {},
                    onEinkGrayscaleCoversChange = {},
                    onAppearanceModeChange = {},
                    onDynamicColorChange = {},
                    onDownloadConcurrencyChange = {},
                    onDownloadWifiOnlyChange = {},
                    onPickFolder = {},
                    onTestAndSaveTorBoxKey = { current = current.copy(hasTorBoxKey = true, torBoxKeyMessage = null) },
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
        }
        composeRule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("candidate-key")
        composeRule.onNodeWithText("Test and save").performClick()
        composeRule.onNodeWithText("API key saved").assertExists()
        composeRule.onNodeWithText("Test and save").assertDoesNotExist()
        composeRule.onNodeWithText("API key").assertDoesNotExist()
    }

    @Test
    fun clearKeyBehindConfirmInvokesOnce() {
        var clearCalls = 0
        setSettings(SettingsUiState(hasTorBoxKey = true), onClearTorBoxKey = { clearCalls++ })
        composeRule.onNodeWithText("Clear API key").performClick()
        composeRule.onNodeWithText("Clear API key?").assertExists()
        composeRule.onNodeWithText("This removes the saved API key from this device. You can add a new key later.").assertExists()
        assertEquals(0, clearCalls)
        composeRule.onAllNodesWithText("Clear API key").onLast().performClick()
        assertEquals(1, clearCalls)
    }

    @Test
    fun clearFinishedInvokesOnce() {
        var calls = 0
        setSettings(SettingsUiState(), onClearCompleted = { calls++ })
        composeRule.onNodeWithText("Clear finished").performScrollTo().performClick()
        assertEquals(1, calls)
        composeRule.onNodeWithText("Finished downloads cleared.").assertExists()
    }


    @Test
    fun folderRefusedMessageShown() {
        setSettings(SettingsUiState(downloadFolderUri = "content://tree/x", folderMessage = SettingsFolderMessage.REFUSED))
        composeRule.onNodeWithText("That folder could not be accessed. Choose another folder.").assertExists()
    }

    @Test
    fun backupRadioLabelsShownAndModeClickInvokesOnce() {
        val modes = mutableListOf<BackupMode>()
        setSettings(SettingsUiState(), onBackupModeChange = { modes += it })
        composeRule.onNodeWithText("Metadata only").assertExists()
        composeRule.onNodeWithText("Files only").assertExists()
        composeRule.onNodeWithText("Metadata and files").assertExists()
        composeRule.onNodeWithText("Files only").performScrollTo().performClick()
        assertEquals(listOf(BackupMode.FILES_ONLY), modes)
    }

    @Test
    fun exportImportButtonsInvokeAndDisableWhileBusy() {
        var exportCalls = 0
        var importCalls = 0
        var current by mutableStateOf(SettingsUiState())
        composeRule.setContent {
            LibroraTheme(eink = false, darkTheme = false, dynamicColor = false) {
                SettingsScreen(
                    state = current,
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
                    onExportBackup = { exportCalls++ },
                    onImportBackup = { importCalls++ },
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
        }
        composeRule.onNodeWithText("Export backup").performScrollTo().performClick()
        assertEquals(1, exportCalls)
        composeRule.onNodeWithText("Import backup").performScrollTo().performClick()
        assertEquals(1, importCalls)

        composeRule.runOnUiThread { current = current.copy(backupExporting = true) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Exporting backup\u2026").assertIsNotEnabled()
        composeRule.onNodeWithText("Import backup").assertIsNotEnabled()
    }

    @Test
    fun importConfirmDialogShowsBodyAndConfirmInvokesOnce() {
        var confirmCalls = 0
        setSettings(
            SettingsUiState(),
            importConfirmVisible = true,
            onConfirmImport = { confirmCalls++ },
        )
        composeRule.onNodeWithText("Import backup?").assertExists()
        composeRule.onNodeWithText("Import merges books by book identity and keeps existing books. Books already in your library stay as they are, and missing books are added. Nothing is removed.").assertExists()
        assertEquals(0, confirmCalls)
        composeRule.onAllNodesWithText("Import").onLast().performClick()
        assertEquals(1, confirmCalls)
    }

    @Test
    fun reportLinesShownInOrderAndDismissInvokes() {
        var dismissCalls = 0
        setSettings(
            SettingsUiState(backupReportLines = listOf("a.epub: Placed", "b.m4b: Already in library")),
            onDismissBackupReport = { dismissCalls++ },
        )
        composeRule.onNodeWithText("a.epub: Placed").assertExists()
        composeRule.onNodeWithText("b.m4b: Already in library").assertExists()
        composeRule.onNodeWithText("Dismiss").performScrollTo().performClick()
        assertEquals(1, dismissCalls)
    }

    @Test
    fun folderGateCopyShownWhenGateVisibleAndHiddenOtherwise() {
        var current by mutableStateOf(
            SettingsUiState(
                backupReportLines = listOf("backup: Refused, library folder is inaccessible"),
                backupFolderGateVisible = true,
            ),
        )
        composeRule.setContent {
            LibroraTheme(eink = false, darkTheme = false, dynamicColor = false) {
                SettingsScreen(
                    state = current,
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
        }
        composeRule.onNodeWithText("This backup includes files, but the download folder above cannot be accessed. Choose the download folder above, then import again.").assertExists()

        composeRule.runOnUiThread {
            current = SettingsUiState(
                backupReportLines = listOf("metadata.json: Exported"),
                backupFolderGateVisible = false,
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("This backup includes files, but the download folder above cannot be accessed. Choose the download folder above, then import again.").assertDoesNotExist()
    }
    private fun pendingManifest() = UpdateManifest(
        version = "1.2.4", versionCode = 10204, notes = "Bug fixes and improvements",
        apkUrl = "https://github.com/GoldRift/Librora/releases/download/v1.2.4/librora.apk",
        apkSize = 12345678L,
        apkSha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
    )

    @Test
    fun unsupportedShowsNotSupportedAndNoCheckNow() {
        setSettings(SettingsUiState(updateSupported = false, installedVersionName = "1.2.3"))
        composeRule.onNodeWithText("Updates are not supported on this device.").assertExists()
        composeRule.onAllNodesWithText("Check now").assertCountEquals(0)
    }

    @Test
    fun pendingRowClickInvokesOpenDialogOnce() {
        var calls = 0
        setSettings(
            SettingsUiState(installedVersionName = "1.2.3", pendingUpdate = pendingManifest()),
            onOpenUpdateDialog = { calls++ },
        )
        composeRule.onNodeWithText("Update available").performScrollTo().performClick()
        assertEquals(1, calls)
    }

    @Test
    fun permissionMissingDialogShowsOpenSettingsNotDownload() {
        var calls = 0
        setSettings(
            SettingsUiState(
                installedVersionName = "1.2.3",
                pendingUpdate = pendingManifest(),
                updateDialogVisible = true,
                updatePermissionMissing = true,
            ),
            onOpenInstallPermissionSettings = { calls++ },
        )
        composeRule.onNodeWithText("Open install settings").assertExists()
        composeRule.onAllNodesWithText("Download and install").assertCountEquals(0)
        composeRule.onNodeWithText("Open install settings").performClick()
        assertEquals(1, calls)
    }

    @Test
    fun dialogDownloadInvokesAndShowsNotes() {
        var calls = 0
        setSettings(
            SettingsUiState(
                installedVersionName = "1.2.3",
                pendingUpdate = pendingManifest(),
                updateDialogVisible = true,
            ),
            onDownloadUpdate = { calls++ },
        )
        composeRule.onNodeWithText("Bug fixes and improvements").assertExists()
        composeRule.onNodeWithText("Download and install").assertExists()
        composeRule.onNodeWithText("Download and install").performClick()
        assertEquals(1, calls)
    }

    @Test
    fun sourcesAndCreditsDialogPinsThirdPartyUnaffiliatedAndHostsNoContent() {
        setSettings(SettingsUiState())
        composeRule.onNodeWithText("Sources and credits").performScrollTo().performClick()
        composeRule.onNodeWithText("LibGen, Z-Library, and AudiobookBay are third-party sources.", substring = true).assertExists()
        composeRule.onNodeWithText("Librora is not affiliated with them.", substring = true).assertExists()
        composeRule.onNodeWithText("Librora does not host or serve content from any source.", substring = true).assertExists()
    }

    @Test
    fun licensesDialogPinsTitleAndLicenseLines() {
        setSettings(SettingsUiState())
        composeRule.onNodeWithText("Open-source licenses").performScrollTo().performClick()
        composeRule.onAllNodesWithText("Open-source licenses").assertCountEquals(2)
        composeRule.onNodeWithText("OkHttp: Apache License 2.0.", substring = true).assertExists()
        composeRule.onNodeWithText("Jsoup: MIT License.", substring = true).assertExists()
        composeRule.onNodeWithText("Coil: Apache License 2.0.", substring = true).assertExists()
        composeRule.onNodeWithText("Hilt and Dagger: Apache License 2.0.", substring = true).assertExists()
    }
}
