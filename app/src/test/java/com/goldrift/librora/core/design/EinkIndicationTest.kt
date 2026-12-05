package com.goldrift.librora.core.design

import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class EinkIndicationTest {
    @Test
    fun einkUsesTheNoRippleIndication() {
        val indication = LibroraIndication.forMode(eink = true)

        assertSame(LibroraIndication.NoRipple, indication)
    }

    @Test
    fun normalModeLeavesTheDefaultIndicationInPlace() {
        assertNull(LibroraIndication.forMode(eink = false))
    }
}
