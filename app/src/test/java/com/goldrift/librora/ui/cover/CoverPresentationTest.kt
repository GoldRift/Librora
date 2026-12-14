package com.goldrift.librora.ui.cover

import com.goldrift.librora.data.download.EmbeddedCover
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverPresentationTest {
    private val embedded = EmbeddedCover(byteArrayOf(1, 2, 3), "jpg", "image/jpeg")

    @Test
    fun httpsUrlWithoutEmbeddedUsesRemote() {
        assertEquals(
            CoverPresentation.Remote("https://example.com/covers/dune.jpg"),
            coverPresentation(
                coverUrl = "https://example.com/covers/dune.jpg",
                embeddedCover = null,
            ),
        )
    }

    @Test
    fun embeddedCoverWinsOverHttpUrl() {
        assertEquals(
            CoverPresentation.Embedded(embedded),
            coverPresentation(
                coverUrl = "http://example.com/covers/dune.jpg",
                embeddedCover = embedded,
            ),
        )
    }

    @Test
    fun embeddedCoverWinsOverMissingUrl() {
        assertEquals(
            CoverPresentation.Embedded(embedded),
            coverPresentation(coverUrl = null, embeddedCover = embedded),
        )
    }

    @Test
    fun nonHttpsAndMalformedUrlsFallBackToBadge() {
        assertEquals(
            CoverPresentation.Badge,
            coverPresentation(coverUrl = "http://example.com/covers/dune.jpg", embeddedCover = null),
        )
        assertEquals(CoverPresentation.Badge, coverPresentation(coverUrl = "", embeddedCover = null))
        assertEquals(CoverPresentation.Badge, coverPresentation(coverUrl = null, embeddedCover = null))
        assertEquals(CoverPresentation.Badge, coverPresentation(coverUrl = "not a url", embeddedCover = null))
        assertEquals(CoverPresentation.Badge, coverPresentation(coverUrl = "https://", embeddedCover = null))
        assertEquals(CoverPresentation.Badge, coverPresentation(coverUrl = "://x", embeddedCover = null))
    }

    @Test
    fun emptyEmbeddedBytesDoNotBlockRemoteHttps() {
        assertEquals(
            CoverPresentation.Remote("https://example.com/covers/dune.jpg"),
            coverPresentation(
                coverUrl = "https://example.com/covers/dune.jpg",
                embeddedCover = EmbeddedCover(byteArrayOf(), "jpg", "image/jpeg"),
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