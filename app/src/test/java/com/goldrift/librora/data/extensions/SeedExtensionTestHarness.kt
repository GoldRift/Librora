package com.goldrift.librora.data.extensions

import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.DnsResolver
import com.goldrift.librora.core.network.HostRateLimit
import com.goldrift.librora.core.network.HostRateLimiter
import com.goldrift.librora.core.network.HttpRequest
import com.goldrift.librora.core.network.HttpResponse
import com.goldrift.librora.core.network.HttpTransport
import com.goldrift.librora.core.network.SourceUrlValidator
import java.io.File
import java.net.InetAddress
import java.net.UnknownHostException
import java.nio.file.Files
import java.util.Collections
import org.junit.Assert.assertTrue

/** Scripted transport for seed-extension adapters; records every request. */
class FakeSeedTransport(
    private val handler: (HttpRequest) -> HttpResponse,
) : HttpTransport {
    val requests: MutableList<HttpRequest> = Collections.synchronizedList(mutableListOf())

    override suspend fun execute(request: HttpRequest): HttpResponse {
        requests += request
        return handler(request)
    }

    fun urls(): List<String> = requests.map { it.url }
}

private val SEED_HOSTS = setOf(
    "libgen.bz", "libgen.gl", "libgen.la", "libgen.vg", "libgen.li", "libgen.is",
    "audiobookbay.lu", "www.audiobookbay.lu",
    "z-library.sk", "z-lib.sk", "1lib.sk", "z-lib.gl", "z-lib.gd",
    "go-to-library.sk", "library-access.sk",
)

fun seedExtensionsDir(): File {
    val fromProperty = System.getProperty("seedExtensions.dir")?.let { File(it) }
    val dir = listOfNotNull(fromProperty, File("build/generated/seed-assets/seed-extensions"))
        .firstOrNull { it.isDirectory }
    assertTrue("seed extensions dir not found (run :app:packageSeedExtensions)", dir != null)
    return dir!!
}

/** Unpacks one seed ZIP and returns (manifest, script) without installing it anywhere. */
fun seedManifestAndScript(sourceId: SourceId): Pair<ExtensionManifest, String> {
    val zip = File(seedExtensionsDir(), sourceId.value + ".zip")
    assertTrue("seed zip missing: " + zip.path, zip.isFile)
    val unpackDir = Files.createTempDirectory("seed-" + sourceId.value).toFile()
    val unpacked = ExtensionPackage.unpack(zip.inputStream(), unpackDir)
    assertTrue("unpack of " + sourceId.value + " must succeed: " + unpacked, unpacked is ExtensionPackageResult.Success)
    val dir = (unpacked as ExtensionPackageResult.Success).directory
    val parsed = ExtensionManifestParser.parse(File(dir, "manifest.json").readText())
    assertTrue("seed manifest must parse: " + parsed, parsed is ExtensionManifestResult.Valid)
    return (parsed as ExtensionManifestResult.Valid).manifest to File(dir, "main.js").readText()
}

/** Builds the real host adapter for a seed extension over [transport]; no store install. */
fun seedExtensionAdapter(
    sourceId: SourceId,
    transport: HttpTransport,
    jar: ExtensionCookieJar = ExtensionCookieJar(),
): ExtensionSourceAdapter {
    val (manifest, script) = seedManifestAndScript(sourceId)
    val runtime = QuickJsRuntime(
        transport = transport,
        validator = SourceUrlValidator(
            DnsResolver { host ->
                if (host.lowercase() in SEED_HOSTS) {
                    listOf(InetAddress.getByName("93.184.216.34"))
                } else {
                    throw UnknownHostException(host)
                }
            },
        ),
        rateLimiter = HostRateLimiter(rateForHost = { HostRateLimit(permitsPerSecond = 1_000.0, burst = 100) }),
    )
    return ExtensionSourceAdapter(
        manifest,
        script,
        runtime,
        cookieJar = jar,
        settingsValues = ExtensionSourceAdapter.defaultSettingsValues(manifest),
    )
}

fun seedFixtureText(path: String): String =
    SeedExtensionTestHarnessMarker::class.java.getResourceAsStream("/fixtures/" + path)!!.bufferedReader().use { it.readText() }

private object SeedExtensionTestHarnessMarker
