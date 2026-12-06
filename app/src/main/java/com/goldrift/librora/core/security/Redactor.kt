package com.goldrift.librora.core.security

import java.util.Locale

object Redactor {
    const val REDACTED = "[redacted]"

    private val sensitiveParameterFragments = listOf(
        "token",
        "key",
        "password",
        "pass",
        "secret",
        "signature",
        "sig",
        "auth",
        "credential",
    )

    private val sensitiveHeaderSegments = setOf(
        "token",
        "secret",
        "password",
        "pass",
        "auth",
        "authorization",
        "cookie",
    )

    // The DiamWall 503 solver sends c_token and c_time as one replay cookie pair. The names are
    // protocol-specific and c_time alone reads as harmless, so they get an exact-name rule instead
    // of a fragment that would swallow ordinary parameters such as "time" or "runtime".
    private val diamWallCookieNames = setOf("c_token", "c_time")

    private val bearerToken = Regex("(?i)\\b(bearer\\s+)[A-Za-z0-9._~+/=-]+")
    private val diamWallCookieAssignment = Regex("(?i)\\b(c_token|c_time)=[^;&\\s'\"]*")
    private val urlPattern = Regex("[A-Za-z][A-Za-z0-9+.-]*://[^\\s\"'<>]+")

    fun redactUrl(url: String): String {
        val fragmentStart = url.indexOf('#')
        val fragment = if (fragmentStart >= 0) url.substring(fragmentStart) else ""
        val withoutFragment = if (fragmentStart >= 0) url.substring(0, fragmentStart) else url
        val queryStart = withoutFragment.indexOf('?')
        val query = if (queryStart >= 0) withoutFragment.substring(queryStart + 1) else ""
        val base = if (queryStart >= 0) withoutFragment.substring(0, queryStart) else withoutFragment
        val presigned = base.contains("requestdl", ignoreCase = true)
        val redactedBase = redactUserInfo(base)
        val redactedFragment = redactFragment(fragment, presigned)
        if (queryStart < 0) return redactedBase + redactedFragment
        return "$redactedBase?${redactParameters(query, presigned)}$redactedFragment"
    }

    fun redactHeader(name: String, value: String): String =
        if (isSensitiveHeader(name)) REDACTED else value

    fun redactHeaders(headers: Map<String, String>): Map<String, String> =
        headers.mapValues { (name, value) -> redactHeader(name, value) }

    fun redactText(text: String): String {
        val withoutBearerTokens = bearerToken.replace(text) { match ->
            match.groupValues[1] + REDACTED
        }
        val withoutDiamWallCookies = diamWallCookieAssignment.replace(withoutBearerTokens) { match ->
            match.groupValues[1] + "=" + REDACTED
        }
        return urlPattern.replace(withoutDiamWallCookies) { match -> redactUrl(match.value) }
    }

    private fun redactParameters(parameters: String, redactAllValues: Boolean): String =
        parameters.split('&').joinToString("&") { parameter ->
            val separator = parameter.indexOf('=')
            if (separator < 0) {
                parameter
            } else {
                val name = parameter.substring(0, separator)
                if (redactAllValues || isSensitiveParameter(name) || isDiamWallCookieParameter(name)) {
                    "$name=$REDACTED"
                } else {
                    parameter
                }
            }
        }

    private fun redactFragment(fragment: String, redactAllValues: Boolean): String {
        if (fragment.length <= 1 || !fragment.substring(1).contains('=')) return fragment
        return "#${redactParameters(fragment.substring(1), redactAllValues)}"
    }

    private fun isSensitiveParameter(name: String): Boolean {
        val normalized = name.lowercase(Locale.ROOT)
        return sensitiveParameterFragments.any(normalized::contains)
    }

    private fun isDiamWallCookieParameter(name: String): Boolean =
        name.lowercase(Locale.ROOT) in diamWallCookieNames

    private fun isSensitiveHeader(name: String): Boolean {
        val normalized = name.trim().lowercase(Locale.ROOT)
        if (normalized == "authorization" ||
            normalized == "proxy-authorization" ||
            normalized == "cookie" ||
            normalized == "set-cookie"
        ) {
            return true
        }
        val segments = normalized.split('-')
        if (segments.any { it in sensitiveHeaderSegments }) return true
        return normalized == "apikey" || normalized == "api-key" || normalized.endsWith("-key")
    }

    private fun redactUserInfo(url: String): String {
        val schemeSeparator = url.indexOf("://")
        val authorityStart = when {
            schemeSeparator >= 0 -> schemeSeparator + 3
            url.startsWith("//") -> 2
            else -> return url
        }
        val authorityEnd = url.indexOfAny(charArrayOf('/', '?', '#'), authorityStart)
            .let { if (it < 0) url.length else it }
        val atSign = url.lastIndexOf('@', authorityEnd - 1)
        if (atSign < authorityStart) return url
        return url.substring(0, authorityStart) + REDACTED + "@" + url.substring(atSign + 1)
    }
}
