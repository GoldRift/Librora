package com.goldrift.librora.data.sources.zlibrary

/**
 * The two values a DiamWall 503 page expects a client to solve: the proof-of-work seed and the
 * digest byte index the counter comparison reads.
 */
data class DiamWallChallenge(
    val seed: String,
    val comparisonByteIndex: Int,
)
