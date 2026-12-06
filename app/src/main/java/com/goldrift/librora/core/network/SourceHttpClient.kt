package com.goldrift.librora.core.network

import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class HttpRefusalReason {
    INVALID_URL,
    INITIAL_REQUEST_REFUSED,
    REDIRECT_MISSING_LOCATION,
    REDIRECT_INVALID_LOCATION,
    REDIRECT_POLICY_REFUSED,
    REDIRECT_LOOP,
    REDIRECT_LIMIT,
}

data class HttpRefusal(
    val reason: HttpRefusalReason,
    val url: String? = null,
    val location: String? = null,
    val urlRefusal: UrlRefusalReason? = null,
)

sealed interface HttpResult {
    data class Success(val response: HttpResponse) : HttpResult

    data class Blocked(
        val response: HttpResponse,
        val challenge: ChallengeSignal,
    ) : HttpResult

    data class RateLimited(
        val response: HttpResponse,
        val retryAfterMillis: Long?,
        val hostCooldownMillis: Long?,
        val attempts: Int,
    ) : HttpResult

    data class Refused(val refusal: HttpRefusal) : HttpResult

    data class Error(
        val message: String,
        val response: HttpResponse? = null,
        val cause: Throwable? = null,
    ) : HttpResult
}

class SourceHttpClient(
    private val validator: SourceUrlValidator = SourceUrlValidator(),
    private val rateLimiter: HostRateLimiter = HostRateLimiter(),
    private val classifier: ResponseClassifier = ResponseClassifier(),
    private val transport: HttpTransport = OkHttpTransport(),
    private val maxRedirects: Int = DEFAULT_MAX_REDIRECTS,
    private val initialRequestPolicy: InitialRequestPolicy = InitialRequestPolicy.AllowAll,
    private val redirectPolicy: RedirectPolicy = RedirectPolicy.AllowAll,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    // DNS validation resolves hosts via InetAddress, which throws NetworkOnMainThreadException on Android's main thread.
    private val validationDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    init {
        require(maxRedirects >= 0)
    }

    suspend fun get(url: String, headers: Map<String, String> = emptyMap()): HttpResult =
        execute(HttpRequest(url = url, headers = headers))

    suspend fun execute(request: HttpRequest): HttpResult {
        request.url.toHttpUrlOrNull()?.let { candidate ->
            if (!initialRequestPolicy.allows(candidate)) {
                return HttpResult.Refused(
                    HttpRefusal(
                        reason = HttpRefusalReason.INITIAL_REQUEST_REFUSED,
                        url = request.url,
                    ),
                )
            }
        }
        var currentUrl = when (val validation = withContext(validationDispatcher) { validator.validate(request.url) }) {
            is UrlValidation.Valid -> validation.url
            is UrlValidation.Refused -> return HttpResult.Refused(
                HttpRefusal(
                    reason = HttpRefusalReason.INVALID_URL,
                    url = request.url,
                    urlRefusal = validation.reason,
                ),
            )
        }
        var method = request.method
        var body = request.body
        var headers = request.headers
        val visited = mutableSetOf(currentUrl.toString())
        var redirects = 0
        var attempt = 1

        follow@ while (true) {
            val hopRequest = request.copy(
                url = currentUrl.toString(),
                method = method,
                headers = headers,
                body = body,
            )
            val response = try {
                rateLimiter.withPermit(currentUrl.host) { transport.execute(hopRequest) }
            } catch (cause: IOException) {
                currentCoroutineContext().ensureActive()
                val decision = classifier.classifyTransportFailure(attempt)
                if (decision.action == ResponseAction.RETRY) {
                    val waitMillis = decision.retryDelayMillis ?: 0L
                    if (waitMillis > 0L) sleep(waitMillis)
                    attempt++
                    continue@follow
                }
                return HttpResult.Error("Transport failure", cause = cause)
            }

            if (response.status in REDIRECT_STATUSES) {
                if (redirects >= maxRedirects) {
                    return HttpResult.Refused(
                        HttpRefusal(HttpRefusalReason.REDIRECT_LIMIT, url = response.url),
                    )
                }
                val location = header(response.headers, "Location")
                if (location.isNullOrBlank()) {
                    return HttpResult.Refused(
                        HttpRefusal(HttpRefusalReason.REDIRECT_MISSING_LOCATION, url = response.url),
                    )
                }
                val resolved = currentUrl.resolve(location)
                    ?: return HttpResult.Refused(
                        HttpRefusal(
                            reason = HttpRefusalReason.REDIRECT_INVALID_LOCATION,
                            url = response.url,
                            location = location,
                        ),
                    )
                val fromUrl = currentUrl
                currentUrl = when (
                    val validation = withContext(validationDispatcher) { validator.validate(resolved.toString()) }
                ) {
                    is UrlValidation.Valid -> validation.url
                    is UrlValidation.Refused -> return HttpResult.Refused(
                        HttpRefusal(
                            reason = HttpRefusalReason.REDIRECT_INVALID_LOCATION,
                            url = resolved.toString(),
                            location = location,
                            urlRefusal = validation.reason,
                        ),
                    )
                }
                if (!withContext(validationDispatcher) { redirectPolicy.allows(fromUrl, currentUrl) }) {
                    return HttpResult.Refused(
                        HttpRefusal(
                            reason = HttpRefusalReason.REDIRECT_POLICY_REFUSED,
                            url = currentUrl.toString(),
                            location = location,
                        ),
                    )
                }
                if (!visited.add(currentUrl.toString())) {
                    return HttpResult.Refused(
                        HttpRefusal(HttpRefusalReason.REDIRECT_LOOP, url = currentUrl.toString()),
                    )
                }
                if (!fromUrl.host.equals(currentUrl.host, ignoreCase = true)) {
                    headers = withoutSensitiveHeaders(headers)
                }
                redirects++
                if (response.status == HTTP_SEE_OTHER ||
                    (response.status in METHOD_CHANGING_REDIRECTS && method != "GET" && method != "HEAD")
                ) {
                    method = "GET"
                    body = null
                }
                attempt = 1
                continue@follow
            }

            val decision = classifier.classify(
                status = response.status,
                headers = response.headers,
                body = response.body,
                attempt = attempt,
            )
            when (decision.action) {
                ResponseAction.SUCCESS -> return HttpResult.Success(response)
                ResponseAction.CHALLENGE -> {
                    val challenge = decision.challenge
                        ?: return HttpResult.Error("Challenge decision without a signal", response = response)
                    return HttpResult.Blocked(response, challenge)
                }
                ResponseAction.PERMANENT -> {
                    decision.hostCooldownMillis?.let { rateLimiter.cooldown(currentUrl.host, it) }
                    return HttpResult.Error(
                        message = "HTTP ${response.status}",
                        response = response,
                    )
                }
                ResponseAction.COOLDOWN, ResponseAction.RETRY -> {
                    decision.hostCooldownMillis?.let { rateLimiter.cooldown(currentUrl.host, it) }
                    val waitMillis = decision.retryAfterMillis ?: decision.retryDelayMillis ?: 0L
                    if (waitMillis > 0L) sleep(waitMillis)
                    attempt++
                }
                ResponseAction.EXHAUSTED -> {
                    decision.hostCooldownMillis?.let { rateLimiter.cooldown(currentUrl.host, it) }
                    return HttpResult.RateLimited(
                        response = response,
                        retryAfterMillis = decision.retryAfterMillis,
                        hostCooldownMillis = decision.hostCooldownMillis,
                        attempts = attempt,
                    )
                }
            }
        }
    }

    private fun header(headers: Map<String, String>, name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    private fun withoutSensitiveHeaders(headers: Map<String, String>): Map<String, String> =
        headers.filterKeys { name ->
            SENSITIVE_REDIRECT_HEADERS.none { it.equals(name, ignoreCase = true) }
        }

    companion object {
        const val DEFAULT_MAX_REDIRECTS = 10

        private val SENSITIVE_REDIRECT_HEADERS = setOf(
            "Authorization",
            "Proxy-Authorization",
            "Cookie",
        )
        private val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)
        private val METHOD_CHANGING_REDIRECTS = setOf(301, 302)
        private const val HTTP_SEE_OTHER = 303
    }
}
