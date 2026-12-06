package com.goldrift.librora.data.sources.mirror

import com.goldrift.librora.core.network.DnsResolver
import com.goldrift.librora.core.network.SourceUrlValidator
import java.net.InetAddress

internal fun fixture(name: String): String =
    SlumMirrorFixtures::class.java.getResourceAsStream("/fixtures/slum/$name")
        ?.bufferedReader()
        ?.use { it.readText() }
        ?: error("Missing fixture $name")

internal fun fixturePages(): Map<MirrorService, String> = mapOf(
    MirrorService.ANNAS to fixture("annas.html"),
    MirrorService.LIBGEN to fixture("libgen.html"),
    MirrorService.ZLIBRARY to fixture("zlibrary.html"),
    MirrorService.WELIB to fixture("other.html"),
)

internal fun testValidator(): SourceUrlValidator = SourceUrlValidator(
    DnsResolver { host ->
        when (host) {
            "private.example" -> listOf(address(10, 1, 2, 3))
            "loopback.example" -> listOf(address(127, 0, 0, 1))
            else -> listOf(address(93, 184, 216, 34))
        }
    },
)

private fun address(vararg octets: Int): InetAddress =
    InetAddress.getByAddress(octets.map { it.toByte() }.toByteArray())

private object SlumMirrorFixtures
