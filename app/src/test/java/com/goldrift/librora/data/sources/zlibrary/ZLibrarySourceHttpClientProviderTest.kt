package com.goldrift.librora.data.sources.zlibrary

import com.goldrift.librora.core.network.HttpRefusalReason
import com.goldrift.librora.core.network.HttpResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ZLibrarySourceHttpClientProviderTest {
    private val transport = ZLibraryTransport { request ->
        when (request.url) {
            "https://z-lib.gd/start" ->
                zLibraryResponse(request.url, status = 302, headers = mapOf("Location" to "/next"))
            "https://z-lib.gd/next" -> zLibraryResponse(request.url, body = "ok")
            "https://z-lib.sk/next" -> zLibraryResponse(request.url, body = "foreign")
            else -> error("Unexpected request ${request.url}")
        }
    }

    private val client = zLibraryHttpClientProvider(transport).forHosts(setOf("z-lib.gd"))

    @Test
    fun refusesAnInitialHostOutsideTheSelectionBeforeTransport() = runBlocking {
        val result = client.get("https://z-lib.sk/s/dune")

        assertEquals(
            HttpRefusalReason.INITIAL_REQUEST_REFUSED,
            (result as HttpResult.Refused).refusal.reason,
        )
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun refusesAPlainHttpRequest() = runBlocking {
        val result = client.get("http://z-lib.gd/s/dune")

        assertEquals(
            HttpRefusalReason.INITIAL_REQUEST_REFUSED,
            (result as HttpResult.Refused).refusal.reason,
        )
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun refusesAnInitialUrlWithUserInfoOrANonStandardPort() = runBlocking {
        val userInfo = client.get("https://user:pass@z-lib.gd/s/dune")
        val nonStandardPort = client.get("https://z-lib.gd:8443/s/dune")

        assertEquals(
            HttpRefusalReason.INITIAL_REQUEST_REFUSED,
            (userInfo as HttpResult.Refused).refusal.reason,
        )
        assertEquals(
            HttpRefusalReason.INITIAL_REQUEST_REFUSED,
            (nonStandardPort as HttpResult.Refused).refusal.reason,
        )
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun followsASameHostRedirect() = runBlocking {
        val result = client.get("https://z-lib.gd/start")

        assertEquals(listOf("https://z-lib.gd/start", "https://z-lib.gd/next"), transport.urls)
        assertTrue(result is HttpResult.Success)
    }

    @Test
    fun refusesACrossHostRedirect() = runBlocking {
        val redirecting = ZLibraryTransport { request ->
            zLibraryResponse(
                request.url,
                status = 302,
                headers = mapOf("Location" to "https://z-lib.sk/next"),
            )
        }
        val result = zLibraryHttpClientProvider(redirecting)
            .forHosts(setOf("z-lib.gd"))
            .get("https://z-lib.gd/start")

        assertEquals(1, redirecting.requests.size)
        assertEquals(
            HttpRefusalReason.REDIRECT_POLICY_REFUSED,
            (result as HttpResult.Refused).refusal.reason,
        )
    }
}
