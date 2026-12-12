package com.goldrift.librora.data.sources.mirror

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SlumMirrorCatalogueTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun ordersByProtectionStatusLatencyThenHostAndDropsDownMirrors() = runTest {
        val transport = SlumTransport(fixturePages())
        val catalogue = buildCatalogue(transport)

        val mirrors = catalogue.mirrors()

        assertEquals(
            listOf(
                "libgen.li",
                "libgen.bz",
                "yqrii5.org",
                "wbsg8v.xyz",
                "libgen.vg",
                "annas-archive.gl",
                "annas-archive.pk",
                "software.annas-archive.gl",
                "annas-archive.gd",
                "welib.org",
                "libgen.la",
                "z-lib.gd",
                "library-access.sk",
                "z-lib.gl",
                "libgen.gl",
                "go-to-library.sk",
                "1lib.sk",
                "z-lib.sk",
                "z-library.sk",
            ),
            mirrors.map { it.host },
        )
        assertFalse(mirrors.any { it.status == SlumStatus.DOWN })
        assertEquals(4, transport.requests.size)
    }

    @Test
    fun downMirrorsAreNeverPublishedOrPersisted() = runTest {
        val html = """
            <div class="card" id="annas.down">
              <a href="https://annas-down.example" class="card-title">annas-down.example</a>
              <span class="status-badge down">DOWN</span>
              <div class="timeline">
                <span data-status="DOWN" data-http-status="503" data-latency="9000"></span>
              </div>
            </div>
            <div class="card" id="annas.up">
              <a href="https://annas-up.example" class="card-title">annas-up.example</a>
              <span class="status-badge up">UP</span>
              <div class="timeline">
                <span data-status="UP" data-http-status="200" data-latency="100"></span>
              </div>
            </div>
        """.trimIndent()
        val pages = MirrorService.entries.associateWith { "" }.toMutableMap()
        pages[MirrorService.ANNAS] = html
        val store = MemorySlumMirrorStore()
        val catalogue = buildCatalogue(SlumTransport(pages), store)

        val mirrors = catalogue.mirrors()

        assertEquals(listOf("annas-up.example"), mirrors.map { it.host })
        assertEquals(listOf("annas-up.example"), store.mirrors.map { it.host })
    }

    @Test
    fun successfulFetchIsCachedForTenMinutesAndForcedRefreshBypassesIt() = runTest {
        val clock = FakeClock()
        val transport = SlumTransport(fixturePages())
        val catalogue = buildCatalogue(transport, clock = clock, refreshScope = CoroutineScope(coroutineContext + SupervisorJob()))

        val first = catalogue.mirrors()
        assertEquals(4, transport.requests.size)

        clock.advance(SlumMirrorCatalogue.CACHE_TTL_MILLIS - 1)
        assertEquals(first, catalogue.mirrors())
        assertEquals(4, transport.requests.size)

        clock.advance(2)
        // Past the TTL the stale list is served at once and the refresh runs in the background.
        assertEquals(first, catalogue.mirrors())
        assertEquals(4, transport.requests.size)
        advanceUntilIdle()
        assertEquals(8, transport.requests.size)
        assertEquals(first, catalogue.mirrors())
        assertEquals(8, transport.requests.size)

        assertEquals(first, catalogue.mirrors(forceRefresh = true))
        assertEquals(12, transport.requests.size)
    }

    @Test
    fun aCallerArrivingMidRefreshGetsTheStaleListWithoutWaiting() = runTest {
        val clock = FakeClock()
        val transport = SlumTransport(fixturePages())
        val catalogue = buildCatalogue(
            transport,
            clock = clock,
            refreshScope = CoroutineScope(coroutineContext + SupervisorJob()),
        )

        val first = catalogue.mirrors()
        clock.advance(SlumMirrorCatalogue.CACHE_TTL_MILLIS)

        // The first caller launches the background refresh; a second caller arriving while it
        // is in flight gets the same stale list at once and starts no second refresh.
        assertEquals(first, catalogue.mirrors())
        assertEquals(first, catalogue.mirrors())
        assertEquals(4, transport.requests.size)

        advanceUntilIdle()
        assertEquals(8, transport.requests.size)
        assertEquals(first, catalogue.mirrors())
        assertEquals(8, transport.requests.size)
    }

    @Test
    fun failedAutomaticFetchIsThrottledForThirtySecondsAndForceBypassesIt() = runTest {
        val clock = FakeClock()
        val pages = MirrorService.entries.associateWith { "" }
        val transport = SlumTransport(pages)
        val catalogue = buildCatalogue(transport, clock = clock)

        assertEquals(emptyList<SlumMirror>(), catalogue.mirrors())
        assertEquals(4, transport.requests.size)

        clock.advance(SlumMirrorCatalogue.FAILURE_THROTTLE_MILLIS - 1)
        assertEquals(emptyList<SlumMirror>(), catalogue.mirrors())
        assertEquals(4, transport.requests.size)

        clock.advance(2)
        assertEquals(emptyList<SlumMirror>(), catalogue.mirrors())
        assertEquals(8, transport.requests.size)

        assertEquals(emptyList<SlumMirror>(), catalogue.mirrors())
        assertEquals(8, transport.requests.size)

        assertEquals(emptyList<SlumMirror>(), catalogue.mirrors(forceRefresh = true))
        assertEquals(12, transport.requests.size)
    }

    @Test
    fun aColdPartialFailureRetriesOnlyTheFailedServiceAfterThirtySeconds() = runTest {
        val clock = FakeClock()
        val transport = SlumTransport(
            fixturePages(),
            failing = mutableSetOf(MirrorService.LIBGEN),
        )
        val catalogue = buildCatalogue(transport, clock = clock, refreshScope = CoroutineScope(coroutineContext + SupervisorJob()))

        val first = catalogue.mirrors()

        assertEquals(4, transport.requests.size)
        assertTrue(first.any { it.service == MirrorService.ANNAS })
        assertFalse(first.any { it.service == MirrorService.LIBGEN })

        clock.advance(SlumMirrorCatalogue.FAILURE_THROTTLE_MILLIS - 1)
        assertEquals(first, catalogue.mirrors())
        assertEquals(4, transport.requests.size)

        clock.advance(1)
        transport.failing.remove(MirrorService.LIBGEN)
        // The partial stale list is served at once; only LIBGEN is due, so only it refetches.
        val stale = catalogue.mirrors()
        assertFalse(stale.any { it.service == MirrorService.LIBGEN })
        assertEquals(4, transport.requests.size)

        advanceUntilIdle()
        assertEquals(5, transport.requests.size)
        assertEquals(2, transport.requestsFor(MirrorService.LIBGEN))
        assertEquals(1, transport.requestsFor(MirrorService.ANNAS))
        val retried = catalogue.mirrors()
        assertTrue(retried.any { it.service == MirrorService.LIBGEN })

        assertEquals(retried, catalogue.mirrors(forceRefresh = true))
        assertEquals(9, transport.requests.size)
        assertEquals(2, transport.requestsFor(MirrorService.ANNAS))
    }

    @Test
    fun oneServiceFailureKeepsThatServicesPreviousMirrors() = runTest {
        val clock = FakeClock()
        val transport = SlumTransport(fixturePages())
        val catalogue = buildCatalogue(transport, clock = clock, refreshScope = CoroutineScope(coroutineContext + SupervisorJob()))

        val first = catalogue.mirrors()
        clock.advance(SlumMirrorCatalogue.CACHE_TTL_MILLIS)
        transport.failing += MirrorService.LIBGEN

        // Served stale at once; the background refresh fails for LIBGEN and keeps its old list.
        val stale = catalogue.mirrors()
        assertEquals(first.map { it.host }, stale.map { it.host })
        assertEquals(1, transport.requestsFor(MirrorService.LIBGEN))

        advanceUntilIdle()
        assertEquals(2, transport.requestsFor(MirrorService.LIBGEN))

        val refreshed = catalogue.mirrors()
        assertEquals(first.map { it.host }, refreshed.map { it.host })
        assertTrue(refreshed.any { it.host == "libgen.bz" })
    }

    @Test
    fun coldStartRestoresPersistedListWhenSlumIsUnreachable() = runTest {
        val file = File(temporaryFolder.newFolder(), "slum_mirrors.txt")
        val first = buildCatalogue(
            transport = SlumTransport(fixturePages()),
            store = FileSlumMirrorStore(file),
        )
        val persisted = first.mirrors()
        assertEquals(19, persisted.size)

        val offlineTransport = SlumTransport(fixturePages(), failing = MirrorService.entries.toMutableSet())
        val restarted = buildCatalogue(
            transport = offlineTransport,
            store = FileSlumMirrorStore(file),
            clock = FakeClock(file.lastModified()),
        )

        // Saved within the TTL, so the cold process serves the persisted list without fetching.
        val restored = restarted.mirrors()

        assertEquals(persisted.map { it.host }, restored.map { it.host })
        assertTrue(restored.any { it.host == "libgen.li" })
        assertEquals(0, offlineTransport.requests.size)
    }

    @Test
    fun coldStartWithExpiredPersistedListServesItAtOnceAndRefreshesInBackground() = runTest {
        val file = File(temporaryFolder.newFolder(), "slum_mirrors.txt")
        val first = buildCatalogue(
            transport = SlumTransport(fixturePages()),
            store = FileSlumMirrorStore(file),
        )
        val persisted = first.mirrors()

        val savedAt = file.lastModified() - SlumMirrorCatalogue.CACHE_TTL_MILLIS - 5
        file.setLastModified(savedAt)
        val transport = SlumTransport(fixturePages())
        val restarted = buildCatalogue(
            transport = transport,
            store = FileSlumMirrorStore(file),
            clock = FakeClock(savedAt + SlumMirrorCatalogue.CACHE_TTL_MILLIS + 5),
            refreshScope = CoroutineScope(coroutineContext + SupervisorJob()),
        )

        val restored = restarted.mirrors()

        assertEquals(persisted.map { it.host }, restored.map { it.host })
        assertEquals(0, transport.requests.size)

        advanceUntilIdle()
        assertEquals(4, transport.requests.size)
        assertEquals(persisted.map { it.host }, restarted.mirrors().map { it.host })
    }

    @Test
    fun hostilePersistedMirrorsAreDroppedAndSafeOnesSurvive() = runTest {
        val file = File(temporaryFolder.newFolder(), "slum_mirrors.txt")
        val lines = listOf(
            persistedMirror("https://user:pass@annas-userinfo.example/", "annas-userinfo.example"),
            persistedMirror("https://annas-port.example:8443/", "annas-port.example"),
            persistedMirror("https://10.0.1.5/", "10.0.1.5"),
            persistedMirror("https://127.0.0.1/", "127.0.0.1"),
            persistedMirror("https://169.254.10.10/", "169.254.10.10"),
            persistedMirror("https://[::1]/", "::1"),
            persistedMirror("https://annas-safe.example/", "annas-safe.example"),
        )
        file.writeText(SlumMirrorCodec.encode(lines))
        val transport = SlumTransport(
            fixturePages(),
            failing = MirrorService.entries.toMutableSet(),
        )
        val catalogue = buildCatalogue(transport, store = FileSlumMirrorStore(file))

        val restored = catalogue.mirrors()

        assertEquals(listOf("annas-safe.example"), restored.map { it.host })
        assertEquals("https://annas-safe.example/", restored.single().url)
    }

    @Test
    fun corruptPersistedDataIsIgnoredInsteadOfCrashing() = runTest {
        val file = File(temporaryFolder.newFolder(), "slum_mirrors.txt")
        file.writeText("not a mirror\nannas\t\thttps://not-https\tbogus\tbogus\t\n")
        val transport = SlumTransport(
            fixturePages(),
            failing = MirrorService.entries.toMutableSet(),
        )
        val catalogue = buildCatalogue(transport, store = FileSlumMirrorStore(file))

        assertEquals(emptyList<SlumMirror>(), catalogue.mirrors())
    }

    @Test
    fun mirrorParsingAndDnsValidationRunOffCallerThread() = runTest {
        val callerThread = Thread.currentThread()
        val dnsThreads = java.util.Collections.synchronizedList(mutableListOf<Thread>())
        val validator = com.goldrift.librora.core.network.SourceUrlValidator(
            com.goldrift.librora.core.network.DnsResolver {
                dnsThreads += Thread.currentThread()
                listOf(java.net.InetAddress.getByName("93.184.216.34"))
            },
        )
        val transport = SlumTransport(fixturePages())
        val client = com.goldrift.librora.core.network.SourceHttpClient(
            validator = validator,
            transport = transport,
        )
        val catalogue = SlumMirrorCatalogue(
            client = client,
            parser = SlumMirrorParser(validator),
            store = MemorySlumMirrorStore(),
        )

        val mirrors = catalogue.mirrors()

        assertTrue(mirrors.isNotEmpty())
        assertTrue(dnsThreads.isNotEmpty())
        assertTrue("Mirror DNS validation ran on caller thread", dnsThreads.none { it === callerThread })
    }

    private fun persistedMirror(url: String, host: String) = SlumMirror(
        service = MirrorService.ANNAS,
        url = url,
        host = host,
        status = SlumStatus.UP,
        protection = Protection.NONE,
        httpStatus = 200,
        latencyMs = 100L,
    )
}
