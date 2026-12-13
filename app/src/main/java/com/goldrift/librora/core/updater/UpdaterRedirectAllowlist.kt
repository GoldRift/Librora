package com.goldrift.librora.core.updater

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object UpdaterRedirectAllowlist {

    fun allows(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        return parsed.isHttps && parsed.host in ALLOWED_HOSTS
    }

    private val ALLOWED_HOSTS = setOf("github.com", "objects.githubusercontent.com")
}
