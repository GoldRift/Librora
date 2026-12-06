package com.goldrift.librora.core.network

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.CookieJar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class OkHttpTransportTest {
    @Test
    fun sharedClientDisablesRedirectsAndCookies() {
        val client = SharedHttpClient.create()

        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
        assertFalse(client.retryOnConnectionFailure)
        assertSame(CookieJar.NO_COOKIES, client.cookieJar)
    }

    @Test
    fun transportSendsUserAgentAndDoesNotStoreCookies() = runBlocking {
        val seen = CopyOnWriteArrayList<SeenRequest>()
        val server = server { exchange ->
            seen += SeenRequest(
                path = exchange.requestURI.path,
                userAgent = exchange.requestHeaders.getFirst("User-Agent"),
                cookie = exchange.requestHeaders.getFirst("Cookie"),
            )
            exchange.responseHeaders.add("Set-Cookie", "session=abc; Path=/")
            respond(exchange, 200, "ok")
        }

        try {
            val transport = OkHttpTransport(SharedHttpClient.create())
            val baseUrl = "http://127.0.0.1:${server.address.port}"

            transport.execute(HttpRequest("$baseUrl/cookie"))
            transport.execute(HttpRequest("$baseUrl/cookie"))

            assertEquals(2, seen.size)
            assertEquals(UserAgent.VALUE, seen[0].userAgent)
            assertEquals(UserAgent.VALUE, seen[1].userAgent)
            assertNull(seen[0].cookie)
            assertNull(seen[1].cookie)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun transportDoesNotFollowRedirects() = runBlocking {
        val hits = AtomicInteger()
        val server = server { exchange ->
            hits.incrementAndGet()
            if (exchange.requestURI.path == "/redirect") {
                exchange.responseHeaders.add("Location", "/target")
                exchange.sendResponseHeaders(302, -1)
                exchange.close()
            } else {
                respond(exchange, 200, "target")
            }
        }

        try {
            val transport = OkHttpTransport(SharedHttpClient.create())
            val result = transport.execute(
                HttpRequest("http://127.0.0.1:${server.address.port}/redirect"),
            )

            assertEquals(302, result.status)
            assertEquals(1, hits.get())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun transportSendsTheRequestContentType() = runBlocking {
        val seen = CopyOnWriteArrayList<SeenBody>()
        val server = server { exchange ->
            seen += SeenBody(
                method = exchange.requestMethod,
                contentType = exchange.requestHeaders.getFirst("Content-Type"),
                body = exchange.requestBody.readBytes().decodeToString(),
            )
            respond(exchange, 200, "ok")
        }

        try {
            val transport = OkHttpTransport(SharedHttpClient.create())
            val url = "http://127.0.0.1:${server.address.port}/post"

            transport.execute(
                HttpRequest(
                    url = url,
                    method = "POST",
                    body = "magnet=magnet%3A%3Fxt%3Durn%3Abtih%3Aabc",
                    contentType = "application/x-www-form-urlencoded",
                ),
            )
            transport.execute(
                HttpRequest(
                    url = url,
                    method = "POST",
                    body = """{"torrent_id":42,"operation":"delete"}""",
                    contentType = "application/json",
                ),
            )

            assertEquals("POST", seen[0].method)
            assertEquals("application/x-www-form-urlencoded", seen[0].contentType)
            assertEquals("magnet=magnet%3A%3Fxt%3Durn%3Abtih%3Aabc", seen[0].body)
            assertEquals("POST", seen[1].method)
            assertEquals("application/json", seen[1].contentType)
            assertEquals("""{"torrent_id":42,"operation":"delete"}""", seen[1].body)
        } finally {
            server.stop(0)
        }
    }

    private fun server(handler: (HttpExchange) -> Unit): HttpServer =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                try {
                    handler(exchange)
                } finally {
                    exchange.close()
                }
            }
            start()
        }

    private fun respond(exchange: HttpExchange, status: Int, body: String) {
        val bytes = body.toByteArray()
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private data class SeenRequest(
        val path: String,
        val userAgent: String?,
        val cookie: String?,
    )

    private data class SeenBody(
        val method: String,
        val contentType: String?,
        val body: String,
    )
}
