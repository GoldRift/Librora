package com.goldrift.librora.data.sources.zlibrary

import java.security.MessageDigest

data class DiamWallAnswer(val answer: String, val elapsedSeconds: Long)

/**
 * Replays the 503 page's own brute-force loop: SHA-1 over the seed followed by the decimal counter,
 * first match wins. The page reloads itself immediately after it writes the cookies, so the counter
 * search has to finish inside the caller's request attempt.
 */
class DiamWallSolver {
    fun solve(
        challenge: DiamWallChallenge,
        maxCounter: Int = DEFAULT_MAX_COUNTER,
    ): DiamWallAnswer? {
        val index = challenge.comparisonByteIndex
        val digest = MessageDigest.getInstance(SHA_1)
        // The parser only ever derives a single hex digit, so its index already sits in 0..15, but a
        // caller can build the challenge directly, and an index that cannot address two digest
        // bytes would read past the end of the SHA-1 hash.
        if (index !in 0..SHA_1_DIGEST_BYTES - 2) return null
        val startedAt = System.nanoTime()

        for (counter in 0..maxCounter) {
            val candidate = challenge.seed + counter
            val hash = digest.digest(candidate.toByteArray(Charsets.UTF_8))
            if ((hash[index].toInt() and UNSIGNED_BYTE) == FIRST_BYTE &&
                (hash[index + 1].toInt() and UNSIGNED_BYTE) == SECOND_BYTE
            ) {
                val elapsedSeconds = (System.nanoTime() - startedAt) / NANOS_PER_SECOND
                return DiamWallAnswer(answer = candidate, elapsedSeconds = elapsedSeconds)
            }
        }
        return null
    }

    private companion object {
        const val SHA_1 = "SHA-1"
        const val SHA_1_DIGEST_BYTES = 20
        const val DEFAULT_MAX_COUNTER = 1_000_000
        const val NANOS_PER_SECOND = 1_000_000_000L
        const val UNSIGNED_BYTE = 0xFF

        // The page stops at the first digest carrying these two bytes at the compared index; the
        // values come from its `(s[n1]===0xb0)&&(s[n1+0x1]===0xb)` check, not from the protocol.
        const val FIRST_BYTE = 0xb0
        const val SECOND_BYTE = 0x0b
    }
}
