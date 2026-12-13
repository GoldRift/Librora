package com.goldrift.librora.data.extensions

import com.goldrift.librora.core.network.DnsResolver
import java.io.IOException
import java.net.InetAddress
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class OkHttpRepoTransportTest {
    private val resolver = DnsResolver { host ->
        when (host) {
            "example.com" -> listOf(InetAddress.getByName("93.184.216.34"))
            "private.example" -> listOf(InetAddress.getByName("10.0.0.5"))
            else -> throw java.net.UnknownHostException(host)
        }
    }

    @Test
    fun cleartextInitialUrlIsRefusedWithoutAnyRequest() {
        val fake = FakeInterceptor { req -> synthesized(req, 200, "should-not-be-fetched") }
        val transport = OkHttpRepoTransport(fakeClient(fake), RepoUrlPolicy(resolver))

        assertThrows(IOException::class.java) {
            runBlocking { transport.open("http://example.com/repo/index.json") }
        }
        assertEquals(0, fake.requests.size)
    }

    @Test
    fun redirectToCleartextIsRefusedAfterFirstHopOnly() {
        val fake = FakeInterceptor { req ->
            synthesized(req, 302, "", headers = mapOf("Location" to "http://example.com/repo/index.json"))
        }
        val transport = OkHttpRepoTransport(fakeClient(fake), RepoUrlPolicy(resolver))

        assertThrows(IOException::class.java) {
            runBlocking { transport.open("https://example.com/repo/index.json") }
        }
        assertEquals(1, fake.requests.size)
    }

    @Test
    fun redirectToPrivateResolvingHttpsIsRefusedAfterFirstHopOnly() {
        val fake = FakeInterceptor { req ->
            synthesized(req, 302, "", headers = mapOf("Location" to "https://private.example/repo/index.json"))
        }
        val transport = OkHttpRepoTransport(fakeClient(fake), RepoUrlPolicy(resolver))

        assertThrows(IOException::class.java) {
            runBlocking { transport.open("https://example.com/repo/index.json") }
        }
        assertEquals(1, fake.requests.size)
    }

    @Test
    fun httpsPublicUrlIsOpenedAsControl() {
        val fake = FakeInterceptor { req -> synthesized(req, 200, "repo-bytes") }
        val transport = OkHttpRepoTransport(fakeClient(fake), RepoUrlPolicy(resolver))

        val body = runBlocking {
            transport.open("https://example.com/repo/index.json").use { it.stream.readBytes() }
        }

        assertEquals("repo-bytes", body.decodeToString())
        assertEquals(1, fake.requests.size)
    }

    private fun fakeClient(fake: FakeInterceptor): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(fake)
            // Mirror SharedHttpClient.create(): the transport follows redirects itself.
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

    private fun synthesized(
        request: Request,
        code: Int,
        body: String,
        headers: Map<String, String> = emptyMap(),
    ): Response {
        val builder = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Redirect")
            .body(body.toResponseBody("application/octet-stream".toMediaTypeOrNull()))
        for ((name, value) in headers) builder.header(name, value)
        return builder.build()
    }

    private class FakeInterceptor(
        private val handler: (Request) -> Response,
    ) : Interceptor {
        val requests = mutableListOf<Request>()

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            requests += request
            return handler(request)
        }
    }
}
