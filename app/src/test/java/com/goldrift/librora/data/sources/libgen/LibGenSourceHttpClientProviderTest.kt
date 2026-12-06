package com.goldrift.librora.data.sources.libgen

import com.goldrift.librora.core.network.HttpRefusalReason
import com.goldrift.librora.core.network.HttpResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibGenSourceHttpClientProviderTest {
    private val transport = LibGenTransport { request ->
        when (request.url) {
            "https://libgen.li/start" ->
                libGenResponse(request.url, status = 302, headers = mapOf("Location" to "/next"))
            "https://libgen.li/next" -> libGenResponse(request.url, body = "ok")
            "https://libgen.is/next" -> libGenResponse(request.url, body = "foreign")
            else -> error("Unexpected request ${request.url}")
        }
    }

    private val client = libGenHttpClientProvider(transport).forHosts(setOf("libgen.li"))

    @Test
    fun refusesAnInitialHostOutsideTheSelectionBeforeTransport() = runBlocking {
        val result = client.get("https://libgen.is/index.php?req=dune")

        assertEquals(
            HttpRefusalReason.INITIAL_REQUEST_REFUSED,
            (result as HttpResult.Refused).refusal.reason,
        )
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun refusesAPlainHttpRequest() = runBlocking {
        val result = client.get("http://libgen.li/index.php?req=dune")

        assertEquals(
            HttpRefusalReason.INITIAL_REQUEST_REFUSED,
            (result as HttpResult.Refused).refusal.reason,
        )
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun followsASameHostRedirect() = runBlocking {
        val result = client.get("https://libgen.li/start")

        assertEquals(
            listOf("https://libgen.li/start", "https://libgen.li/next"),
            transport.requests,
        )
        assertTrue(result is HttpResult.Success)
    }

    @Test
    fun refusesACrossHostRedirect() = runBlocking {
        val redirecting = LibGenTransport { request ->
            libGenResponse(
                request.url,
                status = 302,
                headers = mapOf("Location" to "https://libgen.is/next"),
            )
        }
        val result = libGenHttpClientProvider(redirecting)
            .forHosts(setOf("libgen.li"))
            .get("https://libgen.li/start")

        assertEquals(1, redirecting.requests.size)
        assertEquals(
            HttpRefusalReason.REDIRECT_POLICY_REFUSED,
            (result as HttpResult.Refused).refusal.reason,
        )
    }
}
