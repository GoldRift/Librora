package com.goldrift.librora.ui.eink

import org.junit.Assert.assertEquals
import org.junit.Test

class ProgressPresentationTest {
    @Test
    fun normalModeUsesTheExpressiveIndicator() {
        assertEquals(ProgressPresentation.ExpressiveIndicator, progressPresentation(eink = false))
    }

    @Test
    fun einkModeUsesStaticText() {
        assertEquals(ProgressPresentation.EinkText, progressPresentation(eink = true))
    }
}
