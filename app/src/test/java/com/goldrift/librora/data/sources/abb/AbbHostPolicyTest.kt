package com.goldrift.librora.data.sources.abb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AbbHostPolicyTest {
    @Test
    fun missingOrBlankBaseUsesTheDefaultHost() {
        for (configured in listOf(null, "", "   ")) {
            val valid = AbbHostPolicy.validateBaseUrl(configured) as AbbBaseUrlValidation.Valid

            assertEquals("audiobookbay.lu", valid.url.host)
            assertEquals("https", valid.url.scheme)
            assertEquals(443, valid.url.port)
        }
    }

    @Test
    fun defaultAndWwwBaseUrlsAreAccepted() {
        assertEquals(
            "audiobookbay.lu",
            (AbbHostPolicy.validateBaseUrl("https://audiobookbay.lu") as AbbBaseUrlValidation.Valid).url.host,
        )
        assertEquals(
            "www.audiobookbay.lu",
            (AbbHostPolicy.validateBaseUrl("https://www.audiobookbay.lu") as AbbBaseUrlValidation.Valid).url.host,
        )
    }

    @Test
    fun explicitStandardPortIsAccepted() {
        assertTrue(
            AbbHostPolicy.validateBaseUrl("https://audiobookbay.lu:443") is AbbBaseUrlValidation.Valid,
        )
    }

    @Test
    fun foreignAndLookalikeHostsAreRefused() {
        assertEquals(AbbBaseUrlRefusal.HOST_NOT_ALLOWED, refusal("https://audiobookbay.example"))
        assertEquals(
            AbbBaseUrlRefusal.HOST_NOT_ALLOWED,
            refusal("https://www.audiobookbay.lu.evil.example"),
        )
    }

    @Test
    fun cleartextBaseIsRefused() {
        assertEquals(AbbBaseUrlRefusal.NOT_HTTPS, refusal("http://audiobookbay.lu"))
    }

    @Test
    fun userInfoIsRefused() {
        assertEquals(
            AbbBaseUrlRefusal.USERINFO_PRESENT,
            refusal("https://user:pass@audiobookbay.lu"),
        )
    }

    @Test
    fun nonStandardPortIsRefused() {
        assertEquals(
            AbbBaseUrlRefusal.NON_STANDARD_PORT,
            refusal("https://audiobookbay.lu:8443"),
        )
    }

    @Test
    fun malformedBaseIsRefused() {
        assertEquals(AbbBaseUrlRefusal.MALFORMED_URL, refusal("not a url"))
    }

    private fun refusal(configured: String): AbbBaseUrlRefusal =
        (AbbHostPolicy.validateBaseUrl(configured) as AbbBaseUrlValidation.Refused).reason
}
