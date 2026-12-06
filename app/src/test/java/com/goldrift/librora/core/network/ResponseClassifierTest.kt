package com.goldrift.librora.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ResponseClassifierTest {
    private val classifier = ResponseClassifier(
        retryPolicy = RetryPolicy(random = { 1.0 }),
        nowMillis = { NOW_MILLIS },
    )

    @Test
    fun challengeWinsOverRetryAfterAndBackoff() {
        val cloudflare = classifier.classify(
            status = 403,
            headers = mapOf("Retry-After" to "120", "cf-mitigated" to "challenge"),
            body = "<html><title>Just a moment...</title></html>",
        )
        val challengeOn429 = classifier.classify(
            status = 429,
            headers = mapOf("Retry-After" to "120"),
            body = "<html><title>Attention Required</title></html>",
        )
        val challengeOn503 = classifier.classify(
            status = 503,
            headers = mapOf("Retry-After" to "120"),
            body = "<html><title>DDoS-Guard</title></html>",
        )

        assertEquals(ResponseAction.CHALLENGE, cloudflare.action)
        assertEquals(ChallengeProvider.CLOUDFLARE, cloudflare.challenge?.provider)
        assertEquals(ResponseAction.CHALLENGE, challengeOn429.action)
        assertEquals(ResponseAction.CHALLENGE, challengeOn503.action)
        assertNull(cloudflare.retryAfterMillis)
    }

    @Test
    fun browserOnlyDiamWallIsAChallengeAndIsNeverBackedOff() {
        val decision = classifier.classify(
            status = 517,
            headers = mapOf("Retry-After" to "120"),
            body = diamWallFixture("diamwall_v2.html"),
        )

        assertEquals(ResponseAction.CHALLENGE, decision.action)
        assertEquals(ChallengeProvider.DIAMWALL, decision.challenge?.provider)
        assertEquals(false, decision.challenge?.solvable)
        assertNull(decision.retryAfterMillis)
        assertNull(decision.retryDelayMillis)
        assertNull(decision.hostCooldownMillis)
    }

    @Test
    fun proofOfWorkPageReachesTheSolverBeforeAnyBackoff() {
        val decision = classifier.classify(
            status = 503,
            headers = mapOf("Retry-After" to "120"),
            body = diamWallFixture("diamwall_503.html"),
        )

        assertEquals(ResponseAction.CHALLENGE, decision.action)
        assertEquals(ChallengeProvider.DIAMWALL, decision.challenge?.provider)
        assertEquals(true, decision.challenge?.solvable)
        assertNull(decision.retryAfterMillis)
        assertNull(decision.retryDelayMillis)
    }

    @Test
    fun plain503WithoutAChallengeMarkerStillRetries() {
        val decision = classifier.classify(
            status = 503,
            headers = emptyMap(),
            body = "<html>Service unavailable</html>",
            attempt = 1,
        )

        assertEquals(ResponseAction.RETRY, decision.action)
        assertNotNull(decision.retryDelayMillis)
    }

    @Test
    fun cloudflare403StillClassifiesAsCloudflare() {
        val decision = classifier.classify(
            status = 403,
            headers = mapOf("Server" to "cloudflare"),
            body = "<html><head><title>Just a moment...</title></head></html>",
        )

        assertEquals(ResponseAction.CHALLENGE, decision.action)
        assertEquals(ChallengeProvider.CLOUDFLARE, decision.challenge?.provider)
        assertEquals(false, decision.challenge?.solvable)
    }

    @Test
    fun retryAfterSecondsWinsOverJitteredBackoff() {
        val decision = classifier.classify(
            status = 429,
            headers = mapOf("retry-after" to "120"),
        )

        assertEquals(ResponseAction.COOLDOWN, decision.action)
        assertEquals(120_000L, decision.retryAfterMillis)
        assertEquals(120_000L, decision.hostCooldownMillis)
        assertNull(decision.retryDelayMillis)
    }

    @Test
    fun retryAfterHttpDateWinsOverJitteredBackoff() {
        val decision = classifier.classify(
            status = 503,
            headers = mapOf("Retry-After" to "Wed, 21 Oct 2015 07:28:00 GMT"),
        )

        assertEquals(ResponseAction.COOLDOWN, decision.action)
        assertEquals(30_000L, decision.retryAfterMillis)
        assertEquals(30_000L, decision.hostCooldownMillis)
    }

    @Test
    fun pastHttpDateBecomesZeroCooldown() {
        val decision = classifier.classify(
            status = 503,
            headers = mapOf("Retry-After" to "Wed, 21 Oct 2015 07:27:00 GMT"),
        )

        assertEquals(ResponseAction.COOLDOWN, decision.action)
        assertEquals(0L, decision.retryAfterMillis)
    }

    @Test
    fun invalidRetryAfterFallsThroughToBackoff() {
        val decision = classifier.classify(
            status = 429,
            headers = mapOf("Retry-After" to "later"),
        )

        assertEquals(ResponseAction.RETRY, decision.action)
        assertEquals(500L, decision.retryDelayMillis)
        assertEquals(60_000L, decision.hostCooldownMillis)
    }

    @Test
    fun retryAfterOnANonRetryableStatusIsPermanentButCoolsTheHost() {
        val decision = classifier.classify(
            status = 403,
            headers = mapOf("Retry-After" to "120"),
        )
        val withoutHeader = classifier.classify(status = 403)

        assertEquals(ResponseAction.PERMANENT, decision.action)
        assertNull(decision.retryAfterMillis)
        assertEquals(120_000L, decision.hostCooldownMillis)
        assertNull(withoutHeader.hostCooldownMillis)
    }

    @Test
    fun retryAfterOnSuccessStaysSuccess() {
        val decision = classifier.classify(
            status = 200,
            headers = mapOf("Retry-After" to "120"),
        )

        assertEquals(ResponseAction.SUCCESS, decision.action)
        assertNull(decision.hostCooldownMillis)
    }

    @Test
    fun jitteredBackoffAppliesTo429AndFiveHundreds() {
        val tooManyRequests = classifier.classify(status = 429)
        val serverError = classifier.classify(status = 500)
        val unavailable = classifier.classify(status = 503)

        assertEquals(ResponseAction.RETRY, tooManyRequests.action)
        assertEquals(500L, tooManyRequests.retryDelayMillis)
        assertEquals(60_000L, tooManyRequests.hostCooldownMillis)
        assertEquals(ResponseAction.RETRY, serverError.action)
        assertEquals(500L, serverError.retryDelayMillis)
        assertNull(serverError.hostCooldownMillis)
        assertEquals(ResponseAction.RETRY, unavailable.action)
        assertNull(unavailable.hostCooldownMillis)
    }

    @Test
    fun fifthFailedAttemptIsExhausted() {
        val exhausted429 = classifier.classify(status = 429, attempt = 5)
        val exhausted503 = classifier.classify(status = 503, attempt = 6)

        assertEquals(ResponseAction.EXHAUSTED, exhausted429.action)
        assertNull(exhausted429.retryDelayMillis)
        assertEquals(60_000L, exhausted429.hostCooldownMillis)
        assertEquals(ResponseAction.EXHAUSTED, exhausted503.action)
    }

    @Test
    fun firstFourFailedAttemptsCanRetry() {
        val decisions = (1..4).map { attempt -> classifier.classify(status = 500, attempt = attempt) }

        assertEquals(listOf(500L, 1000L, 2000L, 4000L), decisions.map { it.retryDelayMillis })
        assertEquals(List(4) { ResponseAction.RETRY }, decisions.map { it.action })
    }

    @Test
    fun otherClientErrorsArePermanent() {
        val notFound = classifier.classify(status = 404)
        val unauthorized = classifier.classify(status = 401)
        val forbidden = classifier.classify(status = 403)

        assertEquals(ResponseAction.PERMANENT, notFound.action)
        assertEquals(ResponseAction.PERMANENT, unauthorized.action)
        assertEquals(ResponseAction.PERMANENT, forbidden.action)
    }

    @Test
    fun transportFailureSharesTheRetryBudgetAndJitteredBackoff() {
        val first = classifier.classifyTransportFailure(1)
        val exhausted = classifier.classifyTransportFailure(5)

        assertEquals(ResponseAction.RETRY, first.action)
        assertEquals(500L, first.retryDelayMillis)
        assertEquals(ResponseAction.EXHAUSTED, exhausted.action)
    }

    @Test
    fun successCoversTwoHundreds() {
        assertEquals(ResponseAction.SUCCESS, classifier.classify(status = 200).action)
        assertEquals(ResponseAction.SUCCESS, classifier.classify(status = 204).action)
        assertEquals(ResponseAction.SUCCESS, classifier.classify(status = 206).action)
    }

    @Test
    fun nonSuccessThreeHundredsArePermanent() {
        assertEquals(ResponseAction.PERMANENT, classifier.classify(status = 304).action)
    }

    private companion object {
        const val NOW_MILLIS = 1_445_412_450_000L
    }
}
