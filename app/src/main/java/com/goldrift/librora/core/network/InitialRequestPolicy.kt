package com.goldrift.librora.core.network

import okhttp3.HttpUrl

/** Gate for the first hop of a request. Redirect hops use [RedirectPolicy] instead. */
fun interface InitialRequestPolicy {
    fun allows(url: HttpUrl): Boolean

    companion object {
        val AllowAll = InitialRequestPolicy { true }
    }
}
