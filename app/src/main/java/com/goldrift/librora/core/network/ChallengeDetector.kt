package com.goldrift.librora.core.network

import java.util.Locale

enum class ChallengeProvider {
    CLOUDFLARE,
    DDOS_GUARD,
    DIAMWALL,
}

data class ChallengeSignal(
    val provider: ChallengeProvider,
    val marker: String,
    val solvable: Boolean = false,
)

class ChallengeDetector {
    fun detect(status: Int, headers: Map<String, String>, body: String?): ChallengeSignal? {
        val isChallengeStatus = status in CHALLENGE_STATUSES
        val isServerError = status in 500..599
        if (!isChallengeStatus && !isServerError) return null

        val loweredBody = body.orEmpty().lowercase(Locale.ROOT)
        val server = header(headers, "server").orEmpty().lowercase(Locale.ROOT)

        if (isChallengeStatus && isProofOfWorkPage(loweredBody)) {
            return ChallengeSignal(ChallengeProvider.DIAMWALL, PROOF_OF_WORK_MARKER, solvable = true)
        }

        // DiamWall answers its browser-only tier with a non-standard 517, so a 5xx body that is not
        // 503 can be that tier. Cloudflare and DDoS-Guard never appear here: they stay on 403, 429
        // and 503.
        // The 5xx branch skips the broad `diamwall` body marker: a transient error page that only
        // links cdn.diamwall.com is retryable and must not become a permanent block.
        if (isServerError && !isChallengeStatus) {
            if (server.contains(DIAMWALL_SERVER_MARKER)) {
                return ChallengeSignal(ChallengeProvider.DIAMWALL, DIAMWALL_SERVER_MARKER)
            }
            findMarker(loweredBody, DIAMWALL_5XX_MARKERS)?.let { marker ->
                return ChallengeSignal(ChallengeProvider.DIAMWALL, marker)
            }
            if (titleText(loweredBody)?.contains(DIAMWALL_SERVER_MARKER) == true) {
                return ChallengeSignal(ChallengeProvider.DIAMWALL, DIAMWALL_TITLE_MARKER)
            }
            // Without a DiamWall marker a 5xx stays a plain server error, so the classifier's
            // jittered 5xx retry still applies.
            return null
        }

        if (header(headers, "cf-mitigated") != null) {
            return ChallengeSignal(ChallengeProvider.CLOUDFLARE, "cf-mitigated")
        }
        findMarker(loweredBody, CLOUDFLARE_MARKERS)?.let { marker ->
            return ChallengeSignal(ChallengeProvider.CLOUDFLARE, marker)
        }

        if (server.contains(DDOS_GUARD_SERVER_MARKER)) {
            return ChallengeSignal(ChallengeProvider.DDOS_GUARD, DDOS_GUARD_SERVER_MARKER)
        }
        findMarker(loweredBody, DDOS_GUARD_MARKERS)?.let { marker ->
            return ChallengeSignal(ChallengeProvider.DDOS_GUARD, marker)
        }

        if (server.contains(DIAMWALL_SERVER_MARKER)) {
            return ChallengeSignal(ChallengeProvider.DIAMWALL, DIAMWALL_SERVER_MARKER)
        }
        findMarker(loweredBody, DIAMWALL_MARKERS)?.let { marker ->
            return ChallengeSignal(ChallengeProvider.DIAMWALL, marker)
        }

        return null
    }

    private fun findMarker(body: String, markers: List<String>): String? =
        markers.firstOrNull(body::contains)

    private fun titleText(loweredBody: String): String? =
        TITLE_ELEMENT.find(loweredBody)?.groupValues?.getOrNull(1)

    private fun isProofOfWorkPage(loweredBody: String): Boolean =
        PROOF_OF_WORK_SHA1_MARKERS.any(loweredBody::contains) &&
            PROOF_OF_WORK_MARKERS.all(loweredBody::contains)

    private fun header(headers: Map<String, String>, name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    private companion object {
        val CHALLENGE_STATUSES = setOf(403, 429, 503)

        // The captured page spells the library marker uppercase, as JS_SHA1_NO_NODE_JS and
        // JS_SHA1_NO_COMMON_JS; ROADMAP §3.6 hyphenates it as js-sha1.
        const val PROOF_OF_WORK_MARKER = "js_sha1"
        val PROOF_OF_WORK_SHA1_MARKERS = listOf("js_sha1", "js-sha1")
        val PROOF_OF_WORK_MARKERS = listOf(
            "checking your browser",
            "c_token=",
            "c_time=",
        )

        val CLOUDFLARE_MARKERS = listOf(
            "just a moment...",
            "attention required",
            "cf-browser-verification",
            "cf-chl-",
        )

        const val DDOS_GUARD_SERVER_MARKER = "ddos-guard"
        val DDOS_GUARD_MARKERS = listOf(
            "ddos-guard",
            "ddosguard",
            "/.well-known/ddos-guard/",
            "ddos protection",
        )

        const val DIAMWALL_SERVER_MARKER = "diamwall"
        val DIAMWALL_MARKERS = listOf(
            "access denied | diamwall",
            "/.well-known/diamwall/",
            "diamwall",
            "protected by diamwall",
        )
        val DIAMWALL_5XX_MARKERS = listOf(
            "access denied | diamwall",
            "/.well-known/diamwall/",
            "protected by diamwall",
        )
        const val DIAMWALL_TITLE_MARKER = "title:diamwall"
        val TITLE_ELEMENT = Regex("<title[^>]*>([^<]*)</title>")
    }
}
