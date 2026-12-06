package com.goldrift.librora.data.sources.abb

import com.goldrift.librora.core.network.DnsResolver
import com.goldrift.librora.core.network.HostRateLimit
import com.goldrift.librora.core.network.HostRateLimiter
import com.goldrift.librora.core.network.HttpRefusalReason
import com.goldrift.librora.core.network.HttpRequest
import com.goldrift.librora.core.network.HttpResponse
import com.goldrift.librora.core.network.HttpResult
import com.goldrift.librora.core.network.HttpTransport
import com.goldrift.librora.core.network.ResponseClassifier
import com.goldrift.librora.core.network.RetryPolicy
import com.goldrift.librora.core.network.SourceHttpClient
import com.goldrift.librora.core.network.SourceUrlValidator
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
class AbbSourceHttpClientTest {
    private val validator = SourceUrlValidator(
        DnsResolver { host ->
            when (host) {
                "audiobookbay.lu", "www.audiobookbay.lu", "foreign.example" -> listOf(PUBLIC_ADDRESS)
                else -> throw UnknownHostException(host)
            }
        },
    )
    private val classifier = ResponseClassifier(
        retryPolicy = RetryPolicy(
            maxAttempts = 3,
            baseDelayMillis = 1,
            maxDelayMillis = 10,
            random = { 1.0 },
        ),
        nowMillis = { NOW_MILLIS },
    )

    @Test
    fun aForeignInitialHostIsRefusedBeforeTransport() = runTest {
        val transport = FakeTransport { error("transport must not run") }

        val result = abbClient(transport).get("https://foreign-initial.example/start")

        assertEquals(0, transport.requests.size)
        assertEquals(
            HttpRefusalReason.INITIAL_REQUEST_REFUSED,
            (result as HttpResult.Refused).refusal.reason,
        )
    }

    @Test
    fun anAllowlistedWwwInitialHostStillWorks() = runTest {
        val transport = FakeTransport { request -> response(request.url, 200, body = "ok") }

        val result = abbClient(transport).get("https://www.audiobookbay.lu/search")

        assertTrue(result is HttpResult.Success)
        assertEquals(listOf("https://www.audiobookbay.lu/search"), transport.requests.map { it.url })
    }

    @Test
    fun sameHostRedirectIsAllowed() = runTest {
        val transport = FakeTransport { request ->
            when (request.url) {
                "https://audiobookbay.lu/start" ->
                    response(request.url, 302, headers = mapOf("Location" to "/next"))
                "https://audiobookbay.lu/next" -> response(request.url, 200, body = "ok")
                else -> error("unexpected request ${request.url}")
            }
        }

        val result = abbClient(transport).get("https://audiobookbay.lu/start")

        assertEquals(
            listOf("https://audiobookbay.lu/start", "https://audiobookbay.lu/next"),
            transport.requests.map { it.url },
        )
        assertTrue(result is HttpResult.Success)
    }

    @Test
    fun rootToWwwRedirectIsRefused() = runTest {
        val transport = FakeTransport {
            response(
                it.url,
                301,
                headers = mapOf("Location" to "https://www.audiobookbay.lu/next"),
            )
        }

        val result = abbClient(transport).get("https://audiobookbay.lu/start")

        assertEquals(1, transport.requests.size)
        val refusal = (result as HttpResult.Refused).refusal
        assertEquals(HttpRefusalReason.REDIRECT_POLICY_REFUSED, refusal.reason)
        assertEquals("https://www.audiobookbay.lu/next", refusal.url)
    }

    @Test
    fun wwwToRootRedirectIsRefused() = runTest {
        val transport = FakeTransport {
            response(
                it.url,
                302,
                headers = mapOf("Location" to "https://audiobookbay.lu/next"),
            )
        }

        val result = abbClient(transport).get("https://www.audiobookbay.lu/start")

        assertEquals(1, transport.requests.size)
        assertEquals(
            HttpRefusalReason.REDIRECT_POLICY_REFUSED,
            (result as HttpResult.Refused).refusal.reason,
        )
    }

    @Test
    fun foreignHostRedirectIsRefused() = runTest {
        val transport = FakeTransport {
            response(
                it.url,
                302,
                headers = mapOf("Location" to "https://foreign.example/next"),
            )
        }

        val result = abbClient(transport).get("https://audiobookbay.lu/start")

        assertEquals(1, transport.requests.size)
        assertEquals(
            HttpRefusalReason.REDIRECT_POLICY_REFUSED,
            (result as HttpResult.Refused).refusal.reason,
        )
    }

    @Test
    fun defaultClientStillFollowsAValidatedPublicCrossHostRedirect() = runTest {
        val transport = FakeTransport { request ->
            when (request.url) {
                "https://audiobookbay.lu/start" ->
                    response(
                        request.url,
                        301,
                        headers = mapOf("Location" to "https://www.audiobookbay.lu/final"),
                    )
                "https://www.audiobookbay.lu/final" -> response(request.url, 200, body = "moved")
                else -> error("unexpected request ${request.url}")
            }
        }

        val result = defaultClient(transport).get("https://audiobookbay.lu/start")

        assertEquals(
            listOf("https://audiobookbay.lu/start", "https://www.audiobookbay.lu/final"),
            transport.requests.map { it.url },
        )
        assertTrue(result is HttpResult.Success)
    }

    @Test
    fun aCookieSetByTheServerIsNeverSentBack() = runTest {
        val transport = FakeTransport { request ->
            response(
                request.url,
                200,
                headers = mapOf("Set-Cookie" to "session=abc; Path=/"),
                body = "ok",
            )
        }

        val client = abbClient(transport)
        client.get("https://audiobookbay.lu/one")
        client.get("https://audiobookbay.lu/two")

        assertEquals(2, transport.requests.size)
        assertTrue(
            transport.requests.none { request ->
                request.headers.keys.any { it.equals("Cookie", ignoreCase = true) }
            },
        )
    }

    private fun TestScope.abbClient(transport: HttpTransport): SourceHttpClient =
        AbbSourceHttpClient.create(
            validator = validator,
            rateLimiter = rateLimiter(),
            classifier = classifier,
            transport = transport,
            sleep = { delay(it) },
        )

    private fun TestScope.defaultClient(transport: HttpTransport): SourceHttpClient =
        SourceHttpClient(
            validator = validator,
            rateLimiter = rateLimiter(),
            classifier = classifier,
            transport = transport,
            sleep = { delay(it) },
        )

    private fun TestScope.rateLimiter(): HostRateLimiter =
        HostRateLimiter(
            rateForHost = { HostRateLimit(permitsPerSecond = 1_000.0, burst = 10) },
            nowMillis = { testScheduler.currentTime },
            sleep = { delay(it) },
        )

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
