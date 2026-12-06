package com.goldrift.librora.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChallengeDetectorTest {
    private val detector = ChallengeDetector()

    @Test
    fun cloudflareMitigatedHeaderIsAChallengeOn403() {
        val signal = detector.detect(
            status = 403,
            headers = mapOf("CF-Mitigated" to "challenge"),
            body = "<html><title>Blocked</title></html>",
        )

        assertEquals(ChallengeProvider.CLOUDFLARE, signal?.provider)
    }

    @Test
    fun cloudflareTitleMarkersAreChallenges() {
        val justAMoment = detector.detect(
            status = 503,
            headers = emptyMap(),
            body = "<html><head><title>Just a moment...</title></head></html>",
        )
        val attentionRequired = detector.detect(
            status = 403,
            headers = emptyMap(),
            body = "<html><head><title>Attention Required! | Cloudflare</title></head></html>",
        )

        assertEquals(ChallengeProvider.CLOUDFLARE, justAMoment?.provider)
        assertEquals(ChallengeProvider.CLOUDFLARE, attentionRequired?.provider)
    }

    @Test
    fun ddosGuardMarkersAreChallenges() {
        val fromHeader = detector.detect(
            status = 403,
            headers = mapOf("Server" to "ddos-guard"),
            body = null,
        )
        val fromBody = detector.detect(
            status = 503,
            headers = emptyMap(),
            body = "<html><title>DDoS-Guard</title><body>Checking your browser</body></html>",
        )

        assertEquals(ChallengeProvider.DDOS_GUARD, fromHeader?.provider)
        assertEquals(ChallengeProvider.DDOS_GUARD, fromBody?.provider)
    }

    @Test
    fun diamWallMarkersAreChallenges() {
        val signal = detector.detect(
            status = 503,
            headers = emptyMap(),
            body = "<html><title>DiamWall</title><body>Protected by DiamWall</body></html>",
        )

        assertEquals(ChallengeProvider.DIAMWALL, signal?.provider)
    }

    @Test
    fun only403429And503AreChallengeCandidates() {
        val body = "<html><title>Just a moment...</title></html>"

        assertNull(detector.detect(status = 200, headers = mapOf("cf-mitigated" to "challenge"), body = body))
        assertNull(detector.detect(status = 204, headers = emptyMap(), body = body))
        assertNull(detector.detect(status = 404, headers = emptyMap(), body = body))
        assertNull(detector.detect(status = 500, headers = emptyMap(), body = body))
        assertNull(detector.detect(status = 502, headers = emptyMap(), body = body))
    }

    @Test
    fun candidateStatusWithoutMarkersIsNotAChallenge() {
        assertNull(detector.detect(status = 403, headers = emptyMap(), body = "<html><title>Forbidden</title></html>"))
        assertNull(detector.detect(status = 429, headers = emptyMap(), body = null))
        assertNull(detector.detect(status = 503, headers = emptyMap(), body = "<html>Service unavailable</html>"))
    }

    @Test
    fun markerMatchingIgnoresCase() {
        val signal = detector.detect(
            status = 429,
            headers = mapOf("server" to "DDoS-Guard"),
            body = "<html><title>JUST A MOMENT...</title></html>",
        )

        assertEquals(ChallengeProvider.CLOUDFLARE, signal?.provider)
    }
}
