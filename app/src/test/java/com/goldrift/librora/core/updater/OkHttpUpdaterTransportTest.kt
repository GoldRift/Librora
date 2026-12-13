package com.goldrift.librora.core.updater

import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class OkHttpUpdaterTransportTest {

    @Test
    fun cleartextInitialUrlIsRefusedWithoutAnyRequest() {
        val fake = FakeInterceptor { req ->
            synthesized(req, 200, "should-not-be-fetched")
        }
        val transport = OkHttpUpdaterTransport(fakeClient(fake))

        assertThrows(IOException::class.java) {
            runBlocking { transport.fetch("http://github.com/GoldRift/Librora/releases/download/v1.2.3/librora.apk") }
        }
        assertEquals(0, fake.requests.size)
    }

    @Test
    fun httpsGithubInitialUrlIsAllowedAsControl() {
        val fake = FakeInterceptor { req -> synthesized(req, 200, "apk-bytes") }
        val transport = OkHttpUpdaterTransport(fakeClient(fake))

        val fetched = runBlocking {
            transport.fetch("https://github.com/GoldRift/Librora/releases/download/v1.2.3/librora.apk")
        }

        assertArrayEquals("apk-bytes".toByteArray(), fetched.bytes)
        assertEquals(1, fake.requests.size)
    }

    @Test
    fun redirectToNonAllowlistedHostIsRefused() {
        val fake = FakeInterceptor { req ->
            synthesized(req, 302, "", headers = mapOf("Location" to "https://evil.example/x"))
        }
        val transport = OkHttpUpdaterTransport(fakeClient(fake))

        assertThrows(IOException::class.java) {
            runBlocking { transport.fetch("https://github.com/GoldRift/Librora/releases/download/v1.2.3/librora.apk") }
        }
        assertEquals(1, fake.requests.size)
    }

    @Test
    fun redirectToCleartextGithubIsRefused() {
        val fake = FakeInterceptor { req ->
            synthesized(req, 302, "", headers = mapOf("Location" to "http://github.com/x.apk"))
        }
        val transport = OkHttpUpdaterTransport(fakeClient(fake))

        assertThrows(IOException::class.java) {
            runBlocking { transport.fetch("https://github.com/GoldRift/Librora/releases/download/v1.2.3/librora.apk") }
        }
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
        request: okhttp3.Request,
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
        private val handler: (okhttp3.Request) -> Response,
    ) : Interceptor {
        val requests = mutableListOf<okhttp3.Request>()

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            requests += request
            return handler(request)
        }
    }
}
