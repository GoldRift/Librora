package com.goldrift.librora.core.network

import java.io.EOFException
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SourceHttpClientTest {
    private val validator = SourceUrlValidator(
        DnsResolver { host ->
            when (host) {
                "first.example", "second.example" -> listOf(PUBLIC_ADDRESS)
                else -> throw UnknownHostException(host)
            }
        },
    )
    private val classifier = ResponseClassifier(
        retryPolicy = RetryPolicy(
            maxAttempts = 3,
            baseDelayMillis = 100,
            maxDelayMillis = 1_000,
            random = { 1.0 },
        ),
        nowMillis = { NOW_MILLIS },
    )

    @Test
    fun relativeRedirectIsFollowed() = runTest {
        val transport = FakeTransport { request ->
            when (request.url) {
                "https://first.example/start" ->
                    response(request.url, 302, headers = mapOf("Location" to "/next"))
                "https://first.example/next" -> response(request.url, 200, body = "ok")
                else -> error("unexpected request ${request.url}")
            }
        }

        val result = client(transport).get("https://first.example/start")

        assertEquals(
            listOf("https://first.example/start", "https://first.example/next"),
            transport.requests.map { it.url },
        )
        assertTrue(result is HttpResult.Success)
        assertEquals("ok", (result as HttpResult.Success).response.body)
    }

    @Test
    fun crossHostPublicRedirectIsFollowed() = runTest {
        val transport = FakeTransport { request ->
            when (request.url) {
                "https://first.example/start" ->
                    response(request.url, 301, headers = mapOf("Location" to "https://second.example/final"))
                "https://second.example/final" -> response(request.url, 200, body = "moved")
                else -> error("unexpected request ${request.url}")
            }
        }

        val result = client(transport).get("https://first.example/start")

        assertEquals(
            listOf("https://first.example/start", "https://second.example/final"),
            transport.requests.map { it.url },
        )
        assertTrue(result is HttpResult.Success)
    }

    @Test
    fun crossHostRedirectStripsSensitiveHeadersFromTheNextHop() = runTest {
        val transport = FakeTransport { request ->
            when (request.url) {
                "https://first.example/start" ->
                    response(request.url, 302, headers = mapOf("Location" to "https://second.example/final"))
                "https://second.example/final" -> response(request.url, 200, body = "moved")
                else -> error("unexpected request ${request.url}")
            }
        }
        val headers = mapOf(
            "Authorization" to "Bearer secret",
            "Proxy-Authorization" to "Basic secret",
            "Cookie" to "session=secret",
            "X-Trace" to "keep",
        )

        val result = client(transport).get("https://first.example/start", headers)

        assertTrue(result is HttpResult.Success)
        assertEquals(headers, transport.requests.first().headers)
        assertEquals(mapOf("X-Trace" to "keep"), transport.requests.last().headers)
    }

    @Test
    fun dnsValidationAndRedirectPolicyRunOffCallerThread() = runTest {
        val callerThread = Thread.currentThread()
        val dnsThreads = java.util.Collections.synchronizedList(mutableListOf<Thread>())
        val policyThreads = java.util.Collections.synchronizedList(mutableListOf<Thread>())
        val trackingValidator = SourceUrlValidator(
            DnsResolver { host ->
                dnsThreads += Thread.currentThread()
                when (host) {
                    "first.example", "second.example" -> listOf(PUBLIC_ADDRESS)
                    else -> throw UnknownHostException(host)
                }
            },
        )
        val transport = FakeTransport { request ->
            when (request.url) {
                "https://first.example/start" ->
                    response(request.url, 302, headers = mapOf("Location" to "https://second.example/final"))
                "https://second.example/final" -> response(request.url, 200, body = "ok")
                else -> error("unexpected request ${request.url}")
            }
        }
        val httpClient = SourceHttpClient(
            validator = trackingValidator,
            rateLimiter = HostRateLimiter(),
            classifier = classifier,
            transport = transport,
            redirectPolicy = RedirectPolicy { _, _ ->
                policyThreads += Thread.currentThread()
                true
            },
        )

        val result = httpClient.get("https://first.example/start")

        assertTrue(result is HttpResult.Success)
        assertEquals(2, dnsThreads.size)
        assertTrue("DNS validation ran on caller thread", dnsThreads.none { it === callerThread })
        assertEquals(1, policyThreads.size)
        assertTrue("Redirect policy ran on caller thread", policyThreads.none { it === callerThread })
    }

    @Test
    fun sameHostRedirectKeepsSensitiveHeaders() = runTest {
        val transport = FakeTransport { request ->
            when (request.url) {
                "https://first.example/start" ->
                    response(request.url, 302, headers = mapOf("Location" to "/next"))
                "https://first.example/next" -> response(request.url, 200, body = "ok")
                else -> error("unexpected request ${request.url}")
            }
        }
        val headers = mapOf("Authorization" to "Bearer secret", "Cookie" to "session=secret")

        client(transport).get("https://first.example/start", headers)

        assertEquals(headers, transport.requests.last().headers)
    }

    @Test
    fun redirectPolicyCanRefuseACrossHostRedirect() = runTest {
        val transport = FakeTransport { request ->
            when (request.url) {
                "https://first.example/start" ->
                    response(request.url, 302, headers = mapOf("Location" to "https://second.example/final"))
                else -> error("unexpected request ${request.url}")
            }
        }

        val result = client(
            transport,
            redirectPolicy = RedirectPolicy { from, to -> from.host == to.host },
        ).get("https://first.example/start")

        assertEquals(1, transport.requests.size)
        val refusal = (result as HttpResult.Refused).refusal
        assertEquals(HttpRefusalReason.REDIRECT_POLICY_REFUSED, refusal.reason)
        assertEquals("https://second.example/final", refusal.url)
    }

    @Test
    fun redirectToPrivateHostIsRefused() = runTest {
        val transport = FakeTransport {
            response(it.url, 302, headers = mapOf("Location" to "https://10.0.0.5/secret"))
        }

        val result = client(transport).get("https://first.example/start")

        assertEquals(1, transport.requests.size)
        val refusal = (result as HttpResult.Refused).refusal
        assertEquals(HttpRefusalReason.REDIRECT_INVALID_LOCATION, refusal.reason)
        assertEquals(UrlRefusalReason.ADDRESS_PRIVATE, refusal.urlRefusal)
    }

    @Test
    fun redirectsToLoopbackAndLinkLocalAreRefused() = runTest {
        val cases = mapOf(
            "https://127.0.0.1/private" to UrlRefusalReason.ADDRESS_LOOPBACK,
            "https://169.254.169.254/latest" to UrlRefusalReason.ADDRESS_LINK_LOCAL,
            "https://[::1]/private" to UrlRefusalReason.ADDRESS_LOOPBACK,
        )

        for ((location, reason) in cases) {
            val transport = FakeTransport {
                response(it.url, 307, headers = mapOf("Location" to location))
            }

            val result = client(transport).get("https://first.example/start")

            assertEquals(1, transport.requests.size)
            val refusal = (result as HttpResult.Refused).refusal
            assertEquals(HttpRefusalReason.REDIRECT_INVALID_LOCATION, refusal.reason)
            assertEquals(reason, refusal.urlRefusal)
        }
    }

    @Test
    fun missingLocationIsRefused() = runTest {
        val transport = FakeTransport { response(it.url, 302) }

        val result = client(transport).get("https://first.example/start")

        assertEquals(
            HttpRefusalReason.REDIRECT_MISSING_LOCATION,
            (result as HttpResult.Refused).refusal.reason,
        )
    }

    @Test
    fun invalidLocationIsRefused() = runTest {
        val transport = FakeTransport {
            response(it.url, 302, headers = mapOf("Location" to "https://exa mple.com/"))
        }

        val result = client(transport).get("https://first.example/start")

        assertEquals(
            HttpRefusalReason.REDIRECT_INVALID_LOCATION,
            (result as HttpResult.Refused).refusal.reason,
        )
    }

    @Test
    fun cleartextRedirectIsRefused() = runTest {
        val transport = FakeTransport {
            response(it.url, 302, headers = mapOf("Location" to "http://first.example/next"))
        }

        val result = client(transport).get("https://first.example/start")

        val refusal = (result as HttpResult.Refused).refusal
        assertEquals(HttpRefusalReason.REDIRECT_INVALID_LOCATION, refusal.reason)
        assertEquals(UrlRefusalReason.NOT_HTTPS, refusal.urlRefusal)
    }

    @Test
    fun redirectLoopIsRefused() = runTest {
        val transport = FakeTransport { request ->
            when (request.url) {
                "https://first.example/a" ->
                    response(request.url, 302, headers = mapOf("Location" to "/b"))
                "https://first.example/b" ->
                    response(request.url, 302, headers = mapOf("Location" to "/a"))
                else -> error("unexpected request ${request.url}")
            }
        }

        val result = client(transport).get("https://first.example/a")

        assertEquals(
            HttpRefusalReason.REDIRECT_LOOP,
            (result as HttpResult.Refused).refusal.reason,
        )
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun redirectLimitIsRefused() = runTest {
        val transport = FakeTransport { request ->
            val step = request.url.substringAfterLast('/').toInt()
            response(request.url, 302, headers = mapOf("Location" to "/${step + 1}"))
        }

        val result = client(transport, maxRedirects = 2).get("https://first.example/0")

        assertEquals(
            HttpRefusalReason.REDIRECT_LIMIT,
            (result as HttpResult.Refused).refusal.reason,
        )
        assertEquals(3, transport.requests.size)
    }

    @Test
    fun challengeWinsOverRetryAfter() = runTest {
        val delays = mutableListOf<Long>()
        val transport = FakeTransport {
            response(
                it.url,
                403,
                headers = mapOf("Retry-After" to "120", "cf-mitigated" to "challenge"),
                body = "<html><title>Just a moment...</title></html>",
            )
        }

        val result = client(transport, delays).get("https://first.example/start")

        val blocked = result as HttpResult.Blocked
        assertEquals(ChallengeProvider.CLOUDFLARE, blocked.challenge.provider)
        assertEquals(1, transport.requests.size)
        assertEquals(emptyList<Long>(), delays)
    }

    @Test
    fun permanentForbiddenIsAnError() = runTest {
        val transport = FakeTransport { response(it.url, 403, body = "forbidden") }

        val result = client(transport).get("https://first.example/start")

        val error = result as HttpResult.Error
        assertEquals(403, error.response?.status)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun retryAfterIsHonoredBeforeRetrying() = runTest {
        val delays = mutableListOf<Long>()
        var calls = 0
        val transport = FakeTransport { request ->
            calls += 1
            if (calls == 1) {
                response(request.url, 429, headers = mapOf("Retry-After" to "2"))
            } else {
                response(request.url, 200, body = "ok")
            }
        }

        val result = client(transport, delays).get("https://first.example/start")

        assertTrue(result is HttpResult.Success)
        assertEquals(2, transport.requests.size)
        assertEquals(listOf(2_000L), delays)
    }

    @Test
    fun fiveHundredsRetryUntilExhausted() = runTest {
        val delays = mutableListOf<Long>()
        val transport = FakeTransport { response(it.url, 503, body = "down") }

        val result = client(transport, delays).get("https://first.example/start")

        val rateLimited = result as HttpResult.RateLimited
        assertEquals(503, rateLimited.response.status)
        assertEquals(3, rateLimited.attempts)
        assertEquals(3, transport.requests.size)
        assertEquals(listOf(100L, 200L), delays)
    }

    @Test
    fun tooManyRequestsWithoutRetryAfterCoolsTheHostUntilExhausted() = runTest {
        val delays = mutableListOf<Long>()
        val transport = FakeTransport { response(it.url, 429, body = "slow down") }

        val result = client(transport, delays, maxAttempts = 2).get("https://first.example/start")

        val rateLimited = result as HttpResult.RateLimited
        assertEquals(429, rateLimited.response.status)
        assertEquals(2, rateLimited.attempts)
        assertEquals(60_000L, rateLimited.hostCooldownMillis)
        assertEquals(listOf(100L), delays)
    }

    @Test
    fun permanentForbiddenWithRetryAfterCoolsTheHost() = runTest {
        val limiterDelays = mutableListOf<Long>()
        var calls = 0
        val transport = FakeTransport { request ->
            calls += 1
            if (calls == 1) {
                response(request.url, 403, headers = mapOf("Retry-After" to "1"), body = "forbidden")
            } else {
                response(request.url, 200, body = "ok")
            }
        }
        val client = client(transport, limiterDelays = limiterDelays)

        val first = client.get("https://first.example/start")
        val second = client.get("https://first.example/start")

        assertEquals(403, (first as HttpResult.Error).response?.status)
        assertTrue(second is HttpResult.Success)
        assertEquals(listOf(1_000L), limiterDelays)
    }

    @Test
    fun otherClientErrorsAreNotRetried() = runTest {
        val transport = FakeTransport { response(it.url, 404, body = "missing") }

        val result = client(transport).get("https://first.example/start")

        assertEquals(404, (result as HttpResult.Error).response?.status)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun unsafeInitialUrlsAreRefusedBeforeTransport() = runTest {
        val cases = mapOf(
            "http://first.example/start" to UrlRefusalReason.NOT_HTTPS,
            "https://10.0.0.1/start" to UrlRefusalReason.ADDRESS_PRIVATE,
            "https://user:pass@first.example/start" to UrlRefusalReason.USERINFO_PRESENT,
            "https://first.example:8443/start" to UrlRefusalReason.NON_STANDARD_PORT,
        )

        for ((url, reason) in cases) {
            val transport = FakeTransport { error("transport must not run") }

            val result = client(transport).get(url)

            val refusal = (result as HttpResult.Refused).refusal
            assertEquals(HttpRefusalReason.INVALID_URL, refusal.reason)
            assertEquals(reason, refusal.urlRefusal)
            assertEquals(0, transport.requests.size)
        }
    }

    @Test
    fun aTransportFailureIsRetriedBeforeSucceeding() = runTest {
        val delays = mutableListOf<Long>()
        var calls = 0
        val transport = FakeTransport { request ->
            calls += 1
            if (calls == 1) throw IOException("connection reset") else response(request.url, 200, body = "ok")
        }

        val result = client(transport, delays).get("https://first.example/start")

        assertTrue(result is HttpResult.Success)
        assertEquals(2, transport.requests.size)
        assertEquals(listOf(100L), delays)
    }

    @Test
    fun transportFailuresExhaustTheFiveAttemptBudget() = runTest {
        val delays = mutableListOf<Long>()
        val transport = FakeTransport { throw IOException("offline") }

        val result = client(transport, delays, maxAttempts = 5).get("https://first.example/start")

        val error = result as HttpResult.Error
        assertTrue(error.cause is IOException)
        assertEquals(5, transport.requests.size)
        assertEquals(listOf(100L, 200L, 400L, 800L), delays)
    }

    @Test
    fun aTruncatedBodyIOExceptionIsRetriedLikeAnyTransportFailure() = runTest {
        val delays = mutableListOf<Long>()
        var calls = 0
        val transport = FakeTransport { request ->
            calls += 1
            if (calls == 1) throw EOFException("unexpected end of stream") else response(request.url, 200, body = "ok")
        }

        val result = client(transport, delays).get("https://first.example/start")

        assertTrue(result is HttpResult.Success)
        assertEquals(2, transport.requests.size)
        assertEquals(listOf(100L), delays)
    }

    private fun TestScope.client(
        transport: HttpTransport,
        delays: MutableList<Long> = mutableListOf(),
        limiterDelays: MutableList<Long> = mutableListOf(),
        maxRedirects: Int = 3,
        maxAttempts: Int = 3,
        redirectPolicy: RedirectPolicy = RedirectPolicy.AllowAll,
    ): SourceHttpClient {
        val limiter = HostRateLimiter(
            rateForHost = { HostRateLimit(permitsPerSecond = 1_000.0, burst = 10) },
            nowMillis = { testScheduler.currentTime },
            sleep = { millis ->
                limiterDelays += millis
                delay(millis)
            },
        )
        val testClassifier = if (maxAttempts == 3) {
            classifier
        } else {
            ResponseClassifier(
                retryPolicy = RetryPolicy(
                    maxAttempts = maxAttempts,
                    baseDelayMillis = 100,
                    maxDelayMillis = 1_000,
                    random = { 1.0 },
                ),
                nowMillis = { NOW_MILLIS },
            )
        }
        return SourceHttpClient(
            validator = validator,
            rateLimiter = limiter,
            classifier = testClassifier,
            transport = transport,
            maxRedirects = maxRedirects,
            redirectPolicy = redirectPolicy,
            sleep = { millis ->
                delays += millis
                delay(millis)
            },
        )
    }

    private class FakeTransport(
        private val route: (HttpRequest) -> HttpResponse,
    ) : HttpTransport {
        val requests = mutableListOf<HttpRequest>()

        override suspend fun execute(request: HttpRequest): HttpResponse {
            requests += request
            return route(request)
        }
    }

    private companion object {
        val PUBLIC_ADDRESS: InetAddress = InetAddress.getByName("93.184.216.34")
        const val NOW_MILLIS = 1_445_412_450_000L

        fun response(
            url: String,
            status: Int,
            headers: Map<String, String> = emptyMap(),
            body: String = "",
        ) = HttpResponse(url = url, status = status, headers = headers, body = body)
    }
}
