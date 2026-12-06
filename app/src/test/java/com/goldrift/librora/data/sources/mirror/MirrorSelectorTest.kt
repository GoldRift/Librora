package com.goldrift.librora.data.sources.mirror

import com.goldrift.librora.core.model.SourceId
import org.junit.Assert.assertEquals
import org.junit.Test

class MirrorSelectorTest {
    private val selector = MirrorSelector()

    @Test
    fun defaultsKeepCatalogueOrderAndEveryMirrorEnabled() {
        val catalogue = listOf(
            mirror(MirrorService.ANNAS, "annas-one.example"),
            mirror(MirrorService.LIBGEN, "libgen-one.example"),
            mirror(MirrorService.ANNAS, "annas-two.example"),
        )

        val selection = selector.select(catalogue, MirrorPreferences())

        assertEquals(
            listOf("annas-one.example", "annas-two.example"),
            selection.forService(MirrorService.ANNAS).map { it.host },
        )
        assertEquals(
            listOf("libgen-one.example"),
            selection.forService(MirrorService.LIBGEN).map { it.host },
        )
    }

    @Test
    fun userOrderComesFirstAndUnlistedHostsKeepCatalogueOrder() {
        val catalogue = listOf(
            mirror(MirrorService.ANNAS, "annas-one.example"),
            mirror(MirrorService.ANNAS, "annas-two.example"),
            mirror(MirrorService.ANNAS, "annas-three.example"),
            mirror(MirrorService.LIBGEN, "libgen-one.example"),
            mirror(MirrorService.LIBGEN, "libgen-two.example"),
        )
        val preferences = MirrorPreferences(
            hostOrder = mapOf(
                MirrorService.ANNAS to listOf("annas-three.example", "annas-one.example"),
            ),
        )

        val selection = selector.select(catalogue, preferences)

        assertEquals(
            listOf("annas-three.example", "annas-one.example", "annas-two.example"),
            selection.forService(MirrorService.ANNAS).map { it.host },
        )
        assertEquals(
            listOf("libgen-one.example", "libgen-two.example"),
            selection.forService(MirrorService.LIBGEN).map { it.host },
        )
    }

    @Test
    fun disabledHostWinsOverTheUserOrder() {
        val catalogue = listOf(
            mirror(MirrorService.ANNAS, "annas-one.example"),
            mirror(MirrorService.ANNAS, "annas-two.example"),
        )
        val preferences = MirrorPreferences(
            hostOrder = mapOf(
                MirrorService.ANNAS to listOf("annas-two.example", "annas-one.example"),
            ),
            disabledHosts = mapOf(
                MirrorService.ANNAS to setOf("annas-two.example"),
            ),
        )

        val selection = selector.select(catalogue, preferences)

        assertEquals(
            listOf("annas-one.example"),
            selection.forService(MirrorService.ANNAS).map { it.host },
        )
    }

    @Test
    fun downMirrorsAreExcludedEvenWhenTheUserOrdersThem() {
        val catalogue = listOf(
            mirror(MirrorService.ANNAS, "annas-down.example", SlumStatus.DOWN),
            mirror(MirrorService.ANNAS, "annas-up.example"),
        )
        val preferences = MirrorPreferences(
            hostOrder = mapOf(
                MirrorService.ANNAS to listOf("annas-down.example", "annas-up.example"),
            ),
        )

        val selection = selector.select(catalogue, preferences)

        assertEquals(
            listOf("annas-up.example"),
            selection.forService(MirrorService.ANNAS).map { it.host },
        )
    }

    @Test
    fun unknownHostsInTheOrderAndDisabledSetAreIgnored() {
        val catalogue = listOf(
            mirror(MirrorService.ANNAS, "annas-one.example"),
            mirror(MirrorService.ANNAS, "annas-two.example"),
        )
        val preferences = MirrorPreferences(
            hostOrder = mapOf(
                MirrorService.ANNAS to listOf("ghost.example", "annas-two.example"),
            ),
            disabledHosts = mapOf(
                MirrorService.ANNAS to setOf("ghost.example"),
            ),
        )

        val selection = selector.select(catalogue, preferences)

        assertEquals(
            listOf("annas-two.example", "annas-one.example"),
            selection.forService(MirrorService.ANNAS).map { it.host },
        )
    }

    @Test
    fun lookupBySourceIdMapsToTheMatchingServiceAndAudiobookBayIsEmpty() {
        val catalogue = listOf(
            mirror(MirrorService.ANNAS, "annas-one.example"),
            mirror(MirrorService.LIBGEN, "libgen-one.example"),
            mirror(MirrorService.ZLIBRARY, "zlib-one.example"),
            mirror(MirrorService.WELIB, "welib-one.example"),
        )

        val selection = selector.select(catalogue, MirrorPreferences())

        assertEquals(
            listOf("annas-one.example"),
            selection.forSource(SourceId.ANNAS).map { it.host },
        )
        assertEquals(
            listOf("libgen-one.example"),
            selection.forSource(SourceId.LIBGEN).map { it.host },
        )
        assertEquals(
            listOf("zlib-one.example"),
            selection.forSource(SourceId.ZLIBRARY).map { it.host },
        )
        assertEquals(
            listOf("welib-one.example"),
            selection.forSource(SourceId.WELIB).map { it.host },
        )
        assertEquals(emptyList<SlumMirror>(), selection.forSource(SourceId.ABB))
    }

    private fun mirror(
        service: MirrorService,
        host: String,
        status: SlumStatus = SlumStatus.UP,
    ) = SlumMirror(
        service = service,
        url = "https://$host",
        host = host,
        status = status,
        protection = Protection.NONE,
        httpStatus = 200,
        latencyMs = 100L,
    )
}
