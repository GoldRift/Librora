package com.goldrift.librora.data.sources.zlibrary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiamWallChallengeParserTest {
    private val parser = DiamWallChallengeParser()

    @Test
    fun readsTheSeedAndComparisonIndexFromTheCapturedProofOfWorkPage() {
        val challenge = parser.parse(diamWallFixture("diamwall_503.html"))

        assertEquals(
            DiamWallChallenge(
                seed = "AD6778374B6B57852650BB5783467A6652CF4C94",
                comparisonByteIndex = 10,
            ),
            challenge,
        )
    }

    @Test
    fun rotationIsReadFromThePageNotAssumed() {
        val challenge = parser.parse(ROTATED_377_PAGE)

        assertEquals(
            DiamWallChallenge(
                seed = "B3C1D9E0A5F44B2C8D7E6F0A1B2C3D4E5F607182",
                comparisonByteIndex = 11,
            ),
            challenge,
        )
    }

    @Test
    fun refusesWhenThePageHasNoConfigArray() {
        assertNull(parser.parse(diamWallFixture("diamwall_v2.html")))
    }

    @Test
    fun refusesWhenThereIsNoSeed() {
        assertNull(parser.parse("<html><body>Access Denied</body></html>"))
    }

    @Test
    fun refusesWhenTheConfigArrayHoldsNoSeed() {
        assertNull(parser.parse(NON_HEX_SEED_PAGE))
    }

    private companion object {
        // Same obfuscation shape as the capture, 377 left rotations instead of 376, and the seed
        // stored at array position 1 rather than position 0.
        val ROTATED_377_PAGE = """
            <html><head><title>Checking your browser ...</title></head><body><script>
            const _0xaa11=["c_token=","B3C1D9E0A5F44B2C8D7E6F0A1B2C3D4E5F607182","array"];
            (function(_0x1a,_0x2b){const _0x3c=function(_0x4d){while(--_0x4d){_0x1a['push'](_0x1a['shift']());}};_0x3c(++_0x2b);}(_0xaa11,0x179));
            const _0x5e=function(_0x6f,_0x70){_0x6f=_0x6f-0x0;let _0x71=_0xaa11[_0x6f];return _0x71;};
            let v=_0x5e("0x2");
            let n1=parseInt('0x'+v[0x0]);
            </script></body></html>
        """.trimIndent()

        // The same rotated shape with the seed element swapped for a string that is not hex.
        val NON_HEX_SEED_PAGE = """
            <html><head><title>Checking your browser ...</title></head><body><script>
            const _0xaa11=["c_token=","not-a-seed","array"];
            (function(_0x1a,_0x2b){const _0x3c=function(_0x4d){while(--_0x4d){_0x1a['push'](_0x1a['shift']());}};_0x3c(++_0x2b);}(_0xaa11,0x179));
            const _0x5e=function(_0x6f,_0x70){_0x6f=_0x6f-0x0;let _0x71=_0xaa11[_0x6f];return _0x71;};
            let v=_0x5e("0x2");
            let n1=parseInt('0x'+v[0x0]);
            </script></body></html>
        """.trimIndent()
    }
}
