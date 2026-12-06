package com.goldrift.librora.data.sources.zlibrary

internal fun diamWallFixture(name: String): String =
    DiamWallFixtures::class.java.getResourceAsStream("/fixtures/zlibrary/$name")
        ?.bufferedReader()
        ?.use { it.readText() }
        ?: error("Missing DiamWall fixture $name")

private object DiamWallFixtures
