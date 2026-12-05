package com.goldrift.librora.core.design

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class EinkPaletteTest {
    private val scheme = LibroraColorSchemes.Eink

    @Test
    fun backgroundAndTextArePureBlackAndWhite() {
        assertEquals(Color.White, scheme.background)
        assertEquals(Color.Black, scheme.onBackground)
        assertEquals(Color.White, scheme.surface)
        assertEquals(Color.Black, scheme.onSurface)
    }

    @Test
    fun bordersAndAccentAreBlack() {
        assertEquals(Color.Black, scheme.outline)
        assertEquals(Color.Black, scheme.outlineVariant)
        assertEquals(Color.Black, scheme.primary)
        assertEquals(Color.White, scheme.onPrimary)
    }

    @Test
    fun secondaryTextUsesOneDarkGray() {
        assertEquals(Color(0xFF333333), scheme.onSurfaceVariant)
    }
}
