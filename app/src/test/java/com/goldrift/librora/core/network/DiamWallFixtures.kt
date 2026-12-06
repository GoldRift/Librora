package com.goldrift.librora.core.network

internal fun diamWallFixture(name: String): String =
    DiamWallFixtures::class.java.getResourceAsStream("/fixtures/zlibrary/$name")
        ?.bufferedReader()
        ?.use { it.readText() }
        ?: error("Missing DiamWall fixture $name")

private object DiamWallFixtures
