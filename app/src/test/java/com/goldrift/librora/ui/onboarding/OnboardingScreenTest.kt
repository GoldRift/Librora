package com.goldrift.librora.ui.onboarding

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.goldrift.librora.core.design.LibroraTheme
import com.goldrift.librora.ui.screenshot.ScreenshotCaptureTestBase
import org.junit.Test

class OnboardingScreenTest : ScreenshotCaptureTestBase() {

    private fun setOnboarding(state: OnboardingUiState = OnboardingUiState()) {
        composeRule.setContent {
            LibroraTheme(eink = false, darkTheme = false, dynamicColor = false) {
                OnboardingScreen(
                    state = state,
                    onEinkChange = {},
                    onAccept = {},
                    onPickFolder = {},
                    onTestAndSaveTorBoxKey = {},
                    onClearTorBoxKey = {},
                    onDismissFolderMessage = {},
                )
            }
        }
    }

    @Test
    fun legalNoticePinsHostsNoContentThirdPartyUnaffiliatedAndUserResponsible() {
        setOnboarding()
        composeRule.onAllNodesWithText("Legal notice").assertCountEquals(2)
        composeRule.onNodeWithText("does not host or serve any content", substring = true).assertExists()
        composeRule.onNodeWithText("find files on third-party sources", substring = true).assertExists()
        composeRule.onNodeWithText("not affiliated with Librora", substring = true).assertExists()
        composeRule.onNodeWithText("You are responsible for what you download", substring = true).assertExists()
        composeRule.onNodeWithText("following the law where you live", substring = true).assertExists()
    }
}
