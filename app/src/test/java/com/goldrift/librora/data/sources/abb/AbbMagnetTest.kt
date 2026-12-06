package com.goldrift.librora.data.sources.abb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AbbMagnetTest {
    private val parser = AbbParser()

    @Test
    fun buildsTheMagnetWithALowercaseHashAndAnEncodedTitle() {
        val magnet = parser.buildMagnet(
            "0123456789ABCDEF0123456789ABCDEF01234567",
            """AC/DC "Live" + Ünïcødé & more""",
        )

        assertEquals(
            "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567" +
                "&dn=AC%2FDC%20%22Live%22%20%2B%20%C3%9Cn%C3%AFc%C3%B8d%C3%A9%20%26%20more",
            magnet,
        )
    }

    @Test
    fun rejectsAHashThatIsNotFortyHexCharacters() {
        assertNull(parser.buildMagnet("not-a-hash", "Test Book"))
        assertNull(parser.buildMagnet("0123456789abcdef0123456789abcdef0123456", "Test Book"))
        assertNull(parser.buildMagnet("0123456789abcdef0123456789abcdef0123456g", "Test Book"))
    }
}
