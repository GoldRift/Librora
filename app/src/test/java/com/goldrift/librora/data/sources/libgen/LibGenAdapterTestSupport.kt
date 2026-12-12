package com.goldrift.librora.data.sources.libgen

import com.goldrift.librora.core.network.DnsResolver
import com.goldrift.librora.core.network.HostRateLimit
import com.goldrift.librora.core.network.HostRateLimiter
import com.goldrift.librora.core.network.HttpRequest
import com.goldrift.librora.core.network.HttpResponse
import com.goldrift.librora.core.network.HttpTransport
import com.goldrift.librora.core.network.ResponseClassifier
import com.goldrift.librora.core.network.RetryPolicy
import com.goldrift.librora.core.network.SourceUrlValidator
import com.goldrift.librora.data.sources.mirror.MirrorService
import com.goldrift.librora.data.sources.mirror.Protection
import com.goldrift.librora.data.sources.mirror.SlumMirror
import com.goldrift.librora.data.sources.mirror.SlumStatus
import java.net.InetAddress
import java.net.UnknownHostException

internal fun libGenMirror(url: String): SlumMirror = SlumMirror(
    service = MirrorService.LIBGEN,
    url = url.trimEnd('/'),
    host = url.removePrefix("https://").substringBefore('/'),
    status = SlumStatus.UP,
    protection = Protection.NONE,
    httpStatus = 200,
    latencyMs = 10L,
)

internal fun libGenValidator(): SourceUrlValidator = SourceUrlValidator(
    DnsResolver { host ->
        if (host in KNOWN_HOSTS) listOf(PUBLIC_ADDRESS) else throw UnknownHostException(host)
    },
)

internal fun libGenClassifier(): ResponseClassifier = ResponseClassifier(
    retryPolicy = RetryPolicy(
        maxAttempts = 1,
        baseDelayMillis = 1L,
        maxDelayMillis = 1L,
        random = { 1.0 },
    ),
)

internal fun libGenRateLimiter(): HostRateLimiter = HostRateLimiter(
    rateForHost = { HostRateLimit(permitsPerSecond = 1_000.0, burst = 100) },
    globalConcurrency = 4,
    perHostConcurrency = 4,
    nowMillis = { 0L },
    sleep = {},
)

internal fun libGenHttpClientProvider(transport: HttpTransport): LibGenHttpClientProvider =
    LibGenSourceHttpClientProvider(
        validator = libGenValidator(),
        rateLimiter = libGenRateLimiter(),
        classifier = libGenClassifier(),
        transport = transport,
        sleep = {},
        validationDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
    )

internal class LibGenTransport(
    private val route: suspend (HttpRequest) -> HttpResponse,
) : HttpTransport {
    val requests: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    override suspend fun execute(request: HttpRequest): HttpResponse {
        requests += request.url
        return route(request)
    }
}

internal fun libGenResponse(
    url: String,
    status: Int = 200,
    headers: Map<String, String> = emptyMap(),
    body: String = "",
): HttpResponse = HttpResponse(url = url, status = status, headers = headers, body = body)

internal const val NOT_LIBGEN_PAGE = "<html><head><title>Example Domain</title></head><body>hi</body></html>"

internal const val CLOUDFLARE_CHALLENGE =
    "<html><head><title>Just a moment...</title></head><body>checking</body></html>"

private val PUBLIC_ADDRESS: InetAddress = InetAddress.getByName("93.184.216.34")

private val KNOWN_HOSTS = setOf(
    "libgen.li",
    "libgen.is",
    "libgen.bz",
    "libgen.gl",
    "libgen.la",
    "libgen.vg",
)
