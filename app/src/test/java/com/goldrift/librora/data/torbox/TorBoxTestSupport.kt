package com.goldrift.librora.data.torbox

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
import java.util.concurrent.CopyOnWriteArrayList
import okhttp3.HttpUrl.Companion.toHttpUrl

internal const val TORBOX_KEY = "torbox-test-key-0000"
internal const val TORBOX_API = "https://api.torbox.app/v1/api"
internal const val BOOK_HASH = "0123456789abcdef0123456789abcdef01234567"
internal const val BOOK_MAGNET = "magnet:?xt=urn:btih:$BOOK_HASH&dn=The+Cookbook"

internal class TorBoxTransport(
    private val route: (HttpRequest) -> HttpResponse,
) : HttpTransport {
    val requests: MutableList<HttpRequest> = CopyOnWriteArrayList()

    override suspend fun execute(request: HttpRequest): HttpResponse {
        requests += request
        return route(request)
    }
}

internal fun torBoxHttpClient(transport: HttpTransport): SourceHttpClient = SourceHttpClient(
    validator = torBoxValidator(),
    rateLimiter = torBoxRateLimiter(),
    classifier = torBoxClassifier(),
    transport = transport,
    sleep = {},
)

internal fun torBoxApi(transport: HttpTransport, apiKey: String = TORBOX_KEY): TorBoxApi =
    TorBoxApi(http = torBoxHttpClient(transport), apiKey = apiKey)

internal fun torBoxClient(transport: HttpTransport, apiKey: String? = TORBOX_KEY): TorBoxClient =
    TorBoxClient(
        apiKey = { apiKey },
        transport = transport,
        validator = torBoxValidator(),
        rateLimiter = torBoxRateLimiter(),
        classifier = torBoxClassifier(),
        sleep = {},
    )

/** Runs [block] and returns the [TorBoxError] it must throw. */
internal suspend fun torBoxError(block: suspend () -> Unit): TorBoxError =
    try {
        block()
        throw AssertionError("Expected a TorBoxError")
    } catch (error: TorBoxError) {
        error
    }

internal fun HttpRequest.query(name: String): String? = url.toHttpUrl().queryParameter(name)

internal fun torBoxResponse(
    request: HttpRequest,
    body: String,
    status: Int = 200,
    headers: Map<String, String> = emptyMap(),
): HttpResponse = HttpResponse(url = request.url, status = status, headers = headers, body = body)

internal fun successEnvelope(data: String): String =
    """{"success":true,"error":null,"detail":null,"data":$data}"""

internal fun failureEnvelope(detail: String): String =
    """{"success":false,"error":"BAD_REQUEST","detail":"$detail"}"""

internal fun torrentJson(
    id: Long,
    hash: String = "%040x".format(id),
    name: String = "book-$id",
    state: String = "downloading",
    downloadFinished: Boolean = false,
    cached: Boolean = false,
    progress: String = "0",
    size: Long = 0L,
    files: String = "[]",
): String = """{"id":$id,"hash":"$hash","name":"$name","download_state":"$state",""" +
    """"download_finished":$downloadFinished,"cached":$cached,"progress":$progress,""" +
    """"size":$size,"files":$files}"""

internal fun torrentArray(vararg torrents: String): String =
    successEnvelope(torrents.joinToString(separator = ",", prefix = "[", postfix = "]"))

internal fun torrentPage(
    count: Int,
    firstId: Long = 0L,
    hash: String? = null,
    state: String = "downloading",
): String = torrentArray(
    *Array(count) { index ->
        val id = firstId + index
        torrentJson(id = id, hash = hash ?: "%040x".format(id), state = state)
    },
)

private fun torBoxValidator(): SourceUrlValidator = SourceUrlValidator(
    DnsResolver { host ->
        if (host == TORBOX_HOST) listOf(PUBLIC_ADDRESS) else throw UnknownHostException(host)
    },
)

private fun torBoxClassifier(): ResponseClassifier = ResponseClassifier(
    retryPolicy = RetryPolicy(
        maxAttempts = 1,
        baseDelayMillis = 1L,
        maxDelayMillis = 1L,
        random = { 1.0 },
    ),
)

private fun torBoxRateLimiter(): HostRateLimiter = HostRateLimiter(
    rateForHost = { HostRateLimit(permitsPerSecond = 1_000.0, burst = 100) },
    globalConcurrency = 4,
    perHostConcurrency = 4,
    nowMillis = { 0L },
    sleep = {},
)

private const val TORBOX_HOST = "api.torbox.app"

private val PUBLIC_ADDRESS: InetAddress = InetAddress.getByName("93.184.216.34")
