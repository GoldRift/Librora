package com.goldrift.librora.data.download

import com.goldrift.librora.core.network.HttpRequest
import com.goldrift.librora.core.network.SharedHttpClient
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class OkHttpDownloadTransportTest {
    @Test
    fun theBodyArrivesAsAStreamWithItsStatusAndHeaders() = runBlocking {
        val payload = ByteArray(200_000) { index -> (index % 251).toByte() }
        val server = server { exchange ->
            exchange.responseHeaders.add("ETag", "\"v1\"")
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }

        try {
            val response = transport().open(HttpRequest("${baseUrl(server)}/book.epub"))

            assertEquals(200, response.status)
            assertEquals("\"v1\"", response.header("etag"))
            assertArrayEquals(payload, response.body.readBytes())
            response.body.close()
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun aRedirectIsHandedBackInsteadOfFollowed() = runBlocking {
        val hits = AtomicInteger()
        val server = server { exchange ->
            hits.incrementAndGet()
            exchange.responseHeaders.add("Location", "/elsewhere")
            exchange.sendResponseHeaders(302, -1)
        }

        try {
            val response = transport().open(HttpRequest("${baseUrl(server)}/book.epub"))

            assertEquals(302, response.status)
            assertEquals("/elsewhere", response.header("Location"))
            assertEquals(1, hits.get())
            response.body.close()
        } finally {
            server.stop(0)
        }
    }

    private fun transport() = OkHttpDownloadTransport(SharedHttpClient.create())

    private fun baseUrl(server: HttpServer) = "http://127.0.0.1:${server.address.port}"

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
}
