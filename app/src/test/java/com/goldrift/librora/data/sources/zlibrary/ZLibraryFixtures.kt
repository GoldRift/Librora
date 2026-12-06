package com.goldrift.librora.data.sources.zlibrary

internal fun zLibraryFixture(name: String): String =
    ZLibraryFixtures::class.java.getResourceAsStream("/fixtures/zlibrary/$name")
        ?.bufferedReader()
        ?.use { it.readText() }
        ?: error("Missing Z-Library fixture $name")

private object ZLibraryFixtures
