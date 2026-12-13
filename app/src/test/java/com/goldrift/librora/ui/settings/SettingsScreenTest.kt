package com.goldrift.librora.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.goldrift.librora.core.design.LibroraTheme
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
        composeRule.onNode(hasSetTextAction()).performTextInput("candidate-key")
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
                    onBack = {},
                )
            }
        }
        composeRule.onNode(hasSetTextAction()).performTextInput("candidate-key")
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
                    onBack = {},
                )
            }
        }
        composeRule.onNode(hasSetTextAction()).performTextInput("candidate-key")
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
        composeRule.onNodeWithText("Clear finished").performClick()
        assertEquals(1, calls)
    }


    @Test
    fun folderRefusedMessageShown() {
        setSettings(SettingsUiState(downloadFolderUri = "content://tree/x", folderMessage = SettingsFolderMessage.REFUSED))
        composeRule.onNodeWithText("That folder could not be accessed. Choose another folder.").assertExists()
    }
}