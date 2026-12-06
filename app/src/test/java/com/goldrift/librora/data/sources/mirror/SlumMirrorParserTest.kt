package com.goldrift.librora.data.sources.mirror

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SlumMirrorParserTest {
    private val parser = SlumMirrorParser(testValidator())

    @Test
    fun parsesAnnasMirrorsWithVendorHttpStatusAndLatency() {
        val mirrors = parser.parse(MirrorService.ANNAS, fixture("annas.html"))

        assertEquals(
            listOf(
                "annas-archive.gl",
                "annas-archive.pk",
                "annas-archive.gd",
                "software.annas-archive.gl",
                "yqrii5.org",
                "wbsg8v.xyz",
            ),
            mirrors.map { it.host },
        )
        assertEquals(
            listOf(
                SlumStatus.PROTECTED,
                SlumStatus.PROTECTED,
                SlumStatus.PROTECTED,
                SlumStatus.PROTECTED,
                SlumStatus.UP,
                SlumStatus.UP,
            ),
            mirrors.map { it.status },
        )
        assertEquals(
            listOf(
                Protection.DDOS_GUARD,
                Protection.DDOS_GUARD,
                Protection.DDOS_GUARD,
                Protection.DDOS_GUARD,
                Protection.NONE,
                Protection.NONE,
            ),
            mirrors.map { it.protection },
        )
        assertEquals(listOf(200, 200, 200, 200, 403, 403), mirrors.map { it.httpStatus })
        assertEquals(listOf(557L, 566L, 765L, 747L, 383L, 473L), mirrors.map { it.latencyMs })
        assertEquals("https://annas-archive.gl/", mirrors.first().url)
    }

    @Test
    fun parsesCurrentLibgenStatuses() {
        val mirrors = parser.parse(MirrorService.LIBGEN, fixture("libgen.html"))

        assertEquals(
            listOf("libgen.bz", "libgen.gl", "libgen.la", "libgen.vg", "libgen.li"),
            mirrors.map { it.host },
        )
        assertEquals(
            listOf(
                SlumStatus.UP,
                SlumStatus.PROTECTED,
                SlumStatus.PROTECTED,
                SlumStatus.UP,
                SlumStatus.UP,
            ),
            mirrors.map { it.status },
        )
        assertEquals(
            listOf(
                Protection.NONE,
                Protection.CLOUDFLARE,
                Protection.CLOUDFLARE,
                Protection.NONE,
                Protection.NONE,
            ),
            mirrors.map { it.protection },
        )
        assertEquals(listOf(200, 200, 200, 200, 200), mirrors.map { it.httpStatus })
        assertEquals(listOf(259L, 1393L, 438L, 1274L, 255L), mirrors.map { it.latencyMs })
    }

    @Test
    fun zlibraryWithoutVendorSpanIsUnknownNotADifficultyVendor() {
        val mirrors = parser.parse(MirrorService.ZLIBRARY, fixture("zlibrary.html"))

        assertEquals(
            listOf(
                "z-library.sk",
                "z-lib.sk",
                "1lib.sk",
                "z-lib.gl",
                "z-lib.gd",
                "go-to-library.sk",
                "library-access.sk",
            ),
            mirrors.map { it.host },
        )
        assertTrue(mirrors.all { it.status == SlumStatus.PROTECTED })
        assertEquals(
            listOf(
                Protection.UNKNOWN,
                Protection.UNKNOWN,
                Protection.UNKNOWN,
                Protection.CLOUDFLARE,
                Protection.CLOUDFLARE,
                Protection.UNKNOWN,
                Protection.CLOUDFLARE,
            ),
            mirrors.map { it.protection },
        )
        assertEquals(listOf(517, 517, 517, 503, 503, 517, 503), mirrors.map { it.httpStatus })
        assertEquals(listOf(220L, 194L, 179L, 912L, 541L, 148L, 602L), mirrors.map { it.latencyMs })
        assertEquals(Protection.UNKNOWN, mirrors.first { it.host == "z-library.sk" }.protection)
    }

    @Test
    fun otherPageKeepsOnlyTheWelibCard() {
        val mirrors = parser.parse(MirrorService.WELIB, fixture("other.html"))

        assertEquals(1, mirrors.size)
        val welib = mirrors.single()
        assertEquals("welib.org", welib.host)
        assertEquals("https://welib.org/", welib.url)
        assertEquals(SlumStatus.PROTECTED, welib.status)
        assertEquals(Protection.CLOUDFLARE, welib.protection)
        assertEquals(403, welib.httpStatus)
        assertEquals(173L, welib.latencyMs)
    }

    @Test
    fun hostileUrlsAreDroppedAndOnlyTheSafeMirrorRemains() {
        val mirrors = parser.parse(MirrorService.ANNAS, fixture("hostile.html"))

        assertEquals(1, mirrors.size)
        val safe = mirrors.single()
        assertEquals("annas-safe.example", safe.host)
        assertEquals(SlumStatus.PROTECTED, safe.status)
        assertEquals(Protection.DDOS_GUARD, safe.protection)
    }

    @Test
    fun badgeStatusWinsOverTheTimelineStatus() {
        val html = """
            <div class="card" id="annas.example">
              <a href="https://annas.example" class="card-title">annas.example</a>
              <span class="status-badge degraded">DEGRADED</span>
              <div class="timeline">
                <span data-status="UP" data-http-status="200" data-latency="111"></span>
                <span data-status="UP" data-http-status="204" data-latency="222"></span>
              </div>
            </div>
        """.trimIndent()

        val mirror = parser.parse(MirrorService.ANNAS, html).single()

        assertEquals(SlumStatus.DEGRADED, mirror.status)
        assertEquals(Protection.UNKNOWN, mirror.protection)
        assertEquals(204, mirror.httpStatus)
        assertEquals(222L, mirror.latencyMs)
    }

    @Test
    fun missingBadgeFallsBackToTheLastTimelineReading() {
        val html = """
            <div class="card" id="annas.example">
              <a href="https://annas.example" class="card-title">annas.example</a>
              <div class="timeline">
                <span data-status="UP" data-http-status="200" data-latency="111"></span>
                <span data-status="DEGRADED" data-http-status="503" data-latency="999"></span>
              </div>
            </div>
        """.trimIndent()

        val mirror = parser.parse(MirrorService.ANNAS, html).single()

        assertEquals(SlumStatus.DEGRADED, mirror.status)
        assertEquals(503, mirror.httpStatus)
        assertEquals(999L, mirror.latencyMs)
    }

    @Test
    fun emptyAndMalformedPagesProduceNoMirrors() {
        assertEquals(emptyList<SlumMirror>(), parser.parse(MirrorService.ANNAS, ""))
        assertEquals(emptyList<SlumMirror>(), parser.parse(MirrorService.ANNAS, "<div><p>broken"))
        assertEquals(
            emptyList<SlumMirror>(),
            parser.parse(
                MirrorService.ANNAS,
                """<div class="card" id="annas.example"><span>no link</span></div>""",
            ),
        )
    }
}
