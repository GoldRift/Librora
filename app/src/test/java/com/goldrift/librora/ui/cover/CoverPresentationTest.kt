package com.goldrift.librora.ui.cover

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverPresentationTest {
    @Test
    fun httpsUrlWithoutStoredUsesRemote() {
        assertEquals(
            CoverPresentation.Remote("https://example.com/covers/dune.jpg"),
            coverPresentation(
                coverUrl = "https://example.com/covers/dune.jpg",
                storedUri = null,
            ),
        )
    }

    @Test
    fun storedUriWinsOverHttpUrl() {
        assertEquals(
            CoverPresentation.Stored("content://com.example/covers/dune.jpg"),
            coverPresentation(
                coverUrl = "http://example.com/covers/dune.jpg",
                storedUri = "content://com.example/covers/dune.jpg",
            ),
        )
    }

    @Test
    fun storedUriWinsOverMissingUrl() {
        assertEquals(
            CoverPresentation.Stored("content://com.example/covers/dune.jpg"),
            coverPresentation(
                coverUrl = null,
                storedUri = "content://com.example/covers/dune.jpg",
            ),
        )
    }

    @Test
    fun nonHttpsAndMalformedUrlsFallBackToBadge() {
        assertEquals(
            CoverPresentation.Badge,
            coverPresentation(coverUrl = "http://example.com/covers/dune.jpg", storedUri = null),
        )
        assertEquals(CoverPresentation.Badge, coverPresentation(coverUrl = "", storedUri = null))
        assertEquals(CoverPresentation.Badge, coverPresentation(coverUrl = null, storedUri = null))
        assertEquals(CoverPresentation.Badge, coverPresentation(coverUrl = "not a url", storedUri = null))
        assertEquals(CoverPresentation.Badge, coverPresentation(coverUrl = "https://", storedUri = null))
        assertEquals(CoverPresentation.Badge, coverPresentation(coverUrl = "://x", storedUri = null))
    }

    @Test
    fun blankStoredUriDoesNotBlockRemoteHttps() {
        assertEquals(
            CoverPresentation.Remote("https://example.com/covers/dune.jpg"),
            coverPresentation(
                coverUrl = "https://example.com/covers/dune.jpg",
                storedUri = "  ",
            ),
        )
    }

    @Test
    fun grayscaleOnlyInEinkWithSettingOn() {
        assertTrue(coverGrayscale(einkEnabled = true, einkGrayscaleCovers = true))
        assertFalse(coverGrayscale(einkEnabled = true, einkGrayscaleCovers = false))
        assertFalse(coverGrayscale(einkEnabled = false, einkGrayscaleCovers = true))
        assertFalse(coverGrayscale(einkEnabled = false, einkGrayscaleCovers = false))
    }
}
