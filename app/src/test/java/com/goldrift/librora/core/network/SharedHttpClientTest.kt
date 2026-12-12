package com.goldrift.librora.core.network

import org.junit.Assert.assertEquals
import org.junit.Test

class SharedHttpClientTest {

    @Test
    fun pageFetchClientBoundsEveryClockByDefault() {
        val client = SharedHttpClient.create()

        assertEquals(10_000, client.connectTimeoutMillis)
        assertEquals(30_000, client.readTimeoutMillis)
        assertEquals(30_000, client.writeTimeoutMillis)
        assertEquals(30_000, client.callTimeoutMillis)
    }

    @Test
    fun downloadsOptOutOfTheWholeCallTimeoutOnly() {
        val client = SharedHttpClient.create(callTimeout = false)

        assertEquals(0, client.callTimeoutMillis)
        assertEquals(30_000, client.readTimeoutMillis)
    }

    @Test
    fun timeoutsFollowTheRequestedBudget() {
        val client = SharedHttpClient.create(requestTimeoutSeconds = 7)

        assertEquals(7_000, client.readTimeoutMillis)
        assertEquals(7_000, client.callTimeoutMillis)
        assertEquals(10_000, client.connectTimeoutMillis)
    }
}
