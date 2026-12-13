package com.goldrift.librora.data.sources.zlibrary

import com.goldrift.librora.core.database.SourceState
import com.goldrift.librora.core.database.SourceStateDao
import com.goldrift.librora.core.model.SourceId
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

internal fun zLibraryMirror(url: String): SlumMirror = SlumMirror(
    service = MirrorService.ZLIBRARY,
    url = url.trimEnd('/'),
    host = url.removePrefix("https://").substringBefore('/'),
    status = SlumStatus.UP,
    protection = Protection.DIAMWALL,
    httpStatus = 200,
    latencyMs = 10L,
)

internal fun zLibraryValidator(): SourceUrlValidator = SourceUrlValidator(
    DnsResolver { host ->
        if (host in KNOWN_HOSTS) listOf(PUBLIC_ADDRESS) else throw UnknownHostException(host)
    },
)

internal fun zLibraryClassifier(): ResponseClassifier = ResponseClassifier(
    retryPolicy = RetryPolicy(
        maxAttempts = 1,
        baseDelayMillis = 1L,
        maxDelayMillis = 1L,
        random = { 1.0 },
    ),
)

internal fun zLibraryRateLimiter(): HostRateLimiter = HostRateLimiter(
    rateForHost = { HostRateLimit(permitsPerSecond = 1_000.0, burst = 100) },
    globalConcurrency = 4,
    perHostConcurrency = 4,
    nowMillis = { 0L },
    sleep = {},
)

internal fun zLibraryHttpClientProvider(transport: HttpTransport): ZLibraryHttpClientProvider =
    ZLibrarySourceHttpClientProvider(
        validator = zLibraryValidator(),
        rateLimiter = zLibraryRateLimiter(),
        classifier = zLibraryClassifier(),
        transport = transport,
        sleep = {},
        validationDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
    )

internal class ZLibraryTransport(
    private val route: suspend (HttpRequest) -> HttpResponse,
) : HttpTransport {
    val requests: MutableList<HttpRequest> = mutableListOf()

    val urls: List<String> get() = requests.map(HttpRequest::url)

    val cookieHeaders: List<String>
        get() = requests.mapNotNull { request ->
            request.headers.entries
                .firstOrNull { header -> header.key.equals("Cookie", ignoreCase = true) }
                ?.value
        }

    override suspend fun execute(request: HttpRequest): HttpResponse {
        requests += request
        return route(request)
    }
}

internal fun zLibraryResponse(
    url: String,
    status: Int = 200,
    headers: Map<String, String> = emptyMap(),
    body: String = "",
): HttpResponse = HttpResponse(url = url, status = status, headers = headers, body = body)

internal class InMemorySourceStateDao(initial: List<SourceState> = emptyList()) : SourceStateDao {
    private val rows = initial.associateBy { it.sourceId }.toMutableMap()

    override suspend fun insert(state: SourceState) {
        check(rows.put(state.sourceId, state) == null) { "Duplicate ${state.sourceId}" }
    }

    override suspend fun upsert(state: SourceState) {
        rows[state.sourceId] = state
    }

    override suspend fun update(state: SourceState) {
        rows[state.sourceId] = state
    }

    override suspend fun deleteById(sourceId: SourceId) {
        rows.remove(sourceId)
    }

    override suspend fun getById(sourceId: SourceId): SourceState? = rows[sourceId]

    override suspend fun getAll(): List<SourceState> = rows.values.sortedBy { it.sourceId.value }

    override fun observeAll(): Flow<List<SourceState>> = flowOf(rows.values.sortedBy { it.sourceId.value })
}

private val PUBLIC_ADDRESS: InetAddress = InetAddress.getByName("93.184.216.34")

private val KNOWN_HOSTS = setOf("z-lib.gd", "z-lib.sk", "z-lib.fm")
