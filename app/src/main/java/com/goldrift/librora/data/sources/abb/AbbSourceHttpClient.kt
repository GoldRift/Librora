package com.goldrift.librora.data.sources.abb

import com.goldrift.librora.core.network.HostRateLimiter
import com.goldrift.librora.core.network.HttpTransport
import com.goldrift.librora.core.network.OkHttpTransport
import com.goldrift.librora.core.network.ResponseClassifier
import com.goldrift.librora.core.network.SourceHttpClient
import com.goldrift.librora.core.network.SourceUrlValidator
import kotlinx.coroutines.delay

object AbbSourceHttpClient {
    fun create(
        validator: SourceUrlValidator = SourceUrlValidator(),
        rateLimiter: HostRateLimiter = HostRateLimiter(),
        classifier: ResponseClassifier = ResponseClassifier(),
        transport: HttpTransport = OkHttpTransport(),
        maxRedirects: Int = SourceHttpClient.DEFAULT_MAX_REDIRECTS,
        sleep: suspend (Long) -> Unit = { delay(it) },
    ): SourceHttpClient = SourceHttpClient(
        validator = validator,
        rateLimiter = rateLimiter,
        classifier = classifier,
        transport = transport,
        maxRedirects = maxRedirects,
        initialRequestPolicy = AbbHostPolicy.initialRequestPolicy(),
        redirectPolicy = AbbHostPolicy.redirectPolicy(),
        sleep = sleep,
    )
}
