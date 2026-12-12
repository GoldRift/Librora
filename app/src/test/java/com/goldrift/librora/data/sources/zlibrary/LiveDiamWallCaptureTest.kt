package com.goldrift.librora.data.sources.zlibrary

import com.goldrift.librora.core.network.ChallengeDetector
import com.goldrift.librora.core.network.ChallengeProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The live 503 page served by z-lib.gd on 2026-12-12 (see fixtures/zlibrary/README.md).
 * Pins detector, parser and solver against the page the mirrors serve today, not only the
 * 2026-12-05 capture. Expected values are independent literals, verified outside the solver.
 */
class LiveDiamWallCaptureTest {

    @Test
    fun theLivePageClassifiesAsSolvableDiamWall() {
        val signal = ChallengeDetector().detect(503, emptyMap(), diamWallFixture("diamwall_live_503.html"))

        assertNotNull(signal)
        assertEquals(ChallengeProvider.DIAMWALL, signal!!.provider)
        assertTrue(signal.solvable)
    }

    @Test
    fun parserReadsTheSeedAndIndexFromTheLivePage() {
        val challenge = DiamWallChallengeParser().parse(diamWallFixture("diamwall_live_503.html"))

        assertEquals(
            DiamWallChallenge(
                seed = "07A2952327DF6E7FEB3A4D44A90BBEE4DF7781B5",
                comparisonByteIndex = 0,
            ),
            challenge,
        )
    }

    @Test
    fun solverReturnsTheLivePagesAnswer() {
        val challenge = DiamWallChallengeParser().parse(diamWallFixture("diamwall_live_503.html"))
        assertNotNull(challenge)

        val answer = DiamWallSolver().solve(challenge!!)

        assertNotNull(answer)
        assertEquals("07A2952327DF6E7FEB3A4D44A90BBEE4DF7781B523207", answer!!.answer)
    }
}
