package com.goldrift.librora.data.extensions

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.LibroraDatabase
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
import com.goldrift.librora.data.sources.SourceItem
import com.goldrift.librora.data.sources.SourceResolution
import com.goldrift.librora.data.sources.SourceResolutionTarget
import com.goldrift.librora.data.sources.SourceResult
import com.goldrift.librora.data.sources.SourceSearchRequest
import com.google.gson.JsonParser
import java.io.File
import java.net.InetAddress
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Collections
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SeedExtensionConformanceTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var database: LibroraDatabase
    private lateinit var rootDir: File

    private class FakeTransport(
        private val handler: (HttpRequest) -> HttpResponse,
    ) : HttpTransport {
        val requests: MutableList<HttpRequest> = Collections.synchronizedList(mutableListOf())

        override suspend fun execute(request: HttpRequest): HttpResponse {
            requests += request
            return handler(request)
        }

        fun urls(): List<String> = requests.map { it.url }
    }

    private data class Harness(
        val adapter: ExtensionSourceAdapter,
        val runtime: QuickJsRuntime,
        val context: JsExtensionContext,
        val jar: ExtensionCookieJar,
    )

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LibroraDatabase::class.java,
        ).build()
        rootDir = temp.newFolder("extensions")
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun seedDir(): File {
        val fromProperty = System.getProperty("seedExtensions.dir")?.let { File(it) }
        val dir = listOfNotNull(fromProperty, File("build/generated/seed-assets/seed-extensions"))
            .firstOrNull { it.isDirectory }
        assertTrue(
            "seed extensions dir not found: seedExtensions.dir=" + System.getProperty("seedExtensions.dir") +
                ", fallback build/generated/seed-assets/seed-extensions (run :app:packageSeedExtensions)",
            dir != null,
        )
        return dir!!
    }

    private fun permissiveRateLimiter(): HostRateLimiter =
        HostRateLimiter(rateForHost = { HostRateLimit(permitsPerSecond = 1_000.0, burst = 100) })

    private fun validator(): SourceUrlValidator = SourceUrlValidator(
        DnsResolver { host ->
            if (host.lowercase() in ALL_SEED_HOSTS) {
                listOf(InetAddress.getByName("93.184.216.34"))
            } else {
                throw UnknownHostException(host)
            }
        },
    )

    private fun store(): FileExtensionStore {
        val probeRuntime = QuickJsRuntime(
            transport = FakeTransport { request -> HttpResponse(request.url, 200, emptyMap(), "ok") },
            validator = validator(),
            rateLimiter = permissiveRateLimiter(),
        )
        val probe = ExtensionProbe { manifest, script ->
            probeRuntime.probe(
                JsExtensionContext(
                    manifest,
                    script,
                    ExtensionSourceAdapter.defaultSettingsValues(manifest),
                    ExtensionCookieJar(),
                ),
            )
        }
        return FileExtensionStore(rootDir, database.installedExtensionDao(), probe)
    }

    private suspend fun installAllSeeds(store: ExtensionStore): Map<SourceId, InstalledPackage> {
        val dir = seedDir()
        val installed = mutableMapOf<SourceId, InstalledPackage>()
        for (id in listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB)) {
            val zip = File(dir, id.value + ".zip")
            assertTrue("seed zip missing: " + zip.path, zip.isFile)
            val unpackDir = File(temp.root, "unpack-" + id.value)
            val unpacked = ExtensionPackage.unpack(zip.inputStream(), unpackDir)
            assertTrue("unpack of " + id.value + " must succeed: " + unpacked, unpacked is ExtensionPackageResult.Success)
            val result = store.install(unpackDir, ExtensionOrigin.Seed)
            assertTrue("install of " + id.value + " must succeed: " + result, result is ExtensionInstallResult.Installed)
            installed[id] = (result as ExtensionInstallResult.Installed).installedPackage
        }
        return installed
    }

    private fun harness(
        installed: InstalledPackage,
        transport: FakeTransport,
        jar: ExtensionCookieJar = ExtensionCookieJar(),
    ): Harness {
        val script = File(installed.directory, "main.js").readText()
        val runtime = QuickJsRuntime(
            transport = transport,
            validator = validator(),
            rateLimiter = permissiveRateLimiter(),
        )
        val settingsValues = ExtensionSourceAdapter.defaultSettingsValues(installed.manifest)
        val adapter = ExtensionSourceAdapter(
            installed.manifest,
            script,
            runtime,
            cookieJar = jar,
            settingsValues = settingsValues,
        )
        val context = JsExtensionContext(installed.manifest, script, settingsValues, jar)
        return Harness(adapter, runtime, context, jar)
    }

    private fun fixture(path: String): String =
        javaClass.getResourceAsStream("/fixtures/" + path)!!.bufferedReader().use { it.readText() }

    private fun response(request: HttpRequest, status: Int = 200, body: String): HttpResponse =
        HttpResponse(request.url, status, emptyMap(), body)

    private fun down(request: HttpRequest): HttpResponse = response(request, body = DOWN_PAGE)

    private fun cookieHeader(request: HttpRequest): String? =
        request.headers.entries.firstOrNull { it.key.equals("Cookie", ignoreCase = true) }?.value

    private fun sha256Hex(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }

    @Test
    fun seedIndexMatchesZipBytesAndEntriesAreFixed() {
        val dir = seedDir()
        val index = JsonParser.parseString(File(dir, "index.json").readText()).asJsonObject
        val sources = index.getAsJsonArray("sources")
        val ids = sources.map { it.asJsonObject.get("id").asString }.toSet()
        assertEquals(setOf("LIBGEN", "ZLIBRARY", "ABB"), ids)

        for (element in sources) {
            val entry = element.asJsonObject
            val id = entry.get("id").asString
            assertEquals(id + ".zip", entry.get("file").asString)
            val zip = File(dir, id + ".zip")
            assertTrue("seed zip missing: " + zip.path, zip.isFile)
            assertEquals("sha256 mismatch for " + id, entry.get("sha256").asString, sha256Hex(zip))
            assertEquals("size mismatch for " + id, entry.get("size").asLong, zip.length())

            ZipFile(zip).use { zipFile ->
                val entries = zipFile.entries().toList()
                assertTrue("zip entries must not be directories for " + id, entries.none { it.isDirectory })
                assertEquals(
                    "zip entries for " + id,
                    listOf("main.js", "manifest.json"),
                    entries.map { it.name }.sorted(),
                )
                assertEquals(
                    "zip entry times must all be equal for " + id,
                    1,
                    entries.map { it.time }.toSet().size,
                )
            }
        }
    }

    @Test
    fun installsAllThreeSeedsInLegacyOrder() = runBlocking {
        val store = store()
        installAllSeeds(store)
        assertEquals(
            listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB),
            store.list().map { it.entity.sourceId },
        )
        Unit
    }

    @Test
    fun searchLisFixtureYieldsKotlinLiterals() = runBlocking {
        val installed = installAllSeeds(store())[SourceId.LIBGEN]!!
        val transport = FakeTransport { request ->
            val url = request.url.toHttpUrlOrNull()
            if (url != null && url.host == "libgen.li" && url.encodedPath == "/index.php" &&
                url.queryParameter("req") == "dune"
            ) {
                response(request, body = fixture("libgen/search_li.html"))
            } else {
                down(request)
            }
        }
        val result = harness(installed, transport).adapter.search(SourceSearchRequest("dune"))

        assertTrue(result is SourceResult.Success)
        val success = result as SourceResult.Success
        assertEquals(1, success.page)
        assertEquals(10, success.items.size)

        val dune = success.items[1]
        assertEquals("Dune 1", dune.title)
        assertEquals("Frank Herbert - Le cycle de Dune - 1", dune.author)
        assertEquals("Presses Pocket", dune.publisher)
        assertEquals("French", dune.language)
        assertNull(dune.year)
        assertEquals(AssetFormat.EPUB, dune.format)
        assertEquals(799_744L, dune.sizeBytes)
        assertEquals("e7c75dc2964ce80c19cb69140aae8614", dune.sourceRef)
        assertEquals("e7c75dc2964ce80c19cb69140aae8614", dune.hashValue)
        assertEquals("https://libgen.li/edition.php?id=143673667", dune.sourceUrl)
        assertEquals("EBOOK:MD5:e7c75dc2964ce80c19cb69140aae8614", dune.contentKey.value)

        val comic = success.items[0]
        assertEquals("Dune - The official Marvel Comics adaptation", comic.title)
        assertNull(comic.format)
        assertEquals(1984, comic.year)
        Unit
    }

    @Test
    fun detailAndResolveDownloadReturnGetPhpLink() = runBlocking {
        val installed = installAllSeeds(store())[SourceId.LIBGEN]!!
        val transport = FakeTransport { request ->
            val url = request.url.toHttpUrlOrNull()
            if (url != null && url.host == "libgen.li" && url.encodedPath == "/edition.php" &&
                url.queryParameter("id") == "317043"
            ) {
                response(request, body = fixture("libgen/detail_li.html"))
            } else {
                down(request)
            }
        }
        val adapter = harness(installed, transport).adapter
        val item = SourceItem(
            sourceId = SourceId.LIBGEN,
            sourceRef = "e0d1e178d828288622b7ee6b8dc4dfbe",
            sourceUrl = "https://libgen.li/edition.php?id=317043",
            title = "A Book",
            mediaType = MediaType.EBOOK,
            hashType = HashType.MD5,
            hashValue = "e0d1e178d828288622b7ee6b8dc4dfbe",
        )

        val detailResult = adapter.detail(item)
        assertTrue(detailResult is SourceResult.Success)
        val detail = (detailResult as SourceResult.Success).items.single()
        assertEquals("e0d1e178d828288622b7ee6b8dc4dfbe", detail.sourceRef)
        assertEquals("e0d1e178d828288622b7ee6b8dc4dfbe", detail.hashValue)
        assertEquals("Dune - The official Marvel Comics adaptation", detail.title)
        assertEquals(
            "Macchio, Ralph (sc.);Sienkiewicz, Bill (des.);Scheele, Christie (col.);",
            detail.author,
        )
        assertEquals("Marvel", detail.publisher)
        assertEquals(1984, detail.year)
        assertEquals("English", detail.language)
        assertEquals(27_585_735L, detail.sizeBytes)
        assertEquals(
            "https://libgen.li/comicscovers/913000/e0d1e178d828288622b7ee6b8dc4dfbe_small.jpg",
            detail.coverUrl,
        )
        assertEquals("EBOOK:MD5:e0d1e178d828288622b7ee6b8dc4dfbe", detail.contentKey.value)

        val resolved = adapter.resolveDownload(
            SourceResolutionTarget(
                "e0d1e178d828288622b7ee6b8dc4dfbe",
                "https://libgen.li/edition.php?id=317043",
            ),
        )
        assertEquals(
            SourceResult.Resolved(
                SourceResolution.Download(
                    "https://libgen.li/get.php?md5=e0d1e178d828288622b7ee6b8dc4dfbe",
                    sizeBytes = 27_585_735L,
                ),
            ),
            resolved,
        )
        Unit
    }

    @Test
    fun legacyResolveThroughAds() = runBlocking {
        val installed = installAllSeeds(store())[SourceId.LIBGEN]!!
        val transport = FakeTransport { request ->
            val url = request.url.toHttpUrlOrNull()
            when {
                url != null && url.host == "libgen.is" && url.encodedPath == "/book/index.php" &&
                    url.queryParameter("md5") == "F7D8DB14EB015FA886B0E4F7AA2F3CE7" ->
                    response(request, body = fixture("libgen/detail_legacy.html"))

                url != null && url.host == "libgen.is" && url.encodedPath == "/ads.php" &&
                    url.queryParameter("md5") == "f7d8db14eb015fa886b0e4f7aa2f3ce7" ->
                    response(request, body = fixture("libgen/ads_li.html"))

                else -> down(request)
            }
        }
        val result = harness(installed, transport).adapter.resolveDownload(
            SourceResolutionTarget(
                "F7D8DB14EB015FA886B0E4F7AA2F3CE7",
                "https://libgen.is/book/index.php?md5=F7D8DB14EB015FA886B0E4F7AA2F3CE7",
            ),
        )
        assertEquals(
            SourceResult.Resolved(
                SourceResolution.Download(
                    "https://libgen.is/get.php?md5=f7d8db14eb015fa886b0e4f7aa2f3ce7&key=QQQIHBCT9YEUQDIA",
                    "Edward W Said-Orientalism-Pantheon Books (1978).pdf",
                    sizeBytes = 1_757_290L,
                ),
            ),
            result,
        )
        Unit
    }

    @Test
    fun multiFileEditionDetailAndResolveUseTheRequestedRow() = runBlocking {
        val installed = installAllSeeds(store())[SourceId.LIBGEN]!!
        val picked = "f5c3c30f2128df426e0608e2f0bfdfd3"
        val editionUrl = "https://libgen.bz/edition.php?id=6414692"
        val transport = FakeTransport { request ->
            val url = request.url.toHttpUrlOrNull()
            when {
                url != null && url.host == "libgen.bz" && url.encodedPath == "/edition.php" ->
                    response(request, body = fixture("libgen/edition_multi.html"))

                url != null && url.host == "libgen.bz" && url.encodedPath == "/ads.php" &&
                    url.queryParameter("md5") == picked ->
                    response(
                        request,
                        body = "<html><body><a href=\"get.php?md5=$picked&key=TESTKEY\">GET</a></body></html>",
                    )

                else -> down(request)
            }
        }
        val adapter = harness(installed, transport).adapter

        val detailResult = adapter.detail(
            SourceItem(
                sourceId = SourceId.LIBGEN,
                sourceRef = picked,
                sourceUrl = editionUrl,
                title = "Project Hail Mary",
                mediaType = MediaType.EBOOK,
                hashType = HashType.MD5,
                hashValue = picked,
            ),
        )
        assertTrue(detailResult is SourceResult.Success)
        val detail = (detailResult as SourceResult.Success).items.single()
        assertEquals(picked, detail.sourceRef)
        assertEquals(9_585_296L, detail.sizeBytes)
        assertEquals("EBOOK:MD5:$picked", detail.contentKey.value)

        val resolved = adapter.resolveDownload(SourceResolutionTarget(picked, editionUrl))
        assertTrue(resolved is SourceResult.Resolved)
        val download = (resolved as SourceResult.Resolved).resolution as SourceResolution.Download
        assertEquals("https://libgen.bz/get.php?md5=$picked&key=TESTKEY", download.url)
        assertEquals(9_585_296L, download.sizeBytes)
        Unit
    }

    @Test
    fun searchDetailAndAliasLiterals() = runBlocking {
        val installed = installAllSeeds(store())[SourceId.ABB]!!

        val settings = installed.manifest.settings
        assertEquals(1, settings.size)
        val baseUrl = settings.single()
        assertTrue("ABB baseUrl setting must be a Url field", baseUrl is ExtensionSettingField.Url)
        baseUrl as ExtensionSettingField.Url
        assertEquals("baseUrl", baseUrl.key)
        assertEquals("https://audiobookbay.lu", baseUrl.default)
        assertEquals(listOf("audiobookbay.lu", "www.audiobookbay.lu"), baseUrl.allowedHosts)

        val transport = FakeTransport { request ->
            val url = request.url.toHttpUrlOrNull()
            when {
                url != null && url.host == "audiobookbay.lu" && url.encodedPath == "/" &&
                    url.queryParameter("s") == "dune" ->
                    response(request, body = fixture("abb/search.html"))

                else -> down(request)
            }
        }
        val result = harness(installed, transport).adapter.search(SourceSearchRequest("dune"))
        assertTrue(result is SourceResult.Success)
        val item = (result as SourceResult.Success).items[0]
        assertEquals("lorhd-of-the-rings-complete-tolkien-works-jrr-tolkien", item.sourceRef)
        assertEquals(
            "https://audiobookbay.lu/abss/lorhd-of-the-rings-complete-tolkien-works-jrr-tolkien/",
            item.sourceUrl,
        )
        assertEquals("Lord of the Rings (Complete Tolkien works) - J.R.R Tolkien", item.title)
        assertNull(item.author)
        assertEquals("English", item.language)
        assertEquals(MediaType.AUDIOBOOK, item.mediaType)
        assertEquals(AssetFormat.M4B, item.format)
        assertEquals(14_280_766_259L, item.sizeBytes)
        assertEquals(ABB_LOTR_COVER, item.coverUrl)
        assertEquals(HashType.NONE, item.hashType)
        assertEquals(
            "AUDIOBOOK:SOURCE:ABB:lorhd-of-the-rings-complete-tolkien-works-jrr-tolkien",
            item.contentKey.value,
        )
        Unit
    }

    @Test
    fun detailViaAudioBooksAlias() = runBlocking {
        val installed = installAllSeeds(store())[SourceId.ABB]!!
        val transport = FakeTransport { request ->
            val url = request.url.toHttpUrlOrNull()
            if (url != null && url.host == "audiobookbay.lu" &&
                url.encodedPath == "/abss/lorhd-of-the-rings-complete-tolkien-works-jrr-tolkien/"
            ) {
                response(request, body = fixture("abb/detail.html"))
            } else {
                down(request)
            }
        }
        val item = SourceItem(
            sourceId = SourceId.ABB,
            sourceRef = "lorhd-of-the-rings-complete-tolkien-works-jrr-tolkien",
            sourceUrl = "https://www.audiobookbay.lu/audio-books/lorhd-of-the-rings-complete-tolkien-works-jrr-tolkien/",
            title = "A Book",
            mediaType = MediaType.AUDIOBOOK,
            hashType = HashType.NONE,
        )
        val result = harness(installed, transport).adapter.detail(item)

        assertEquals(
            listOf("https://audiobookbay.lu/abss/lorhd-of-the-rings-complete-tolkien-works-jrr-tolkien/"),
            transport.urls(),
        )
        assertTrue(result is SourceResult.Success)
        val detail = (result as SourceResult.Success).items.single()
        assertEquals("6caa5c5a3e593c51d8a1ff836a5155b6302024e8", detail.sourceRef)
        assertEquals("6caa5c5a3e593c51d8a1ff836a5155b6302024e8", detail.hashValue)
        assertEquals("J.R.R Tolkien", detail.author)
        assertEquals("English", detail.language)
        assertEquals(AssetFormat.M4B, detail.format)
        assertEquals(14_280_766_259L, detail.sizeBytes)
        assertEquals(ABB_LOTR_COVER, detail.coverUrl)
        assertEquals("AUDIOBOOK:BTIH:6caa5c5a3e593c51d8a1ff836a5155b6302024e8", detail.contentKey.value)
        Unit
    }

    @Test
    fun resolveTorrentBothLevels() = runBlocking {
        val installed = installAllSeeds(store())[SourceId.ABB]!!
        val transport = FakeTransport { request ->
            val url = request.url.toHttpUrlOrNull()
            if (url != null && url.host == "audiobookbay.lu" &&
                url.encodedPath == "/abss/lorhd-of-the-rings-complete-tolkien-works-jrr-tolkien/"
            ) {
                response(request, body = fixture("abb/detail.html"))
            } else {
                down(request)
            }
        }
        val harness = harness(installed, transport)
        val target = SourceResolutionTarget(
            sourceRef = "6CAA5C5A3E593C51D8A1FF836A5155B6302024E8",
            sourceUrl = "https://www.audiobookbay.lu/abss/lorhd-of-the-rings-complete-tolkien-works-jrr-tolkien/",
        )

        // Host adapter rebuilds the magnet from the hash and the dn the source supplied.
        val viaAdapter = harness.adapter.resolveTorrent(target)
        assertEquals(
            SourceResult.Resolved(
                SourceResolution.Torrent(
                    infoHash = "6caa5c5a3e593c51d8a1ff836a5155b6302024e8",
                    magnetUri = "magnet:?xt=urn:btih:6caa5c5a3e593c51d8a1ff836a5155b6302024e8" +
                        "&dn=Lord%20of%20the%20Rings%20%28Complete%20Tolkien%20works%29%20-%20J.R.R%20Tolkien",
                ),
            ),
            viaAdapter,
        )

        val direct = harness.runtime.call(
            harness.context,
            "resolveTorrent",
            mapOf(
                "sourceRef" to "6CAA5C5A3E593C51D8A1FF836A5155B6302024E8",
                "sourceUrl" to
                    "https://www.audiobookbay.lu/abss/lorhd-of-the-rings-complete-tolkien-works-jrr-tolkien/",
            ),
        )
        assertTrue("direct resolveTorrent must return a map", direct is Map<*, *>)
        val map = direct as Map<*, *>
        assertEquals("6caa5c5a3e593c51d8a1ff836a5155b6302024e8", map["infoHash"])
        assertEquals(
            "magnet:?xt=urn:btih:6caa5c5a3e593c51d8a1ff836a5155b6302024e8" +
                "&dn=Lord%20of%20the%20Rings%20%28Complete%20Tolkien%20works%29%20-%20J.R.R%20Tolkien",
            map["magnetUri"],
        )
        Unit
    }

    @Test
    fun searchSolvesPowAndReplaysWithCookies() = runBlocking {
        val installed = installAllSeeds(store())[SourceId.ZLIBRARY]!!
        val jar = ExtensionCookieJar()
        val gdSearchCount = java.util.concurrent.atomic.AtomicInteger(0)
        val transport = FakeTransport { request ->
            val url = request.url.toHttpUrlOrNull()
            if (url != null && url.host == "z-lib.gd" && url.encodedPath == "/s/dune") {
                if (gdSearchCount.incrementAndGet() == 1) {
                    response(request, status = 503, body = fixture("zlibrary/diamwall_503.html"))
                } else {
                    response(request, body = fixture("zlibrary/search.html"))
                }
            } else {
                down(request)
            }
        }
        val result = harness(installed, transport, jar).adapter.search(SourceSearchRequest("dune"))

        assertTrue(result is SourceResult.Success)
        val success = result as SourceResult.Success
        assertEquals(3, success.items.size)
        val item = success.items[0]
        assertEquals("11735659", item.sourceRef)
        assertEquals("https://z-lib.gd/book/11735659/e48a0d/dune.html", item.sourceUrl)
        assertEquals("Dune", item.title)
        assertEquals("Frank Herbert", item.author)
        assertEquals("English", item.language)
        assertEquals(2003, item.year)
        assertEquals(AssetFormat.EPUB, item.format)
        assertEquals(1_939_865L, item.sizeBytes)
        assertEquals(HashType.NONE, item.hashType)
        assertEquals(
            "https://s3proxy.cdn-zlib.sk/covers100/collections/userbooks/" +
                "dd995d99a24f9a7645183b5352e620ebfcc5280857e8ed23d033927eb9ce531b.jpg",
            item.coverUrl,
        )
        assertEquals("EBOOK:SOURCE:ZLIBRARY:11735659", item.contentKey.value)

        val gdRequests = transport.requests.filter {
            it.url.toHttpUrlOrNull()?.host == "z-lib.gd"
        }
        assertEquals(2, gdRequests.size)
        assertNull(cookieHeader(gdRequests[0]))
        val cookie = cookieHeader(gdRequests[1])
        assertTrue(
            "replay cookie must match the solved pair: " + cookie,
            cookie != null && SOLVED_COOKIE.matches(cookie),
        )
        assertEquals(
            "AD6778374B6B57852650BB5783467A6652CF4C9497965",
            jar.get(SourceId.ZLIBRARY, "z-lib.gd")["c_token"],
        )
        Unit
    }

    @Test
    fun browserOnlyBlockedNoSolveNoCookie() = runBlocking {
        val installed = installAllSeeds(store())[SourceId.ZLIBRARY]!!
        val jar = ExtensionCookieJar()
        val transport = FakeTransport { request ->
            val url = request.url.toHttpUrlOrNull()
            if (url != null && url.host == "z-lib.gd" && url.encodedPath == "/s/dune") {
                response(request, status = 517, body = fixture("zlibrary/diamwall_v2.html"))
            } else {
                down(request)
            }
        }
        val result = harness(installed, transport, jar).adapter.search(SourceSearchRequest("dune"))

        assertTrue(result is SourceResult.Blocked)
        assertEquals(ChallengeProvider.DIAMWALL, (result as SourceResult.Blocked).challenge.provider)
        val gdRequests = transport.requests.filter {
            it.url.toHttpUrlOrNull()?.host == "z-lib.gd"
        }
        assertEquals(1, gdRequests.size)
        assertTrue(
            "no recorded request may carry a Cookie header",
            transport.requests.all { cookieHeader(it) == null },
        )
        assertTrue(jar.get(SourceId.ZLIBRARY, "z-lib.gd").isEmpty())
        Unit
    }

    @Test
    fun detailAndResolveDownload() = runBlocking {
        val installed = installAllSeeds(store())[SourceId.ZLIBRARY]!!
        val transport = FakeTransport { request ->
            val url = request.url.toHttpUrlOrNull()
            if (url != null && url.host == "z-lib.gd" &&
                url.encodedPath == "/book/11735659/e48a0d/dune.html"
            ) {
                response(request, body = fixture("zlibrary/book.html"))
            } else {
                down(request)
            }
        }
        val adapter = harness(installed, transport).adapter
        val item = SourceItem(
            sourceId = SourceId.ZLIBRARY,
            sourceRef = "11735659",
            sourceUrl = "https://z-lib.gd/book/11735659/e48a0d/dune.html",
            title = "Dune",
            mediaType = MediaType.EBOOK,
            hashType = HashType.NONE,
        )

        val detailResult = adapter.detail(item)
        assertTrue(detailResult is SourceResult.Success)
        val detail = (detailResult as SourceResult.Success).items.single()
        assertEquals("11735659", detail.sourceRef)
        assertEquals("https://z-lib.gd/book/11735659/e48a0d/dune.html", detail.sourceUrl)
        assertEquals("Dune", detail.title)
        assertEquals("Frank Herbert", detail.author)
        assertTrue(
            "description must start with the book blurb",
            detail.description != null &&
                detail.description.startsWith("Frank Herbert's classic masterpiece") &&
                detail.description.length > 200,
        )
        assertEquals("english", detail.language)
        assertEquals(2003, detail.year)
        assertEquals("Penguin Publishing Group", detail.publisher)
        assertEquals(AssetFormat.EPUB, detail.format)
        assertEquals(1_939_865L, detail.sizeBytes)
        assertEquals(HashType.NONE, detail.hashType)
        assertEquals("EBOOK:SOURCE:ZLIBRARY:11735659", detail.contentKey.value)

        val resolved = adapter.resolveDownload(
            SourceResolutionTarget(
                "11735659",
                "https://z-lib.gd/book/11735659/e48a0d/dune.html",
            ),
        )
        assertEquals(
            SourceResult.Resolved(
                SourceResolution.Download(
                url = "https://z-lib.gd/dl/11735659/6ed06d",
                fileName = "Frank Herbert - Dune (2003).epub",
            ),
            ),
            resolved,
        )
        assertTrue(
            ((resolved as SourceResult.Resolved).resolution as SourceResolution.Download).headers.isEmpty(),
        )
        Unit
    }

    private companion object {
        const val DOWN_PAGE =
            """<html><head><title>down</title></head><body>x</body></html>"""

        const val ABB_LOTR_COVER =
            "https://external-content.duckduckgo.com/iu/?u=https%3A%2F%2Fi5.helikon.bg%2Fproducts" +
                "%2F0074%2F17%2F170074%2F170074_b.jpg%3Ft%3D1631785116&f=1&nofb=1&ipt=" +
                "6cf24f9f2355372730ebb28247f1dcf470f32d8fc9c0"

        val SOLVED_COOKIE =
            Regex("""c_token=AD6778374B6B57852650BB5783467A6652CF4C9497965; c_time=\d+""")

        val ALL_SEED_HOSTS = setOf(
            "libgen.bz", "libgen.gl", "libgen.la", "libgen.vg", "libgen.li", "libgen.is",
            "audiobookbay.lu", "www.audiobookbay.lu",
            "z-library.sk", "z-lib.sk", "1lib.sk", "z-lib.gl", "z-lib.gd",
            "go-to-library.sk", "library-access.sk",
        )
    }
}
