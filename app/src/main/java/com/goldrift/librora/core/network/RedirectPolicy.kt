package com.goldrift.librora.core.network

import okhttp3.HttpUrl

fun interface RedirectPolicy {
    fun allows(from: HttpUrl, to: HttpUrl): Boolean

    companion object {
        val AllowAll = RedirectPolicy { _, _ -> true }
    }
}
