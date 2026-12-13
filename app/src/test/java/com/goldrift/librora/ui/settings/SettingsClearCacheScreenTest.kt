package com.goldrift.librora.ui.settings

import com.goldrift.librora.ui.sources.SourcesActions
import com.goldrift.librora.ui.sources.SourcesUiState
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import com.goldrift.librora.core.design.LibroraTheme
import com.goldrift.librora.ui.screenshot.ScreenshotCaptureTestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsClearCacheScreenTest : ScreenshotCaptureTestBase() {

    private var capturedRoot: SemanticsNode? = null

    private fun semanticsContainsText(text: String): Boolean {
        var result = false
        val root = capturedRoot ?: return false
        composeRule.runOnUiThread {
            fun walk(node: SemanticsNode) {
                if (result) return
                if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true) {
                    result = true
                    return
                }
                node.children.forEach(::walk)
            }
            walk(root)
        }
        return result
    }

    @Test
    fun clearSearchCacheInvokesOnceAndShowsConfirmation() {
        var calls = 0
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LibroraTheme(eink = false, darkTheme = false, dynamicColor = false) {
                SettingsScreen(
                    state = SettingsUiState(),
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
                    onClearSearchCache = { calls++ },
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
        capturedRoot = composeRule.onRoot().fetchSemanticsNode()
        val node = composeRule.onNodeWithText("Clear search cache").fetchSemanticsNode()
        composeRule.runOnUiThread { node.config[SemanticsActions.OnClick].action?.invoke() }
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        repeat(10) { composeRule.mainClock.advanceTimeByFrame() }
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(1, calls)
        // No idle-wait fetch: waiting for idle advances past the 3s auto-dismiss.
        assertTrue(semanticsContainsText("Search cache cleared."))
    }
}