package com.goldrift.librora.data.sources.abb

internal fun abbFixture(name: String): String =
    AbbFixtures::class.java.getResourceAsStream("/fixtures/abb/$name")
        ?.bufferedReader()
        ?.use { it.readText() }
        ?: error("Missing AudiobookBay fixture $name")

internal const val NOT_ABB_PAGE = "<html><head><title>Example Domain</title></head><body>hi</body></html>"

internal const val CLOUDFLARE_CHALLENGE =
    "<html><head><title>Just a moment...</title></head><body>checking</body></html>"

internal const val ABB_INFO_HASH = "6caa5c5a3e593c51d8a1ff836a5155b6302024e8"
internal const val ABB_SLUG = "lorhd-of-the-rings-complete-tolkien-works-jrr-tolkien"
internal const val ABB_CANONICAL_URL = "https://audiobookbay.lu/abss/$ABB_SLUG/"

internal const val ABB_LOTR_COVER =
    "https://external-content.duckduckgo.com/iu/?u=https%3A%2F%2Fi5.helikon.bg%2Fproducts" +
        "%2F0074%2F17%2F170074%2F170074_b.jpg%3Ft%3D1631785116&f=1&nofb=1&ipt=" +
        "6cf24f9f2355372730ebb28247f1dcf470f32d8fc9c0"

private object AbbFixtures
