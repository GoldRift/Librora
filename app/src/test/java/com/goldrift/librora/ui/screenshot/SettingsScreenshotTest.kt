package com.goldrift.librora.ui.screenshot

import com.goldrift.librora.ui.sources.SourcesActions
import com.goldrift.librora.ui.sources.SourceRow
import com.goldrift.librora.ui.sources.SourcesUiState
import android.app.Application
import androidx.compose.runtime.Composable
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.updater.UpdateManifest
import com.goldrift.librora.data.extensions.ExtensionCapability
import com.goldrift.librora.data.extensions.ExtensionManifest
import com.goldrift.librora.data.extensions.ExtensionOrigin
import com.goldrift.librora.data.extensions.ExtensionPagination
import com.goldrift.librora.data.extensions.SemVer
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

    @Test
    fun settingsPopulatedNormal() = captureScreenshot("settings_populated_normal", eink = false, heightDp = 2800) {
        SettingsScreenshot(
            state = SettingsUiState(
                einkEnabled = false,
                hasTorBoxKey = true,
                downloadFolderUri = "content://com.android.externalstorage.documents/tree/primary%3AScreenshotFolder",
                folderAccessible = true,
                updateSupported = false,
            ),
            sourcesState = SourcesUiState(repos = listOf("https://example.invalid/index.json"), sources = populatedSources()),
        )
    }

    @Test
    fun settingsPopulatedEink() = captureScreenshot("settings_populated_eink", eink = true, heightDp = 2800) {
        SettingsScreenshot(
            state = SettingsUiState(
                einkEnabled = true,
                hasTorBoxKey = true,
                downloadFolderUri = "content://com.android.externalstorage.documents/tree/primary%3AScreenshotFolder",
                folderAccessible = true,
                updateSupported = false,
            ),
            sourcesState = SourcesUiState(repos = listOf("https://example.invalid/index.json"), sources = populatedSources()),
        )
    }

    @Test
    fun settingsUpdateDialogNormal() = captureScreenshot("settings_update_dialog_normal", eink = false, heightDp = 2000) {
        SettingsScreenshot(
            state = SettingsUiState(
                einkEnabled = false,
                pendingUpdate = UpdateManifest(
                    version = "9.9.9",
                    versionCode = 99909,
                    notes = "Screenshot update notes for the dialog",
                    apkUrl = "https://example.invalid/librora.apk",
                    apkSize = 1_234_567L,
                    apkSha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                ),
                updateDialogVisible = true,
                installedVersionName = "1.0.0",
            ),
            sourcesState = SourcesUiState(),
        )
    }

    @Test
    fun settingsUpdateDialogEink() = captureScreenshot("settings_update_dialog_eink", eink = true, heightDp = 2000) {
        SettingsScreenshot(
            state = SettingsUiState(
                einkEnabled = true,
                pendingUpdate = UpdateManifest(
                    version = "9.9.9",
                    versionCode = 99909,
                    notes = "Screenshot update notes for the dialog",
                    apkUrl = "https://example.invalid/librora.apk",
                    apkSize = 1_234_567L,
                    apkSha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                ),
                updateDialogVisible = true,
                installedVersionName = "1.0.0",
            ),
            sourcesState = SourcesUiState(),
        )
    }

    @Composable
    private fun SettingsScreenshot(state: SettingsUiState, sourcesState: SourcesUiState) {
        SettingsScreen(state = state, onEinkChange = {}, onEinkGrayscaleCoversChange = {}, onAppearanceModeChange = {}, onDynamicColorChange = {}, onDownloadConcurrencyChange = {}, onDownloadWifiOnlyChange = {}, onPickFolder = {}, onTestAndSaveTorBoxKey = {}, onClearTorBoxKey = {}, onClearCompleted = {}, onClearSearchCache = {}, onDismissFolderMessage = {}, onBackupModeChange = {}, onExportBackup = {}, onImportBackup = {}, importConfirmVisible = false, onConfirmImport = {}, onCancelImport = {}, onDismissBackupReport = {}, onAutomaticUpdateCheckChange = {}, onCheckForUpdate = {}, onOpenUpdateDialog = {}, onCloseUpdateDialog = {}, onDownloadUpdate = {}, onCancelUpdateDownload = {}, onOpenInstallPermissionSettings = {}, sourcesState = sourcesState, sourcesActions = SourcesActions(), onBack = {})
    }

    private fun populatedSources() = listOf(
        SourceRow(
            manifest = ExtensionManifest(
                id = SourceId.LIBGEN,
                name = "Screenshot LibGen Source",
                version = SemVer(1, 2, 3),
                apiVersion = 1,
                mediaTypes = listOf(MediaType.EBOOK),
                hosts = listOf("example.invalid"),
                capabilities = setOf(ExtensionCapability.SEARCH),
                pagination = ExtensionPagination.PAGE,
                filters = emptySet(),
                settings = emptyList(),
            ),
            origin = ExtensionOrigin.Seed,
            enabled = true,
            health = "Screenshot healthy",
            lastError = null,
            remotelyDisabled = false,
            hasPreviousVersion = false,
            settingsValues = emptyMap(),
        ),
        SourceRow(
            manifest = ExtensionManifest(
                id = SourceId.ABB,
                name = "Screenshot Disabled Source",
                version = SemVer(2, 0, 0),
                apiVersion = 1,
                mediaTypes = listOf(MediaType.AUDIOBOOK),
                hosts = listOf("example.invalid"),
                capabilities = setOf(ExtensionCapability.SEARCH),
                pagination = ExtensionPagination.PAGE,
                filters = emptySet(),
                settings = emptyList(),
            ),
            origin = ExtensionOrigin.Repository("https://example.invalid/index.json"),
            enabled = true,
            health = "",
            lastError = null,
            remotelyDisabled = true,
            hasPreviousVersion = false,
            settingsValues = emptyMap(),

        )
    )
}
