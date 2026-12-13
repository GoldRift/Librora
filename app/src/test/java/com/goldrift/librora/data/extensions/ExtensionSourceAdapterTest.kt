package com.goldrift.librora.data.extensions

import android.app.Application
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.ChallengeProvider
import com.goldrift.librora.core.network.DnsResolver
import com.goldrift.librora.core.network.HostRateLimit
import com.goldrift.librora.core.network.HostRateLimiter
import com.goldrift.librora.core.network.HttpRequest
import com.goldrift.librora.core.network.HttpResponse
import com.goldrift.librora.core.network.HttpTransport
import com.goldrift.librora.core.network.SourceUrlValidator
import com.goldrift.librora.data.sources.FilterDimension
import com.goldrift.librora.data.sources.SearchFilters
import com.goldrift.librora.data.sources.SourceAdapter
import com.goldrift.librora.data.sources.SourceCapability
import com.goldrift.librora.data.sources.SourceItem
import com.goldrift.librora.data.sources.SourceResolution
import com.goldrift.librora.data.sources.SourceResolutionTarget
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.sources.SourceSearchRequest
import java.net.InetAddress
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class ExtensionSourceAdapterTest {

    private class FakeJsRuntime(
        var handler: (entry: String, request: Map<String, Any?>) -> Any?,
    ) : JsRuntime {
        val calls = mutableListOf<Triple<String, Map<String, Any?>, JsExtensionContext>>()
        val callCount: Int get() = calls.size
        override suspend fun call(
            context: JsExtensionContext,
            entry: String,
            request: Map<String, Any?>,
        ): Any? {
            calls += Triple(entry, request, context)
            return handler(entry, request)
        }
    }

    private fun quoted(values: List<String>): String = values.joinToString(", ") { "\"" + it + "\"" }

    private fun manifest(
        capabilities: List<String> = listOf("search", "detail", "resolveDownload", "resolveTorrent"),
        filters: List<String> = listOf("MEDIA_TYPE"),
        mediaTypes: List<String> = listOf("ebook"),
        hosts: List<String> = listOf("example.com"),
    ): ExtensionManifest {
        val json = """
            {
              "id": "com.example.books",
              "name": "Example Books",
              "version": "1.0.0",
              "apiVersion": 1,
              "mediaTypes": [${quoted(mediaTypes)}],
              "hosts": [${quoted(hosts)}],
              "capabilities": [${quoted(capabilities)}],
              "pagination": "page",
              "filters": [${quoted(filters)}],
              "settings": [
                {"key": "label", "label": "Label", "type": "text", "default": "hello"}
              ]
            }
        """.trimIndent()
        val result = ExtensionManifestParser.parse(json)
        assertTrue("manifest must parse: " + result, result is ExtensionManifestResult.Valid)
        return (result as ExtensionManifestResult.Valid).manifest
    }

    private fun adapter(
        runtime: FakeJsRuntime,
        manifest: ExtensionManifest = manifest(),
        script: String = "// fake",
    ): ExtensionSourceAdapter = ExtensionSourceAdapter(manifest, script, runtime)

    private fun storedItem(m: ExtensionManifest = manifest()): SourceItem = SourceItem(
        sourceId = m.id,
        sourceRef = "abc123",
        sourceUrl = "https://example.com/book/abc123",
        title = "Stored Title",
        author = "An Author",
        mediaType = MediaType.EBOOK,
        format = AssetFormat.EPUB,
        sizeBytes = 999L,
        hashType = HashType.MD5,
        hashValue = "0123456789abcdef0123456789abcdef",
    )

    private fun baseItemMap(): MutableMap<String, Any?> = mutableMapOf(
        "sourceRef" to "abc123",
        "sourceUrl" to "https://example.com/book/abc123",
        "title" to "Literal Title",
    )

    @Test
    fun searchHappyPath() = runBlocking {
        val runtime = FakeJsRuntime { _, _ ->
            listOf(
                baseItemMap().apply {
                    this["hashType"] = "MD5"
                    this["hashValue"] = "0123456789ABCDEF0123456789ABCDEF"
                    this["author"] = "An Author"
                    this["sourceId"] = "BOGUS"
                },
            )
        }
        val m = manifest()
        val result = adapter(runtime, m).search(
            SourceSearchRequest(
                query = "dune",
                page = 2,
                filters = SearchFilters(
                    mediaTypes = setOf(MediaType.EBOOK),
                    languages = setOf("en"),
                    formats = setOf(AssetFormat.EPUB),
                    years = setOf(2020),
                    sourceIds = setOf(SourceId("LIBGEN")),
                ),
            ),
        )
        assertTrue(result is SourceResult.Success)
        val success = result as SourceResult.Success
        assertEquals(1, success.items.size)
        assertEquals(2, success.page)
        val item = success.items[0]
        assertEquals("Literal Title", item.title)
        assertEquals("An Author", item.author)
        assertEquals("0123456789abcdef0123456789abcdef", item.hashValue)
        assertEquals("EBOOK:MD5:0123456789abcdef0123456789abcdef", item.contentKey.value)
        assertEquals(m.id, item.sourceId)
        assertEquals(MediaType.EBOOK, item.mediaType)
        assertEquals(HashType.MD5, item.hashType)

        val captured = runtime.calls.single()
        assertEquals("search", captured.first)
        assertEquals("dune", captured.second["query"])
        assertEquals(2, captured.second["page"])
        @Suppress("UNCHECKED_CAST")
        val filters = captured.second["filters"] as Map<String, Any?>
        assertEquals(listOf("EBOOK"), filters["mediaTypes"])
        assertFalse(filters.containsKey("languages"))
        assertFalse(filters.containsKey("formats"))
        assertFalse(filters.containsKey("years"))
        assertFalse(filters.containsKey("sourceIds"))
        Unit
    }

    @Test
    fun searchFiltersEmptyWhenNoneDeclared() = runBlocking {
        val runtime = FakeJsRuntime { _, _ -> emptyList<Any?>() }
        val result = adapter(runtime, manifest(filters = emptyList())).search(
            SourceSearchRequest("dune", filters = SearchFilters(languages = setOf("en"))),
        )
        assertEquals(SourceResult.Empty, result)
        @Suppress("UNCHECKED_CAST")
        val filters = runtime.calls.single().second["filters"] as Map<String, Any?>
        assertTrue(filters.isEmpty())
        Unit
    }

    @Test
    fun mangledReturnsBecomeTypedFailures() {
        fun searchWith(returnValue: Any?): SourceResult = runBlocking {
            adapter(FakeJsRuntime { _, _ -> returnValue }).search(SourceSearchRequest("dune"))
        }
        (searchWith(listOf(baseItemMap().apply { this["title"] = "  " })) as SourceResult.Refused).also {
            assertTrue(it.reason, it.reason.contains("blank title"))
        }
        (searchWith(listOf(baseItemMap().apply { this["hashType"] = "MD5" })) as SourceResult.Refused).also {
            assertTrue(it.reason, it.reason.contains("missing hash for MD5"))
        }
        (searchWith(listOf(baseItemMap().apply { this["format"] = "XYZ" })) as SourceResult.Refused).also {
            assertTrue(it.reason, it.reason.contains("unknown format"))
        }
        (searchWith(listOf(baseItemMap().apply { this["hashType"] = "SHA1" })) as SourceResult.Refused).also {
            assertTrue(it.reason, it.reason.contains("unknown hashType"))
        }
        (searchWith(
            listOf(baseItemMap().apply { this["hashType"] = "BTIH"; this["hashValue"] = "0123456789abcdef0123456789abcdef" }),
        ) as SourceResult.Refused).also {
            assertTrue(it.reason, it.reason.contains("hash"))
        }
        (searchWith(
            listOf(baseItemMap().apply { this["hashType"] = "NONE"; this["hashValue"] = "0123456789abcdef0123456789abcdef" }),
        ) as SourceResult.Refused).also {
            assertTrue(it.reason, it.reason.contains("hashValue"))
        }
        searchWith(listOf(42)).also { assertTrue(it.toString(), it is SourceResult.Refused) }
        searchWith(42).also { assertTrue(it.toString(), it is SourceResult.Error) }
        searchWith(baseItemMap()).also { assertTrue(it.toString(), it is SourceResult.Error) }
    }

    @Test
    fun outcomeMapping() {
        fun searchWith(returnValue: Any?): SourceResult = runBlocking {
            adapter(FakeJsRuntime { _, _ -> returnValue }).search(SourceSearchRequest("dune"))
        }
        assertEquals(SourceResult.Empty, searchWith(mapOf("outcome" to "empty")))

        val blockedOutcome = searchWith(
            mapOf(
                "outcome" to "blocked",
                "challenge" to mapOf("provider" to "DIAMWALL", "marker" to "js_sha1", "solvable" to true),
            ),
        ) as SourceResult.Blocked
        assertEquals(ChallengeProvider.DIAMWALL, blockedOutcome.challenge.provider)
        assertEquals("js_sha1", blockedOutcome.challenge.marker)
        assertEquals(true, blockedOutcome.challenge.solvable)

        val blockedBridge = searchWith(
            mapOf("challenge" to mapOf("provider" to "DIAMWALL", "marker" to "js_sha1", "solvable" to true)),
        ) as SourceResult.Blocked
        assertEquals(ChallengeProvider.DIAMWALL, blockedBridge.challenge.provider)
        assertEquals("js_sha1", blockedBridge.challenge.marker)
        assertEquals(true, blockedBridge.challenge.solvable)

        assertEquals(
            SourceResult.RateLimited(Duration.ofMillis(1500)),
            searchWith(mapOf("outcome" to "rateLimited", "retryAfterMillis" to 1500)),
        )
        assertEquals(
            SourceResult.RateLimited(Duration.ofMillis(2000)),
            searchWith(mapOf("rateLimited" to mapOf("retryAfterMillis" to 2000L))),
        )
        val refusedRedacted = searchWith(
            mapOf("outcome" to "refused", "reason" to "nope c_token=SECRET"),
        ) as SourceResult.Refused
        assertFalse(refusedRedacted.reason.contains("SECRET"))
        assertTrue(refusedRedacted.reason.contains("[redacted]"))

        assertTrue(searchWith(mapOf("outcome" to "error", "message" to "boom")) is SourceResult.Error)
        val unknown = searchWith(mapOf("outcome" to "weird"))
        assertTrue(unknown.toString(), unknown is SourceResult.Refused)
        val bridgeRefused = searchWith(mapOf("refused" to mapOf("reason" to "REDIRECT_POLICY_REFUSED")))
        assertTrue(bridgeRefused.toString(), bridgeRefused is SourceResult.Refused)
        assertTrue(searchWith(mapOf("error" to mapOf("message" to "x"))) is SourceResult.Error)
    }

    @Test
    fun throwingRuntimeBecomesRedactedError() = runBlocking {
        val r1 = adapter(FakeJsRuntime { _, _ -> throw JsCallException("JS failed: c_token=SECRET") })
            .search(SourceSearchRequest("dune"))
        assertTrue(r1 is SourceResult.Error)
        val msg1 = (r1 as SourceResult.Error).cause.message.orEmpty()
        assertFalse(msg1.contains("SECRET"))

        val r2 = adapter(FakeJsRuntime { _, _ -> throw IllegalStateException("raw https://user:pass@example.com/") })
            .search(SourceSearchRequest("dune"))
        assertTrue(r2 is SourceResult.Error)
        val msg2 = (r2 as SourceResult.Error).cause.message.orEmpty()
        assertFalse(msg2.contains("pass"))
        assertTrue(msg2.contains("[redacted]"))
        Unit
    }

    @Test
    fun undeclaredCapabilityRefusesWithoutCallingRuntime() = runBlocking {
        val searchOnly = manifest(capabilities = listOf("search"))
        val runtime = FakeJsRuntime { _, _ -> error("must not be called") }
        val a = adapter(runtime, searchOnly)
        assertEquals(
            searchOnly.id.value + " does not declare detail",
            (a.detail(storedItem(searchOnly)) as SourceResult.Refused).reason,
        )
        assertTrue(a.resolveDownload(SourceResolutionTarget("abc123", "https://example.com/book/abc123")) is SourceResult.Refused)
        assertTrue(a.resolveTorrent(SourceResolutionTarget("abc123", "https://example.com/book/abc123")) is SourceResult.Refused)
        assertEquals(0, runtime.callCount)

        val noSearchRuntime = FakeJsRuntime { _, _ -> error("must not be called") }
        val noSearch = adapter(noSearchRuntime, manifest(capabilities = listOf("detail")))
        val searchResult = noSearch.search(SourceSearchRequest("dune"))
        assertTrue(searchResult is SourceResult.Refused)
        assertEquals(0, noSearchRuntime.callCount)
        assertEquals(setOf(SourceCapability.DETAIL), noSearch.capabilities)
        assertEquals(setOf(FilterDimension.MEDIA_TYPE), adapter(runtime, manifest()).searchFilterDimensions)
        Unit
    }

    @Test
    fun resolveDownloadValidation() = runBlocking {
        val target = SourceResolutionTarget("abc123", "https://example.com/book/abc123")
        val goodRuntime = FakeJsRuntime { _, _ ->
            mapOf("url" to "https://example.com/dl/file.epub", "fileName" to "file.epub", "sizeBytes" to 123)
        }
        val good = adapter(goodRuntime).resolveDownload(target) as SourceResult.Resolved
        val download = good.resolution as SourceResolution.Download
        assertEquals("https://example.com/dl/file.epub", download.url)
        assertEquals("file.epub", download.fileName)
        assertEquals(123L, download.sizeBytes)
        assertEquals("resolveDownload", goodRuntime.calls.single().first)

        val refusedCases = listOf(
            "http://example.com/dl",
            "https://example.com:8443/dl",
            "https://user:pass@example.com/dl",
            "https://foreign.example.net/dl",
            "https://sub.example.com/dl",
            "https://127.0.0.1/dl",
            "https://localhost/dl",
            "not a url",
        )
        for (url in refusedCases) {
            val runtime = FakeJsRuntime { _, _ -> mapOf("url" to url) }
            val result = adapter(runtime).resolveDownload(target)
            assertTrue("url=" + url + " result=" + result, result is SourceResult.Refused)
            assertEquals(1, runtime.callCount)
            val reason = (result as SourceResult.Refused).reason
            assertFalse("reason must not echo userinfo secret: " + reason, reason.contains("pass"))
        }
        val userinfoReason = (adapter(FakeJsRuntime { _, _ -> mapOf("url" to "https://user:pass@example.com/dl") })
            .resolveDownload(target) as SourceResult.Refused).reason
        assertTrue(userinfoReason, userinfoReason.contains("userinfo"))
        Unit
    }

    @Test
    fun resolveTorrentDerivesHashAndMagnet() = runBlocking {
        val target = SourceResolutionTarget("abc123", "https://example.com/book/abc123")
        val hash40 = "0123456789ABCDEF0123456789ABCDEF01234567"
        val lower = "0123456789abcdef0123456789abcdef01234567"

        val r1 = adapter(FakeJsRuntime { _, _ -> mapOf("infoHash" to hash40) }).resolveTorrent(target)
        val torrent = (r1 as SourceResult.Resolved).resolution as SourceResolution.Torrent
        assertEquals(lower, torrent.infoHash)
        assertEquals("magnet:?xt=urn:btih:" + lower, torrent.magnetUri)

        // The dn supplied by the source is preserved (rebuilt via MagnetUri.btih).
        val r2 = adapter(FakeJsRuntime { _, _ -> mapOf("magnetUri" to "magnet:?xt=urn:btih:" + lower + "&dn=x") })
            .resolveTorrent(target)
        val torrent2 = (r2 as SourceResult.Resolved).resolution as SourceResolution.Torrent
        assertEquals(lower, torrent2.infoHash)
        assertEquals("magnet:?xt=urn:btih:" + lower + "&dn=x", torrent2.magnetUri)

        val disagree = adapter(
            FakeJsRuntime { _, _ ->
                mapOf(
                    "infoHash" to lower,
                    "magnetUri" to "magnet:?xt=urn:btih:ffffffffffffffffffffffffffffffffffffffff",
                )
            },
        ).resolveTorrent(target)
        assertTrue(disagree.toString(), disagree is SourceResult.Refused)

        val bad = adapter(FakeJsRuntime { _, _ -> mapOf("infoHash" to "xyz") }).resolveTorrent(target)
        assertTrue(bad.toString(), bad is SourceResult.Refused)
        Unit
    }

    @Test
    fun detailHappyPath() = runBlocking {
        val runtime = FakeJsRuntime { _, _ ->
            baseItemMap().apply {
                this["hashType"] = "MD5"
                this["hashValue"] = "0123456789abcdef0123456789abcdef"
                this["author"] = "Detail Author"
            }
        }
        val m = manifest()
        val anyAdapter: SourceAdapter = adapter(runtime, m)
        val result = anyAdapter.detail(storedItem(m))
        assertTrue(result is SourceResult.Success)
        val success = result as SourceResult.Success
        assertEquals(1, success.items.size)
        assertEquals(1, success.page)
        assertEquals("Detail Author", success.items[0].author)

        val captured = runtime.calls.single()
        assertEquals("detail", captured.first)
        assertEquals("abc123", captured.second["sourceRef"])
        assertEquals("https://example.com/book/abc123", captured.second["sourceUrl"])
        assertEquals("MD5", captured.second["hashType"])
        assertEquals("0123456789abcdef0123456789abcdef", captured.second["hashValue"])
        assertEquals("EBOOK", captured.second["mediaType"])
        Unit
    }

    @Test
    fun defaultSettingsValuesCoverField() {
        val values = ExtensionSourceAdapter.defaultSettingsValues(manifest())
        assertEquals("hello", values["label"])
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ExtensionSourceAdapterRealRuntimeTest {

    private class FakeTransport(
        private val handler: suspend (HttpRequest) -> HttpResponse,
    ) : HttpTransport {
        override suspend fun execute(request: HttpRequest): HttpResponse = handler(request)
    }

    private fun manifest(): ExtensionManifest {
        val json = """
            {
              "id": "com.example.books",
              "name": "Example Books",
              "version": "1.0.0",
              "apiVersion": 1,
              "mediaTypes": ["ebook"],
              "hosts": ["example.com"],
              "capabilities": ["search"],
              "pagination": "page",
              "settings": []
            }
        """.trimIndent()
        val result = ExtensionManifestParser.parse(json)
        assertTrue(result is ExtensionManifestResult.Valid)
        return (result as ExtensionManifestResult.Valid).manifest
    }

    private fun runtime(transport: HttpTransport): QuickJsRuntime = QuickJsRuntime(
        transport = transport,
        validator = SourceUrlValidator(DnsResolver { listOf(InetAddress.getByName("93.184.216.34")) }),
        rateLimiter = HostRateLimiter(rateForHost = { HostRateLimit(permitsPerSecond = 1_000.0, burst = 100) }),
    )

    @Test
    fun realRuntimeTinyFixtureSearch() = runBlocking {
        val html = """<html><body><a class="book" href="https://example.com/b/1" data-ref="ref1" data-md5="0123456789abcdef0123456789abcdef">Literal Fixture Title</a></body></html>"""
        val transport = FakeTransport { req -> HttpResponse(req.url, 200, emptyMap(), html) }
        val script = """
            async function search(req) {
              const body = await fetchText("https://example.com/s?q=" + encodeURIComponent(req.query));
              const doc = parseHtml(body);
              const els = queryAll(doc, "a.book");
              const first = els[0];
              return [{sourceRef: attr(first, "data-ref"), sourceUrl: attr(first, "href"), title: text(first), hashType: "MD5", hashValue: attr(first, "data-md5")}];
            }
        """.trimIndent()
        val adapter = ExtensionSourceAdapter(manifest(), script, runtime(transport))
        val result = adapter.search(SourceSearchRequest("dune"))
        assertTrue("expected Success but was " + result, result is SourceResult.Success)
        val success = result as SourceResult.Success
        assertEquals(1, success.items.size)
        assertEquals("Literal Fixture Title", success.items[0].title)
        assertEquals(HashType.MD5, success.items[0].hashType)
        assertEquals("EBOOK:MD5:0123456789abcdef0123456789abcdef", success.items[0].contentKey.value)
        Unit
    }

    @Test
    fun realRuntimeThrowingScriptBecomesRedactedError() = runBlocking {
        val transport = FakeTransport { req -> HttpResponse(req.url, 200, emptyMap(), "ok") }
        val script = """
            async function search(req) { throw new Error("kaboom c_token=SECRET"); }
        """.trimIndent()
        val adapter = ExtensionSourceAdapter(manifest(), script, runtime(transport))
        val result = adapter.search(SourceSearchRequest("dune"))
        assertTrue("expected Error but was " + result, result is SourceResult.Error)
        val message = (result as SourceResult.Error).cause.message.orEmpty()
        assertFalse(message.contains("SECRET"))
        Unit
    }
}