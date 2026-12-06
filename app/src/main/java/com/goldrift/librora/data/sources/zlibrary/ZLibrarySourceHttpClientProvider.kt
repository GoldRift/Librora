package com.goldrift.librora.data.sources.zlibrary

import com.goldrift.librora.core.network.HostRateLimiter
import com.goldrift.librora.core.network.HttpTransport
import com.goldrift.librora.core.network.InitialRequestPolicy
import com.goldrift.librora.core.network.OkHttpTransport
import com.goldrift.librora.core.network.RedirectPolicy
import com.goldrift.librora.core.network.ResponseClassifier
import com.goldrift.librora.core.network.SourceHttpClient
import com.goldrift.librora.core.network.SourceUrlValidator
import com.goldrift.librora.core.network.UrlValidation
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay

/** A client scoped to the mirrors of one operation. Tests pass a lambda. */
fun interface ZLibraryHttpClientProvider {
    fun forHosts(allowedHosts: Set<String>): SourceHttpClient
}

/**
 * Builds a client per operation so only the currently selected mirrors are reachable. Redirects
 * must stay on the same host and are revalidated by [SourceUrlValidator] before they are followed.
 */
class ZLibrarySourceHttpClientProvider(
    private val validator: SourceUrlValidator = SourceUrlValidator(),
    private val rateLimiter: HostRateLimiter = HostRateLimiter(),
    private val classifier: ResponseClassifier = ResponseClassifier(),
    private val transport: HttpTransport = OkHttpTransport(),
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val validationDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ZLibraryHttpClientProvider {
    override fun forHosts(allowedHosts: Set<String>): SourceHttpClient {
        val hosts = allowedHosts.mapTo(mutableSetOf()) { it.lowercase(Locale.ROOT) }

        return SourceHttpClient(
            validator = validator,
            rateLimiter = rateLimiter,
            classifier = classifier,
            transport = transport,
            initialRequestPolicy = InitialRequestPolicy { url ->
                url.isHttps &&
                    url.username.isEmpty() &&
                    url.password.isEmpty() &&
                    url.port == HTTPS_PORT &&
                    url.host.lowercase(Locale.ROOT) in hosts
            },
            redirectPolicy = RedirectPolicy { from, to ->
                from.host.equals(to.host, ignoreCase = true) &&
                    to.host.lowercase(Locale.ROOT) in hosts &&
                    validator.validate(to.toString()) is UrlValidation.Valid
            },
            sleep = sleep,
            validationDispatcher = validationDispatcher,
        )
    }

    private companion object {
        const val HTTPS_PORT = 443
    }
}
