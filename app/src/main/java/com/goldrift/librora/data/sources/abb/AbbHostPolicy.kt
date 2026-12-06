package com.goldrift.librora.data.sources.abb

import com.goldrift.librora.core.network.InitialRequestPolicy
import com.goldrift.librora.core.network.RedirectPolicy
import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class AbbBaseUrlRefusal {
    MALFORMED_URL,
    NOT_HTTPS,
    USERINFO_PRESENT,
    NON_STANDARD_PORT,
    EMPTY_HOST,
    HOST_NOT_ALLOWED,
}

sealed interface AbbBaseUrlValidation {
    data class Valid(val url: HttpUrl) : AbbBaseUrlValidation

    data class Refused(
        val reason: AbbBaseUrlRefusal,
        val value: String,
    ) : AbbBaseUrlValidation
}

object AbbHostPolicy {
    const val DEFAULT_BASE_URL = "https://audiobookbay.lu"

    val ALLOWED_HOSTS: Set<String> = setOf("audiobookbay.lu", "www.audiobookbay.lu")

    fun validateBaseUrl(configured: String?): AbbBaseUrlValidation {
        val candidate = configured?.trim().takeUnless { it.isNullOrEmpty() } ?: DEFAULT_BASE_URL
        if (hasUserInfo(candidate)) {
            return AbbBaseUrlValidation.Refused(AbbBaseUrlRefusal.USERINFO_PRESENT, candidate)
        }
        val url = candidate.toHttpUrlOrNull()
            ?: return AbbBaseUrlValidation.Refused(AbbBaseUrlRefusal.MALFORMED_URL, candidate)
        if (!url.isHttps) {
            return AbbBaseUrlValidation.Refused(AbbBaseUrlRefusal.NOT_HTTPS, candidate)
        }
        if (url.port != HTTPS_PORT) {
            return AbbBaseUrlValidation.Refused(AbbBaseUrlRefusal.NON_STANDARD_PORT, candidate)
        }
        if (url.host.isEmpty()) {
            return AbbBaseUrlValidation.Refused(AbbBaseUrlRefusal.EMPTY_HOST, candidate)
        }
        if (!isAllowedHost(url.host)) {
            return AbbBaseUrlValidation.Refused(AbbBaseUrlRefusal.HOST_NOT_ALLOWED, candidate)
        }
        return AbbBaseUrlValidation.Valid(url)
    }

    fun isAllowedHost(host: String): Boolean = host.lowercase(Locale.ROOT) in ALLOWED_HOSTS

    fun initialRequestPolicy(): InitialRequestPolicy = InitialRequestPolicy { url ->
        url.isHttps &&
            url.username.isEmpty() &&
            url.password.isEmpty() &&
            url.port == HTTPS_PORT &&
            isAllowedHost(url.host)
    }

    fun redirectPolicy(): RedirectPolicy = RedirectPolicy { from, to ->
        from.host == to.host && isAllowedHost(from.host) && isAllowedHost(to.host)
    }

    private fun hasUserInfo(rawUrl: String): Boolean {
        val schemeEnd = rawUrl.indexOf("://")
        if (schemeEnd < 0) return false
        val authorityStart = schemeEnd + 3
        var authorityEnd = authorityStart
        while (authorityEnd < rawUrl.length && rawUrl[authorityEnd] !in AUTHORITY_TERMINATORS) {
            authorityEnd++
        }
        return '@' in rawUrl.substring(authorityStart, authorityEnd)
    }

    private const val HTTPS_PORT = 443
    private const val AUTHORITY_TERMINATORS = "/?#"
}
