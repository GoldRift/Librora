package com.goldrift.librora.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChallengeDetectorTest {
    private val detector = ChallengeDetector()

    private val diamWall503 = diamWallFixture("diamwall_503.html")
    private val diamWallV2 = diamWallFixture("diamwall_v2.html")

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
        assertEquals(false, justAMoment?.solvable)
        assertEquals(false, attentionRequired?.solvable)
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
        assertEquals(false, fromHeader?.solvable)
        assertEquals(false, fromBody?.solvable)
    }

    @Test
    fun diamWallMarkersAreChallenges() {
        val signal = detector.detect(
            status = 503,
            headers = emptyMap(),
            body = "<html><title>DiamWall</title><body>Protected by DiamWall</body></html>",
        )

        assertEquals(ChallengeProvider.DIAMWALL, signal?.provider)
        assertEquals(false, signal?.solvable)
    }

    @Test
    fun diamwall503FixtureIsASolvableDiamWallChallenge() {
        val signal = detector.detect(status = 503, headers = emptyMap(), body = diamWall503)

        assertEquals(ChallengeProvider.DIAMWALL, signal?.provider)
        assertEquals(true, signal?.solvable)
        assertEquals("js_sha1", signal?.marker)
    }

    @Test
    fun liveDiamWallPageIsASolvableChallenge() {
        val signal = detector.detect(status = 503, headers = emptyMap(), body = diamWallFixture("diamwall_live_503.html"))

        assertEquals(ChallengeProvider.DIAMWALL, signal?.provider)
        assertEquals(true, signal?.solvable)
    }

    @Test
    fun proofOfWorkSignatureOutranksTheGenericDiamWallMarkers() {
        val signal = detector.detect(
            status = 503,
            headers = emptyMap(),
            body = "<html><title>Checking your browser ...</title><body>Protected by DiamWall" +
                "<script>JS_SHA1_NO_NODE_JS;c_token=;c_time=</script></body></html>",
        )

        assertEquals(ChallengeProvider.DIAMWALL, signal?.provider)
        assertEquals("js_sha1", signal?.marker)
        assertEquals(true, signal?.solvable)
    }

    @Test
    fun diamwallBrowserOnlyFixtureIsNotSolvable() {
        val signal = detector.detect(status = 517, headers = emptyMap(), body = diamWallV2)

        assertEquals(ChallengeProvider.DIAMWALL, signal?.provider)
        assertEquals(false, signal?.solvable)
    }

    @Test
    fun diamwallBrowserOnlyTierIsDetectedOnAny5xx() {
        val signals = listOf(500, 502, 517).map { status ->
            detector.detect(status = status, headers = emptyMap(), body = diamWallV2)
        }

        assertEquals(List(3) { ChallengeProvider.DIAMWALL }, signals.map { it?.provider })
        assertEquals(List(3) { false }, signals.map { it?.solvable })
    }

    @Test
    fun aFiveHundredTwoBodyThatOnlyMentionsDiamwallIsNotAChallenge() {
        val signal = detector.detect(
            status = 502,
            headers = emptyMap(),
            body = "<html><body><a href=\"https://cdn.diamwall.com/cdn-cgi/static/img/favicon.ico\">" +
                "icon</a><h1>Bad gateway</h1></body></html>",
        )

        assertNull(signal)
    }

    @Test
    fun aDiamwallTitleOnAny5xxIsABrowserOnlyChallenge() {
        val titled = detector.detect(
            status = 517,
            headers = emptyMap(),
            body = "<html><head><title>Access Denied | DiamWall</title></head></html>",
        )
        val bareTitle = detector.detect(
            status = 500,
            headers = emptyMap(),
            body = "<html><head><title>DiamWall</title><body>Blocked</body></html>",
        )

        assertEquals(ChallengeProvider.DIAMWALL, titled?.provider)
        assertEquals(false, titled?.solvable)
        assertEquals(ChallengeProvider.DIAMWALL, bareTitle?.provider)
        assertEquals(false, bareTitle?.solvable)
    }

    @Test
    fun proofOfWorkTierIsRestrictedToTheChallengeStatuses() {
        assertNull(detector.detect(status = 500, headers = emptyMap(), body = diamWall503))
        assertNull(detector.detect(status = 200, headers = emptyMap(), body = diamWall503))
    }

    @Test
    fun proofOfWorkTierNeedsAllThreeMarkers() {
        assertNull(
            detector.detect(
                status = 503,
                headers = emptyMap(),
                body = "<html><title>Checking your browser...</title></html>",
            ),
        )
        assertNull(
            detector.detect(
                status = 503,
                headers = emptyMap(),
                body = "<html><title>Checking your browser...</title>" +
                    "<script>document.cookie='c_token=1';document.cookie='c_time=1'</script></html>",
            ),
        )
        assertNull(
            detector.detect(
                status = 503,
                headers = emptyMap(),
                body = "<html><title>Checking your browser...</title>" +
                    "<script>JS_SHA1_NO_NODE_JS;document.cookie='c_token=1'</script></html>",
            ),
        )
    }

    @Test
    fun bodiesOutsideTheChallengeStatusesAnd5xxAreNeverCandidates() {
        val cloudFlareBody = "<html><title>Just a moment...</title></html>"

        assertNull(detector.detect(status = 200, headers = mapOf("cf-mitigated" to "challenge"), body = cloudFlareBody))
        assertNull(detector.detect(status = 204, headers = emptyMap(), body = cloudFlareBody))
        assertNull(detector.detect(status = 404, headers = emptyMap(), body = cloudFlareBody))
        assertNull(detector.detect(status = 302, headers = emptyMap(), body = cloudFlareBody))
        assertNull(detector.detect(status = 500, headers = emptyMap(), body = cloudFlareBody))
        assertNull(detector.detect(status = 502, headers = emptyMap(), body = cloudFlareBody))
        assertNull(detector.detect(status = 500, headers = emptyMap(), body = "<html><title>DDoS-Guard</title></html>"))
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
