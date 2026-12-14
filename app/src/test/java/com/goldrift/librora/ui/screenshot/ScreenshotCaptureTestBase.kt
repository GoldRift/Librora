package com.goldrift.librora.ui.screenshot

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.goldrift.librora.core.design.LibroraTheme
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val CAPTURE_WIDTH_DP = 400
private const val CAPTURE_HEIGHT_DP = 800
private const val CAPTURE_QUALIFIERS = "w400dp-h800dp"

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = CAPTURE_QUALIFIERS)
abstract class ScreenshotCaptureTestBase {

    @get:Rule
    val composeRule = createComposeRule()

    protected fun captureScreenshot(name: String, eink: Boolean, darkTheme: Boolean = false, heightDp: Int = CAPTURE_HEIGHT_DP, widthDp: Int = CAPTURE_WIDTH_DP, content: @Composable () -> Unit) {
        composeRule.setContent {
            LibroraTheme(eink = eink, darkTheme = darkTheme, dynamicColor = false) {
                Box(Modifier.requiredSize(widthDp.dp, heightDp.dp)) {
                    content()
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage(filePath = "src/test/screenshots/$name.png")
    }
}
