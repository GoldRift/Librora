package com.goldrift.librora.data.sources.zlibrary

object DiamWallChallengeHeaders {
    // The page sets c_token and c_time with two separate document.cookie writes, and a browser
    // replays both on the reload, so the solved pair travels as one Cookie header.
    fun build(answer: String, elapsedSeconds: Long): Map<String, String> =
        mapOf("Cookie" to "c_token=$answer; c_time=$elapsedSeconds")
}
