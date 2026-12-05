package com.goldrift.librora.ui.eink

import org.junit.Assert.assertEquals
import org.junit.Test

class StaticProgressTest {
    @Test
    fun roundsToWholePercent() {
        assertEquals(42, einkProgressPercent(0.423f))
        assertEquals(0, einkProgressPercent(0f))
        assertEquals(100, einkProgressPercent(1f))
    }

    @Test
    fun clampsOutOfRangeProgress() {
        assertEquals(0, einkProgressPercent(-0.2f))
        assertEquals(100, einkProgressPercent(1.4f))
    }
}
