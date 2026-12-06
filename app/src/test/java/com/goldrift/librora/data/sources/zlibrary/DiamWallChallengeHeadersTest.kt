package com.goldrift.librora.data.sources.zlibrary

import org.junit.Assert.assertEquals
import org.junit.Test

class DiamWallChallengeHeadersTest {
    @Test
    fun joinsTheSolvedCookiesIntoOneReplayHeader() {
        val headers = DiamWallChallengeHeaders.build(
            answer = "AD6778374B6B57852650BB5783467A6652CF4C9497965",
            elapsedSeconds = 3,
        )

        assertEquals(
            mapOf("Cookie" to "c_token=AD6778374B6B57852650BB5783467A6652CF4C9497965; c_time=3"),
            headers,
        )
    }
}
