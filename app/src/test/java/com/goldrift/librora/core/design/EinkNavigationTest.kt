package com.goldrift.librora.core.design

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import org.junit.Assert.assertSame
import org.junit.Test

class EinkNavigationTest {
    @Test
    fun einkNavigatesWithoutEnterOrExitAnimation() {
        val transitions = libroraNavTransitions(eink = true)

        assertSame(EnterTransition.None, transitions.enter)
        assertSame(EnterTransition.None, transitions.popEnter)
        assertSame(ExitTransition.None, transitions.exit)
        assertSame(ExitTransition.None, transitions.popExit)
    }
}
