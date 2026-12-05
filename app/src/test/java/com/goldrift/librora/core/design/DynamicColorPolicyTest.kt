package com.goldrift.librora.core.design

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicColorPolicyTest {
    @Test
    fun dynamicColorIsUsedOnlyForNormalModeOnAndroid12AndNewer() {
        assertTrue(useDynamicColor(eink = false, dynamicColor = true, sdkInt = 31))
        assertFalse(useDynamicColor(eink = true, dynamicColor = true, sdkInt = 31))
        assertFalse(useDynamicColor(eink = false, dynamicColor = true, sdkInt = 26))
        assertFalse(useDynamicColor(eink = false, dynamicColor = false, sdkInt = 31))
    }
}
