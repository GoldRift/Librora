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
    ): DiamWallAnswer? = solvePow(
        seed = challenge.seed,
        comparisonByteIndex = challenge.comparisonByteIndex,
        expectedHex = EXPECTED_HEX,
        maxCounter = maxCounter,
    )

    fun solvePow(
        seed: String,
        comparisonByteIndex: Int,
        expectedHex: String,
        maxCounter: Int,
    ): DiamWallAnswer? {
        val expected = parseExpectedHex(expectedHex) ?: return null
        if (maxCounter < 0) return null
        if (comparisonByteIndex !in 0..SHA_1_DIGEST_BYTES - expected.size) return null
        val digest = MessageDigest.getInstance(SHA_1)
        val startedAt = System.nanoTime()

        for (counter in 0..maxCounter) {
            val candidate = seed + counter
            val hash = digest.digest(candidate.toByteArray(Charsets.UTF_8))
            val matches = expected.indices.all { offset ->
                (hash[comparisonByteIndex + offset].toInt() and UNSIGNED_BYTE) ==
                    (expected[offset].toInt() and UNSIGNED_BYTE)
            }
            if (matches) {
                val elapsedSeconds = (System.nanoTime() - startedAt) / NANOS_PER_SECOND
                return DiamWallAnswer(answer = candidate, elapsedSeconds = elapsedSeconds)
            }
        }
        return null
    }

    private fun parseExpectedHex(expectedHex: String): ByteArray? {
        if (expectedHex.isEmpty() || expectedHex.length % 2 != 0) return null
        val bytes = ByteArray(expectedHex.length / 2)
        for (i in bytes.indices) {
            val hi = expectedHex[2 * i].digitToIntOrNull(HEX_RADIX) ?: return null
            val lo = expectedHex[2 * i + 1].digitToIntOrNull(HEX_RADIX) ?: return null
            bytes[i] = ((hi shl 4) or lo).toByte()
        }
        return bytes
    }

    private companion object {
        const val SHA_1 = "SHA-1"
        const val SHA_1_DIGEST_BYTES = 20
        const val DEFAULT_MAX_COUNTER = 1_000_000
        const val NANOS_PER_SECOND = 1_000_000_000L
        const val UNSIGNED_BYTE = 0xFF
        const val HEX_RADIX = 16

        // The DiamWall page compares digest bytes 0xb0 then 0x0b at the compared index.
        const val EXPECTED_HEX = "b00b"
    }
}
