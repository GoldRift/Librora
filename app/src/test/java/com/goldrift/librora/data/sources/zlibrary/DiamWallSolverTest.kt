package com.goldrift.librora.data.sources.zlibrary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiamWallSolverTest {
    private val solver = DiamWallSolver()

    @Test
    fun solvesTheCapturedProofOfWorkPage() {
        val challenge = DiamWallChallengeParser().parse(diamWallFixture("diamwall_503.html"))!!

        val answer = solver.solve(challenge)

        assertEquals("AD6778374B6B57852650BB5783467A6652CF4C9497965", answer?.answer)
        assertTrue(answer!!.elapsedSeconds in 0L..60L)
    }

    @Test
    fun solvesASecondSeedWithADifferentComparisonIndex() {
        val answer = solver.solve(
            DiamWallChallenge(
                seed = "B3C1D9E0A5F44B2C8D7E6F0A1B2C3D4E5F607182",
                comparisonByteIndex = 11,
            ),
        )

        assertEquals(
            "B3C1D9E0A5F44B2C8D7E6F0A1B2C3D4E5F60718223275",
            answer?.answer,
        )
    }

    @Test
    fun refusesWhenNoCounterMatchesWithinTheBound() {
        val answer = solver.solve(
            DiamWallChallenge(
                seed = "B3C1D9E0A5F44B2C8D7E6F0A1B2C3D4E5F607182",
                comparisonByteIndex = 11,
            ),
            maxCounter = 100,
        )

        assertNull(answer)
    }

    @Test
    fun refusesWhenTheComparisonIndexCannotAddressTwoDigestBytes() {
        val answer = solver.solve(
            DiamWallChallenge(
                seed = "B3C1D9E0A5F44B2C8D7E6F0A1B2C3D4E5F607182",
                comparisonByteIndex = 19,
            ),
        )

        assertNull(answer)
    }
}
