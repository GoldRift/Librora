package com.goldrift.librora.data.sources.libgen

internal fun libGenFixture(name: String): String =
    LibGenFixtures::class.java.getResourceAsStream("/fixtures/libgen/$name")
        ?.bufferedReader()
        ?.use { it.readText() }
        ?: error("Missing LibGen fixture $name")

private object LibGenFixtures
