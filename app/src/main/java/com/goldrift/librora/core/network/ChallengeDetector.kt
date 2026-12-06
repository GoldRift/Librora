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
)

class ChallengeDetector {
    fun detect(status: Int, headers: Map<String, String>, body: String?): ChallengeSignal? {
        if (status !in CHALLENGE_STATUSES) return null

        val loweredBody = body.orEmpty().lowercase(Locale.ROOT)
        val server = header(headers, "server").orEmpty().lowercase(Locale.ROOT)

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

    private fun header(headers: Map<String, String>, name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    private companion object {
        val CHALLENGE_STATUSES = setOf(403, 429, 503)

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
            "diamwall",
            "protected by diamwall",
        )
    }
}
