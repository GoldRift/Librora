package com.goldrift.librora.core.security

import org.junit.Assert.assertEquals
import org.junit.Test

class RedactorTest {
    @Test
    fun presignedRequestdlUrlMasksEveryQueryValue() {
        assertEquals(
            "https://store-4f2.torbox.app/9b1c/requestdl?token=[redacted]&expires=[redacted]&file=[redacted]",
            Redactor.redactUrl(
                "https://store-4f2.torbox.app/9b1c/requestdl?token=tbx_SECRET123&expires=1760000000&file=book.m4b",
            ),
        )
    }

    @Test
    fun requestdlUrlMasksValuesEvenWithoutATokenNamedParameter() {
        assertEquals(
            "https://store.torbox.app/x/requestdl?foo=[redacted]&baz=[redacted]",
            Redactor.redactUrl("https://store.torbox.app/x/requestdl?foo=bar&baz=qux"),
        )
    }

    @Test
    fun apiKeyQueryParameterIsMaskedAndHarmlessParametersSurvive() {
        assertEquals(
            "https://api.example.com/v1/search?q=dune&api_key=[redacted]&page=2",
            Redactor.redactUrl("https://api.example.com/v1/search?q=dune&api_key=abc123&page=2"),
        )
    }

    @Test
    fun userinfoCredentialsAreMasked() {
        assertEquals(
            "https://[redacted]@books.example.com/catalog?sort=title",
            Redactor.redactUrl("https://reader:s3cr3t@books.example.com/catalog?sort=title"),
        )
    }

    @Test
    fun protocolRelativeUrlUserinfoIsMasked() {
        assertEquals(
            "//[redacted]@books.example.com/catalog",
            Redactor.redactUrl("//reader:s3cr3t@books.example.com/catalog"),
        )
    }

    @Test
    fun harmlessUrlIsUnchanged() {
        val url = "https://books.example.com/catalog/dune?page=2&sort=title#reviews"
        assertEquals(url, Redactor.redactUrl(url))
    }

    @Test
    fun sensitiveQueryNamesAreMatchedCaseInsensitively() {
        assertEquals(
            "https://api.example.com/v1?Access_Token=[redacted]&Secret=[redacted]",
            Redactor.redactUrl("https://api.example.com/v1?Access_Token=abc&Secret=xyz"),
        )
    }

    @Test
    fun sensitiveHeadersAreMaskedAndOthersSurvive() {
        val headers = linkedMapOf(
            "Authorization" to "Bearer eyJhbGciOiJIUzI1NiJ9.payload.signature",
            "Proxy-Authorization" to "Basic dXNlcjpwYXNz",
            "Cookie" to "session=abc123; theme=dark",
            "Set-Cookie" to "session=abc123; HttpOnly",
            "X-Api-Key" to "tbx_live_123",
            "Accept" to "application/json",
        )

        val redacted = Redactor.redactHeaders(headers)

        assertEquals("[redacted]", redacted["Authorization"])
        assertEquals("[redacted]", redacted["Proxy-Authorization"])
        assertEquals("[redacted]", redacted["Cookie"])
        assertEquals("[redacted]", redacted["Set-Cookie"])
        assertEquals("[redacted]", redacted["X-Api-Key"])
        assertEquals("application/json", redacted["Accept"])
    }

    @Test
    fun textRedactionMasksBearerTokensAndEmbeddedUrlSecrets() {
        val message =
            "GET failed: Authorization: Bearer sk_live_51H8s2Kq9; retry " +
                "https://api.example.com/v1/file?token=abc123&name=dune"

        assertEquals(
            "GET failed: Authorization: Bearer [redacted]; retry " +
                "https://api.example.com/v1/file?token=[redacted]&name=dune",
            Redactor.redactText(message),
        )
    }

    @Test
    fun masksDiamWallCookiesInAFreeTextMessage() {
        val message =
            "DiamWall replay failed: Cookie: c_token=AD6778374B6B57852650BB5783467A6652CF4C9497965; c_time=3"

        assertEquals(
            "DiamWall replay failed: Cookie: c_token=[redacted]; c_time=[redacted]",
            Redactor.redactText(message),
        )
    }

    @Test
    fun masksDiamWallCookiesInAUrlQuery() {
        assertEquals(
            "https://z-lib.gd/book/123?c_token=[redacted]&c_time=[redacted]&page=2",
            Redactor.redactUrl(
                "https://z-lib.gd/book/123?c_token=AD6778374B6B57852650BB5783467A6652CF4C9497965&c_time=3&page=2",
            ),
        )
    }

    @Test
    fun harmlessParametersThatMerelyContainTimeSurvive() {
        val url = "https://z-lib.gd/book/123?time=3&runtime=9"

        assertEquals(url, Redactor.redactUrl(url))
    }

    @Test
    fun caseInsensitiveDiamWallCookieNamesAreMaskedInText() {
        assertEquals(
            "Cookie: C_TOKEN=[redacted]; C_Time=[redacted]",
            Redactor.redactText("Cookie: C_TOKEN=AD6778374B6B57852650BB5783467A6652CF4C9497965; C_Time=3"),
        )
    }

    @Test
    fun textRedactionLeavesHarmlessTextIntact() {
        assertEquals("connection timed out after 30 seconds", Redactor.redactText("connection timed out after 30 seconds"))
    }
}
