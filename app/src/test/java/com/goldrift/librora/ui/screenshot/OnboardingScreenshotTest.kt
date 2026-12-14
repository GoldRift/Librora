package com.goldrift.librora.ui.screenshot

import android.app.Application
import com.goldrift.librora.ui.onboarding.OnboardingScreen
import com.goldrift.librora.ui.onboarding.OnboardingUiState
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w400dp-h1000dp")
class OnboardingScreenshotTest : ScreenshotCaptureTestBase() {

    @Test
    fun onboardingNormal() = captureScreenshot("onboarding_normal", eink = false, heightDp = 1000) {
        OnboardingScreen(
            state = OnboardingUiState(),
            onEinkChange = {},
            onAccept = {},
            onPickFolder = {},
            onTestAndSaveTorBoxKey = {},
            onClearTorBoxKey = {},
            onDismissFolderMessage = {},
        )
    }

    @Test
    fun onboardingDark() = captureScreenshot("onboarding_dark", eink = false, darkTheme = true, heightDp = 1000) {
        OnboardingScreen(
            state = OnboardingUiState(),
            onEinkChange = {},
            onAccept = {},
            onPickFolder = {},
            onTestAndSaveTorBoxKey = {},
            onClearTorBoxKey = {},
            onDismissFolderMessage = {},
        )
    }

    @Test
    fun onboardingEink() = captureScreenshot("onboarding_eink", eink = true, heightDp = 1000) {
        OnboardingScreen(
            state = OnboardingUiState(einkEnabled = true),
            onEinkChange = {},
            onAccept = {},
            onPickFolder = {},
            onTestAndSaveTorBoxKey = {},
            onClearTorBoxKey = {},
            onDismissFolderMessage = {},
        )
    }

    @Test
    fun onboardingSavedNormal() = captureScreenshot("onboarding_saved_normal", eink = false, heightDp = 1000) {
        OnboardingScreen(
            state = OnboardingUiState(
                einkEnabled = false,
                downloadFolderUri = "content://com.android.externalstorage.documents/tree/primary%3AScreenshotFolder",
                hasTorBoxKey = true,
                folderAccessible = true,
            ),
            onEinkChange = {},
            onAccept = {},
            onPickFolder = {},
            onTestAndSaveTorBoxKey = {},
            onClearTorBoxKey = {},
            onDismissFolderMessage = {},
        )
    }

    @Test
    fun onboardingSavedEink() = captureScreenshot("onboarding_saved_eink", eink = true, heightDp = 1000) {
        OnboardingScreen(
            state = OnboardingUiState(
                einkEnabled = true,
                downloadFolderUri = "content://com.android.externalstorage.documents/tree/primary%3AScreenshotFolder",
                hasTorBoxKey = true,
                folderAccessible = true,
            ),
            onEinkChange = {},
            onAccept = {},
            onPickFolder = {},
            onTestAndSaveTorBoxKey = {},
            onClearTorBoxKey = {},
            onDismissFolderMessage = {},
        )
    }
}
