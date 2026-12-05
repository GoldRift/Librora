package com.goldrift.librora.core.design

import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Test

class EinkTypographyTest {
    @Test
    fun einkBodyTextIsLargerWithGenerousLineHeight() {
        val typography = LibroraTypography.forMode(eink = true)

        assertEquals(18.sp, typography.bodyLarge.fontSize)
        assertEquals(28.sp, typography.bodyLarge.lineHeight)
        assertEquals(16.sp, typography.bodyMedium.fontSize)
        assertEquals(24.sp, typography.bodyMedium.lineHeight)
    }

    @Test
    fun einkEmphasizedStylesStayFlat() {
        val typography = LibroraTypography.forMode(eink = true)

        assertEquals(typography.headlineMedium, typography.headlineMediumEmphasized)
        assertEquals(typography.titleLarge, typography.titleLargeEmphasized)
        assertEquals(typography.bodyLarge, typography.bodyLargeEmphasized)
        assertEquals(typography.labelLarge, typography.labelLargeEmphasized)
    }
}
