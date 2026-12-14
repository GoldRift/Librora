package com.goldrift.librora.core.design

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.goldrift.librora.ui.screenshot.ScreenshotCaptureTestBase
import org.junit.Assert.assertEquals
import org.junit.Test

class EinkControlsTest : ScreenshotCaptureTestBase() {

    @Test
    fun einkSwitchInvokesOnCheckedChangeWhenClickedDirectly() {
        val toggled = mutableListOf<Boolean>()
        composeRule.setContent {
            LibroraTheme(eink = true) {
                LibroraSwitch(
                    checked = true,
                    onCheckedChange = { toggled += it },
                )
            }
        }
        composeRule.onNodeWithText("On").performClick()
        assertEquals(listOf(false), toggled)
    }

    @Test
    fun disabledEinkSwitchDoesNotInvokeOnCheckedChange() {
        val toggled = mutableListOf<Boolean>()
        composeRule.setContent {
            LibroraTheme(eink = true) {
                LibroraSwitch(
                    checked = true,
                    enabled = false,
                    onCheckedChange = { toggled += it },
                )
            }
        }
        composeRule.onNodeWithText("On").performClick()
        assertEquals(emptyList<Boolean>(), toggled)
    }

    @Test
    fun einkShapesMatchDefaultMaterialShapes() {
        assertEquals(LibroraShapes.forMode(eink = false), LibroraShapes.forMode(eink = true))
        assertEquals(RoundedCornerShape(50), LibroraShapes.pill(eink = true))
    }
}
