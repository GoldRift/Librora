package com.goldrift.librora.data.extensions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiamWallPowSolverTest {
    private val solver = DiamWallPowSolver()

    @Test
    fun solvesTheCapturedProofOfWorkPage() {
        val answer = solver.solvePow(
            seed = "AD6778374B6B57852650BB5783467A6652CF4C94",
            comparisonByteIndex = 10,
            expectedHex = "b00b",
            maxCounter = 1_000_000,
        )

        assertEquals("AD6778374B6B57852650BB5783467A6652CF4C9497965", answer?.answer)
        assertTrue(answer!!.elapsedSeconds in 0L..60L)
    }

    @Test
    fun solvesTheLivePageAnswer() {
        val answer = solver.solvePow(
            seed = "07A2952327DF6E7FEB3A4D44A90BBEE4DF7781B5",
            comparisonByteIndex = 0,
            expectedHex = "b00b",
            maxCounter = 1_000_000,
        )

        assertEquals("07A2952327DF6E7FEB3A4D44A90BBEE4DF7781B523207", answer?.answer)
    }

    @Test
    fun solvesASecondSeedWithADifferentComparisonIndex() {
        val answer = solver.solvePow(
            seed = "B3C1D9E0A5F44B2C8D7E6F0A1B2C3D4E5F607182",
            comparisonByteIndex = 11,
            expectedHex = "b00b",
            maxCounter = 1_000_000,
        )

        assertEquals("B3C1D9E0A5F44B2C8D7E6F0A1B2C3D4E5F60718223275", answer?.answer)
    }

    @Test
    fun refusesWhenNoCounterMatchesWithinTheBound() {
        val answer = solver.solvePow(
            seed = "B3C1D9E0A5F44B2C8D7E6F0A1B2C3D4E5F607182",
            comparisonByteIndex = 11,
            expectedHex = "b00b",
            maxCounter = 100,
        )

        assertNull(answer)
    }

    @Test
    fun refusesWhenTheComparisonIndexCannotAddressTwoDigestBytes() {
        val answer = solver.solvePow(
            seed = "B3C1D9E0A5F44B2C8D7E6F0A1B2C3D4E5F607182",
            comparisonByteIndex = 19,
            expectedHex = "b00b",
            maxCounter = 1_000_000,
        )

        assertNull(answer)
    }
}
