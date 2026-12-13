package com.goldrift.librora.data.extensions

import android.app.Application
import com.goldrift.librora.core.network.DnsResolver
import com.goldrift.librora.core.network.HostRateLimit
import com.goldrift.librora.core.network.HostRateLimiter
import com.goldrift.librora.core.network.HttpRequest
import com.goldrift.librora.core.network.HttpResponse
import com.goldrift.librora.core.network.HttpTransport
import com.goldrift.librora.core.network.SourceUrlValidator
import java.net.InetAddress
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class JsBridgeTest {

    private class FakeTransport(
        private val handler: suspend (HttpRequest) -> HttpResponse,
    ) : HttpTransport {
        val requests: MutableList<HttpRequest> = Collections.synchronizedList(mutableListOf())

        override suspend fun execute(request: HttpRequest): HttpResponse {
            requests += request
            return handler(request)
        }
    }

    private fun manifest(capabilities: List<String> = listOf("search", "detail")): ExtensionManifest {
        val caps = capabilities.joinToString(", ") { "\"" + it + "\"" }
        val json = """
            {
              "id": "com.example.books",
              "name": "Example Books",
              "version": "1.0.0",
              "apiVersion": 1,
              "mediaTypes": ["ebook"],
              "hosts": ["example.com", "cdn.example.org"],
              "capabilities": [$caps],
              "pagination": "page",
              "settings": [
                {"key": "baseUrl", "label": "Base URL", "type": "text", "default": "https://example.com/original"}
              ]
            }
        """.trimIndent()
        val result = ExtensionManifestParser.parse(json)
        assertTrue("manifest must parse: " + result, result is ExtensionManifestResult.Valid)
        return (result as ExtensionManifestResult.Valid).manifest
    }

    private val validator = SourceUrlValidator(
        DnsResolver { listOf(PUBLIC_ADDRESS) },
    )

    private fun runtime(
        transport: HttpTransport,
        logs: MutableList<String> = mutableListOf(),
        timeoutMs: Long = 30_000,
        maxConcurrentCalls: Int = 4,
    ): QuickJsRuntime = QuickJsRuntime(
        transport = transport,
        validator = validator,
        rateLimiter = HostRateLimiter(rateForHost = { HostRateLimit(permitsPerSecond = 1_000.0, burst = 100) }),
        logger = { logs += it },
        timeoutMs = timeoutMs,
        maxConcurrentCalls = maxConcurrentCalls,
    )

    private fun context(
        script: String,
        manifest: ExtensionManifest = manifest(),
        jar: ExtensionCookieJar = ExtensionCookieJar(),
        settingsValues: Map<String, Any?> = emptyMap(),
    ): JsExtensionContext = JsExtensionContext(manifest, script, settingsValues, jar)

    private fun asMap(value: Any?): Map<*, *> {
        assertTrue("expected Map but was " + value, value is Map<*, *>)
        return value as Map<*, *>
    }

    @Test
    fun powSha1SolveThroughJsReturnsLiteralCounter() = runBlocking {
        // Seed/index literals the captured 503 page carries (see DiamWallPowSolverTest).
        val seed = "AD6778374B6B57852650BB5783467A6652CF4C94"
        val index = 10
        val transport = FakeTransport { req -> HttpResponse(req.url, 200, emptyMap(), "ok") }
        val script = """
            async function search(req) {
              const hit = powSha1Solve(req.seed, req.index, "b00b", 1000000);
              const miss = powSha1Solve("B3C1D9E0A5F44B2C8D7E6F0A1B2C3D4E5F607182", 11, "b00b", 100);
              return {counter: hit && hit.counter, secondsOk: hit !== null && hit.seconds >= 0, miss: miss};
            }
        """.trimIndent()
        val result = runtime(transport).call(
            context(script),
            "search",
            mapOf("seed" to seed, "index" to index),
        )
        val map = asMap(result)
        assertEquals("AD6778374B6B57852650BB5783467A6652CF4C9497965", map["counter"])
        assertEquals(true, map["secondsOk"])
        assertEquals(null, map["miss"])
    }

    @Test
    fun fetchTextAndParseHtmlEndToEnd() = runBlocking {
        val html = """<html><body><a class="t" href="/x" data-md5="abc123">Literal Title</a></body></html>"""
        val transport = FakeTransport { req -> HttpResponse(req.url, 200, emptyMap(), html) }
        val script = """
            async function search(req) {
              const body = await fetchText("https://example.com/s");
              const doc = parseHtml(body);
              const els = queryAll(doc, "a.t");
              return {title: text(els[0]), md5: attr(els[0], "data-md5"), html: html(els[0]), count: els.length, firstHandle: els[0]};
            }
        """.trimIndent()
        val rt = runtime(transport)
        val result = rt.call(context(script), "search", emptyMap())
        val map = asMap(result)
        assertEquals("Literal Title", map["title"])
        assertEquals("abc123", map["md5"])
        assertEquals("""<a class="t" href="/x" data-md5="abc123">Literal Title</a>""", map["html"])
        assertEquals(1L, map["count"])
        assertEquals(1, transport.requests.size)

        val bogus = """
            async function search(req) { return {title: text(999999)}; }
        """.trimIndent()
        assertThrows(Exception::class.java) {
            runBlocking { rt.call(context(bogus), "search", emptyMap()) }
        }
        Unit
    }

    @Test
    fun fetchToHostOutsideManifestIsRefusedWithoutTransport() = runBlocking {
        val transport = FakeTransport { req -> HttpResponse(req.url, 200, emptyMap(), "ok") }
        val script = """
            async function search(req) {
              const r = await fetch("https://foreign.example.net/x");
              return {refusedReason: r.refused && r.refused.reason, hasRefused: !!r.refused};
            }
        """.trimIndent()
        val result = runtime(transport).call(context(script), "search", emptyMap())
        val map = asMap(result)
        assertEquals(true, map["hasRefused"])
        assertEquals("INITIAL_REQUEST_REFUSED", map["refusedReason"])
        assertEquals(0, transport.requests.size)
    }

    @Test
    fun fetchCleartextToAllowedHostIsRefusedWithoutTransport() = runBlocking {
        val transport = FakeTransport { req -> HttpResponse(req.url, 200, emptyMap(), "ok") }
        val script = """
            async function search(req) {
              const r = await fetch("http://example.com/s");
              return {refusedReason: r.refused && r.refused.reason, urlRefusal: r.refused && r.refused.urlRefusal, hasRefused: !!r.refused};
            }
        """.trimIndent()
        val result = runtime(transport).call(context(script), "search", emptyMap())
        val map = asMap(result)
        assertEquals(true, map["hasRefused"])
        assertEquals("INVALID_URL", map["refusedReason"])
        assertEquals("NOT_HTTPS", map["urlRefusal"])
        assertEquals(0, transport.requests.size)
    }

    @Test
    fun redirectToForeignHostIsRefusedAfterFirstHopOnly() = runBlocking {
        val transport = FakeTransport { req ->
            HttpResponse(req.url, 302, mapOf("Location" to "https://foreign.example.net/final"), "")
        }
        val script = """
            async function search(req) {
              const r = await fetch("https://example.com/s");
              return {refusedReason: r.refused && r.refused.reason};
            }
        """.trimIndent()
        val result = runtime(transport).call(context(script), "search", emptyMap())
        assertEquals("REDIRECT_POLICY_REFUSED", asMap(result)["refusedReason"])
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun redirectToPrivateHostIsRefusedAfterFirstHopOnly() = runBlocking {
        val transport = FakeTransport { req ->
            HttpResponse(req.url, 302, mapOf("Location" to "https://192.168.1.10/secret"), "")
        }
        val script = """
            async function search(req) {
              const r = await fetch("https://example.com/s");
              return {refusedReason: r.refused && r.refused.reason, urlRefusal: r.refused && r.refused.urlRefusal};
            }
        """.trimIndent()
        val result = runtime(transport).call(context(script), "search", emptyMap())
        val map = asMap(result)
        assertEquals("REDIRECT_INVALID_LOCATION", map["refusedReason"])
        assertEquals("ADDRESS_PRIVATE", map["urlRefusal"])
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun challengeSurfacesExactlyOnceWithBodyCarriedOnce() = runBlocking {
        val fixture = javaClass.getResourceAsStream("/fixtures/zlibrary/diamwall_503.html")!!.bufferedReader().use { it.readText() }
        val transport = FakeTransport { req -> HttpResponse(req.url, 503, emptyMap(), fixture) }
        val script = """
            async function search(req) {
              const r = await fetch("https://example.com/s");
              return {
                provider: r.challenge && r.challenge.provider,
                marker: r.challenge && r.challenge.marker,
                solvable: r.challenge && r.challenge.solvable,
                status: r.status,
                bodyMatches: r.body === req.fixtureBody,
                hasChallenge: !!r.challenge
              };
            }
        """.trimIndent()
        val result = runtime(transport).call(context(script), "search", mapOf("fixtureBody" to fixture))
        val map = asMap(result)
        assertEquals("DIAMWALL", map["provider"])
        assertEquals("js_sha1", map["marker"])
        assertEquals(true, map["solvable"])
        assertEquals(503L, map["status"])
        assertEquals(true, map["bodyMatches"])
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun applyCookiesRefusedWithoutPowCapability() = runBlocking {
        val transport = FakeTransport { req -> HttpResponse(req.url, 200, emptyMap(), "ok") }
        val jar = ExtensionCookieJar()
        val script = """
            async function search(req) {
              const ok = applyCookies("example.com", {c_token: "SECRET", c_time: "1"});
              const body = await fetchText("https://example.com/s");
              return {ok: ok, body: body};
            }
        """.trimIndent()
        val result = runtime(transport).call(
            context(script, manifest = manifest(listOf("search")), jar = jar),
            "search",
            emptyMap(),
        )
        val map = asMap(result)
        assertEquals(false, map["ok"])
        assertEquals(1, transport.requests.size)
        val cookieHeader = transport.requests[0].headers.entries.firstOrNull { it.key.equals("Cookie", true) }?.value
        assertEquals(null, cookieHeader)
    }

    @Test
    fun applyCookiesWithPowCapabilitySendsCookiesOnlyToThatHost() = runBlocking {
        val transport = FakeTransport { req -> HttpResponse(req.url, 200, emptyMap(), "ok") }
        val jar = ExtensionCookieJar()
        val script = """
            async function search(req) {
              const ok = applyCookies("example.com", {c_token: "SECRET", c_time: "1"});
              await fetchText("https://example.com/s");
              await fetchText("https://cdn.example.org/s");
              return {ok: ok};
            }
        """.trimIndent()
        val result = runtime(transport).call(
            context(script, manifest = manifest(listOf("search", "challenge.powSha1")), jar = jar),
            "search",
            emptyMap(),
        )
        assertEquals(true, asMap(result)["ok"])
        assertEquals(2, transport.requests.size)
        val first = transport.requests[0]
        val second = transport.requests[1]
        assertEquals("example.com", first.url.substringAfter("://").substringBefore("/"))
        val cookie = first.headers.entries.firstOrNull { it.key.equals("Cookie", true) }?.value.orEmpty()
        assertTrue("cookie header must carry c_token: " + cookie, cookie.contains("c_token=SECRET"))
        assertTrue("cookie header must carry c_time: " + cookie, cookie.contains("c_time=1"))
        val secondCookie = second.headers.entries.firstOrNull { it.key.equals("Cookie", true) }?.value
        assertEquals(null, secondCookie)
    }

    @Test
    fun cryptoSha1HexBridge() = runBlocking {
        val transport = FakeTransport { req -> HttpResponse(req.url, 200, emptyMap(), "ok") }
        val script = """
            async function search(req) { return {hex: cryptoSha1Hex("abc")}; }
        """.trimIndent()
        val result = runtime(transport).call(context(script), "search", emptyMap())
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", asMap(result)["hex"])
    }

    @Test
    fun settingsAreFrozenAndReadable() = runBlocking {
        val transport = FakeTransport { req -> HttpResponse(req.url, 200, emptyMap(), "ok") }
        val script = """
            async function search(req) {
              settings.baseUrl = "https://evil.example/";
              delete settings.baseUrl;
              return {baseUrl: settings.baseUrl, enabled: settings.enabled, hasNullable: "nullable" in settings};
            }
        """.trimIndent()
        val result = runtime(transport).call(
            context(
                script,
                settingsValues = mapOf(
                    "baseUrl" to "https://example.com/original",
                    "enabled" to true,
                    "nullable" to null,
                ),
            ),
            "search",
            emptyMap(),
        )
        val map = asMap(result)
        assertEquals("https://example.com/original", map["baseUrl"])
        assertEquals(true, map["enabled"])
        assertEquals(false, map["hasNullable"])
    }

    @Test
    fun logBridgeRedactsSecrets() = runBlocking {
        val logs = mutableListOf<String>()
        val transport = FakeTransport { req -> HttpResponse(req.url, 200, emptyMap(), "ok") }
        val script = """
            async function search(req) {
              log("Bearer SECRETB https://dl.test/requestdl?token=SECRETR&file=b.epub https://api.test/v1?api_key=SECRETK c_token=SECRETC c_time=SECRETT");
              return {done: true};
            }
        """.trimIndent()
        runtime(transport, logs).call(context(script), "search", emptyMap())
        assertEquals(1, logs.size)
        assertEquals(
            "Bearer [redacted] https://dl.test/requestdl?token=[redacted]&file=[redacted] " +
                "https://api.test/v1?api_key=[redacted] c_token=[redacted] c_time=[redacted]",
            logs[0],
        )
    }

    @Test
    fun throwingScriptIsRedactedAndRuntimeRecovers() = runBlocking {
        val transport = FakeTransport { req -> HttpResponse(req.url, 200, emptyMap(), "ok") }
        val rt = runtime(transport)
        val bad = """
            async function search(req) { throw new Error("boom c_token=SECRET"); }
        """.trimIndent()
        val ex = assertThrows(Exception::class.java) {
            runBlocking { rt.call(context(bad), "search", emptyMap()) }
        }
        assertTrue("message must be redacted: " + ex.message, ex.message.orEmpty().contains("[redacted]"))
        assertFalse(ex.message.orEmpty().contains("SECRET"))
        val good = """
            async function search(req) { return {ok: "fine"}; }
        """.trimIndent()
        val result = rt.call(context(good), "search", emptyMap())
        assertEquals("fine", asMap(result)["ok"])
    }

    @Test
    fun timeoutDuringFetchThrows() {
        val transport = FakeTransport { req -> delay(10_000); HttpResponse(req.url, 200, emptyMap(), "late") }
        val rt = runtime(transport, timeoutMs = 200)
        val script = """
            async function search(req) {
              const body = await fetchText("https://example.com/slow");
              return {body: body};
            }
        """.trimIndent()
        assertThrows(TimeoutCancellationException::class.java) {
            runBlocking { rt.call(context(script), "search", emptyMap()) }
        }
    }

    @Test
    fun concurrencyCapOneSerializesTransport() = runBlocking {
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        val transport = FakeTransport { req ->
            val now = active.incrementAndGet()
            maxActive.updateAndGet { m -> maxOf(m, now) }
            try {
                delay(400)
                HttpResponse(req.url, 200, emptyMap(), "ok")
            } finally {
                active.decrementAndGet()
            }
        }
        val rt = runtime(transport, maxConcurrentCalls = 1)
        val script = """
            async function search(req) {
              const body = await fetchText("https://example.com/s");
              return {body: body};
            }
        """.trimIndent()
        coroutineScope {
            val a = async(Dispatchers.Default) { rt.call(context(script), "search", emptyMap()) }
            val b = async(Dispatchers.Default) { rt.call(context(script), "search", emptyMap()) }
            val results = awaitAll(a, b)
            assertEquals(2, results.size)
            results.forEach { assertEquals("ok", asMap(it)["body"]) }
        }
        assertEquals(1, maxActive.get())
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun missingEntryThrows() {
        val transport = FakeTransport { req -> HttpResponse(req.url, 200, emptyMap(), "ok") }
        val script = """
            async function other(req) { return {ok: true}; }
        """.trimIndent()
        assertThrows(Exception::class.java) {
            runBlocking { runtime(transport).call(context(script), "search", emptyMap()) }
        }
    }

    @Test
    fun probeTrueWhenEveryDeclaredEntryExists() = runBlocking {
        val transport = FakeTransport { req -> HttpResponse(req.url, 200, emptyMap(), "ok") }
        val script = "async function search(req) { return []; } async function detail(req) { return {}; }"
        assertTrue(runtime(transport).probe(context(script)))
    }

    @Test
    fun probeFalseWhenScriptThrowsAtLoad() = runBlocking {
        val transport = FakeTransport { req -> HttpResponse(req.url, 200, emptyMap(), "ok") }
        val script = "throw new Error('load boom');"
        assertFalse(runtime(transport).probe(context(script)))
    }

    @Test
    fun probeFalseWhenDeclaredEntryMissing() = runBlocking {
        val transport = FakeTransport { req -> HttpResponse(req.url, 200, emptyMap(), "ok") }
        val script = "async function search(req) { return []; }"
        assertFalse(runtime(transport).probe(context(script)))
    }

    private companion object {
        val PUBLIC_ADDRESS: InetAddress = InetAddress.getByName("93.184.216.34")
    }
}
