package com.goldrift.librora.ui.screenshot

import com.goldrift.librora.ui.sources.SourcesActions
import com.goldrift.librora.ui.sources.SourcesUiState
import android.app.Application
import com.goldrift.librora.ui.settings.SettingsScreen
import com.goldrift.librora.ui.settings.SettingsUiState
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w400dp-h2000dp")
class SettingsScreenshotTest : ScreenshotCaptureTestBase() {

    @Test
    fun settingsNormal() = captureScreenshot("settings_normal", eink = false, heightDp = 2000) {
        SettingsScreen(state = SettingsUiState(einkEnabled = false), onEinkChange = {}, onEinkGrayscaleCoversChange = {}, onAppearanceModeChange = {}, onDynamicColorChange = {}, onDownloadConcurrencyChange = {}, onDownloadWifiOnlyChange = {}, onPickFolder = {}, onTestAndSaveTorBoxKey = {}, onClearTorBoxKey = {}, onClearCompleted = {}, onClearSearchCache = {}, onDismissFolderMessage = {}, onBackupModeChange = {}, onExportBackup = {}, onImportBackup = {}, importConfirmVisible = false, onConfirmImport = {}, onCancelImport = {}, onDismissBackupReport = {}, onAutomaticUpdateCheckChange = {}, onCheckForUpdate = {}, onOpenUpdateDialog = {}, onCloseUpdateDialog = {}, onDownloadUpdate = {}, onCancelUpdateDownload = {}, onOpenInstallPermissionSettings = {}, sourcesState = SourcesUiState(), sourcesActions = SourcesActions(), onBack = {})
    }

    @Test
    fun settingsDark() = captureScreenshot("settings_dark", eink = false, darkTheme = true, heightDp = 2000) {
        SettingsScreen(state = SettingsUiState(einkEnabled = false), onEinkChange = {}, onEinkGrayscaleCoversChange = {}, onAppearanceModeChange = {}, onDynamicColorChange = {}, onDownloadConcurrencyChange = {}, onDownloadWifiOnlyChange = {}, onPickFolder = {}, onTestAndSaveTorBoxKey = {}, onClearTorBoxKey = {}, onClearCompleted = {}, onClearSearchCache = {}, onDismissFolderMessage = {}, onBackupModeChange = {}, onExportBackup = {}, onImportBackup = {}, importConfirmVisible = false, onConfirmImport = {}, onCancelImport = {}, onDismissBackupReport = {}, onAutomaticUpdateCheckChange = {}, onCheckForUpdate = {}, onOpenUpdateDialog = {}, onCloseUpdateDialog = {}, onDownloadUpdate = {}, onCancelUpdateDownload = {}, onOpenInstallPermissionSettings = {}, sourcesState = SourcesUiState(), sourcesActions = SourcesActions(), onBack = {})
    }

    @Test
    fun settingsEink() = captureScreenshot("settings_eink", eink = true, heightDp = 2000) {
        SettingsScreen(state = SettingsUiState(einkEnabled = true), onEinkChange = {}, onEinkGrayscaleCoversChange = {}, onAppearanceModeChange = {}, onDynamicColorChange = {}, onDownloadConcurrencyChange = {}, onDownloadWifiOnlyChange = {}, onPickFolder = {}, onTestAndSaveTorBoxKey = {}, onClearTorBoxKey = {}, onClearCompleted = {}, onClearSearchCache = {}, onDismissFolderMessage = {}, onBackupModeChange = {}, onExportBackup = {}, onImportBackup = {}, importConfirmVisible = false, onConfirmImport = {}, onCancelImport = {}, onDismissBackupReport = {}, onAutomaticUpdateCheckChange = {}, onCheckForUpdate = {}, onOpenUpdateDialog = {}, onCloseUpdateDialog = {}, onDownloadUpdate = {}, onCancelUpdateDownload = {}, onOpenInstallPermissionSettings = {}, sourcesState = SourcesUiState(), sourcesActions = SourcesActions(), onBack = {})
    }
}