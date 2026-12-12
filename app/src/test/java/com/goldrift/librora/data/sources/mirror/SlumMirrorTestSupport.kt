package com.goldrift.librora.data.sources.mirror

import com.goldrift.librora.core.network.HostRateLimit
import com.goldrift.librora.core.network.HostRateLimiter
import com.goldrift.librora.core.network.HttpRequest
import com.goldrift.librora.core.network.HttpResponse
import com.goldrift.librora.core.network.HttpTransport
import com.goldrift.librora.core.network.ResponseClassifier
import com.goldrift.librora.core.network.RetryPolicy
import com.goldrift.librora.core.network.SourceHttpClient
import com.goldrift.librora.core.network.SourceUrlValidator
import java.io.IOException
import java.util.Collections

internal class FakeClock(var now: Long = 1_000_000L) {
    fun advance(millis: Long) {
        now += millis
    }
}

internal class MemorySlumMirrorStore(
    var mirrors: List<SlumMirror> = emptyList(),
) : SlumMirrorStore {
    override suspend fun load(): List<SlumMirror> = mirrors

    override suspend fun save(mirrors: List<SlumMirror>) {
        this.mirrors = mirrors
    }
}

internal class SlumTransport(
    private val pages: Map<MirrorService, String>,
    val failing: MutableSet<MirrorService> = mutableSetOf(),
) : HttpTransport {
    val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())

    override suspend fun execute(request: HttpRequest): HttpResponse {
        requests += request.url
        val service = MirrorService.entries.firstOrNull {
            request.url == SlumMirrorCatalogue.SLUM_BASE_URL + it.slumPage
        } ?: error("Unexpected request ${request.url}")
        if (service in failing) throw IOException("offline")
        return HttpResponse(
            url = request.url,
            status = 200,
            headers = emptyMap(),
            body = pages[service].orEmpty(),
        )
    }

    fun requestsFor(service: MirrorService): Int =
        requests.count { it == SlumMirrorCatalogue.SLUM_BASE_URL + service.slumPage }
}

internal fun buildCatalogue(
    transport: HttpTransport,
    store: SlumMirrorStore = MemorySlumMirrorStore(),
    clock: FakeClock = FakeClock(),
    validator: SourceUrlValidator = testValidator(),
    refreshScope: kotlinx.coroutines.CoroutineScope =
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Unconfined),
): SlumMirrorCatalogue {
    val limiter = HostRateLimiter(
        rateForHost = { HostRateLimit(permitsPerSecond = 1_000.0, burst = 100) },
        globalConcurrency = 4,
        perHostConcurrency = 4,
        nowMillis = { clock.now },
        sleep = {},
    )
    val client = SourceHttpClient(
        validator = validator,
        rateLimiter = limiter,
        classifier = ResponseClassifier(retryPolicy = RetryPolicy(maxAttempts = 1)),
        transport = transport,
        sleep = {},
        // Unconfined keeps background refreshes on the test scheduler instead of real IO threads.
        validationDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
    )
    return SlumMirrorCatalogue(
        client = client,
        parser = SlumMirrorParser(validator),
        store = store,
        nowMillis = { clock.now },
        parseDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
        refreshScope = refreshScope,
    )
}
