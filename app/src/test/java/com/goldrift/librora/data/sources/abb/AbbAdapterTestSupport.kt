package com.goldrift.librora.data.sources.abb

import com.goldrift.librora.core.network.DnsResolver
import com.goldrift.librora.core.network.HostRateLimit
import com.goldrift.librora.core.network.HostRateLimiter
import com.goldrift.librora.core.network.HttpRequest
import com.goldrift.librora.core.network.HttpResponse
import com.goldrift.librora.core.network.HttpTransport
import com.goldrift.librora.core.network.ResponseClassifier
import com.goldrift.librora.core.network.RetryPolicy
import com.goldrift.librora.core.network.SourceHttpClient
import com.goldrift.librora.core.network.SourceUrlValidator
import java.net.InetAddress
import java.net.UnknownHostException

internal fun abbValidator(): SourceUrlValidator = SourceUrlValidator(
    DnsResolver { host ->
        if (host in KNOWN_HOSTS) listOf(PUBLIC_ADDRESS) else throw UnknownHostException(host)
    },
)

internal fun abbClassifier(): ResponseClassifier = ResponseClassifier(
    retryPolicy = RetryPolicy(
        maxAttempts = 1,
        baseDelayMillis = 1L,
        maxDelayMillis = 1L,
        random = { 1.0 },
    ),
)

internal fun abbRateLimiter(): HostRateLimiter = HostRateLimiter(
    rateForHost = { HostRateLimit(permitsPerSecond = 1_000.0, burst = 100) },
    globalConcurrency = 4,
    perHostConcurrency = 4,
    nowMillis = { 0L },
    sleep = {},
)

internal fun abbHttpClient(transport: HttpTransport): SourceHttpClient =
    AbbSourceHttpClient.create(
        validator = abbValidator(),
        rateLimiter = abbRateLimiter(),
        classifier = abbClassifier(),
        transport = transport,
        sleep = {},
    )

internal fun abbAdapter(
    transport: HttpTransport,
    baseUrl: String? = null,
): AbbSourceAdapter = AbbSourceAdapter(
    client = abbHttpClient(transport),
    baseUrlProvider = AbbBaseUrlProvider { baseUrl },
)

internal class AbbTransport(
    private val route: (HttpRequest) -> HttpResponse,
) : HttpTransport {
    val requests: MutableList<String> = mutableListOf()

    override suspend fun execute(request: HttpRequest): HttpResponse {
        requests += request.url
        return route(request)
    }
}

internal fun abbResponse(
    url: String,
    status: Int = 200,
    headers: Map<String, String> = emptyMap(),
    body: String = "",
): HttpResponse = HttpResponse(url = url, status = status, headers = headers, body = body)

private val PUBLIC_ADDRESS: InetAddress = InetAddress.getByName("93.184.216.34")

private val KNOWN_HOSTS = setOf("audiobookbay.lu", "www.audiobookbay.lu")
