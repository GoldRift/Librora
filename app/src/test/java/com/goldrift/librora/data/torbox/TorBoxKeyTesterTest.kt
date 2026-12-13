package com.goldrift.librora.data.torbox

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorBoxKeyTesterTest {
    @Test
    fun aBlankCandidateIsRefusedWithoutBuildingAClient() = runBlocking {
        val transport = TorBoxTransport { throw AssertionError("TorBox must not be called") }
        var constructions = 0
        val tester = DefaultTorBoxKeyTester { candidate ->
            constructions++
            torBoxClient(transport, apiKey = candidate)
        }

        val result = tester.test("   ")

        assertEquals(TorBoxKeyTestResult.Refused("TorBox API key is blank"), result)
        assertEquals(0, constructions)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun aWorkingCandidateIsOkAndReachesTorBoxAsTheBearerKey() = runBlocking {
        val transport = TorBoxTransport { request -> torBoxResponse(request, torrentArray()) }
        val tester = DefaultTorBoxKeyTester { candidate -> torBoxClient(transport, apiKey = candidate) }

        val result = tester.test("candidate-secret-123")

        assertEquals(TorBoxKeyTestResult.Ok, result)
        assertEquals("Bearer candidate-secret-123", transport.requests.single().headers["Authorization"])
    }

    @Test
    fun aRefusedCandidateSurfacesARedactedMessageWithoutTheKey() = runBlocking {
        val candidate = "candidate-secret-123"
        val transport = TorBoxTransport { request ->
            torBoxResponse(request, failureEnvelope("API key $candidate is invalid"), status = 401)
        }
        val tester = DefaultTorBoxKeyTester { key -> torBoxClient(transport, apiKey = key) }

        val result = tester.test(candidate)

        assertEquals(TorBoxKeyTestResult.Refused("API key [redacted] is invalid"), result)
        assertFalse((result as TorBoxKeyTestResult.Refused).message.contains(candidate))
    }
}
