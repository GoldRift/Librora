package com.goldrift.librora.data.download

import com.goldrift.librora.core.model.AssetFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SafeDocumentNameTest {
    private val epub = "application/epub+zip"

    @Test
    fun aLibraryNameWithALowercaseExtensionIsKept() {
        val name = "Frank Herbert - Dune (1965) [8982350c].epub"

        assertEquals(name, SafeDocumentName.validate(name, epub))
    }

    @Test
    fun aNameThatCouldLeaveTheTreeIsRefused() {
        assertNull(SafeDocumentName.validate("../Dune.epub", epub))
        assertNull(SafeDocumentName.validate("books/Dune.epub", epub))
        assertNull(SafeDocumentName.validate("books\\Dune.epub", epub))
        assertNull(SafeDocumentName.validate("Dune\u0000.epub", epub))
    }

    @Test
    fun aBlankStemOrMissingExtensionIsRefused() {
        assertNull(SafeDocumentName.validate("   .epub", epub))
        assertNull(SafeDocumentName.validate("Dune", epub))
    }

    @Test
    fun anUppercaseExtensionIsRefusedSoTheFolderCannotSeeADifferentType() {
        assertNull(SafeDocumentName.validate("Dune.EPUB", epub))
    }

    @Test
    fun anExtensionThatDoesNotMatchTheMimeTypeIsRefused() {
        assertNull(SafeDocumentName.validate("Dune.epub", "audio/mp4"))
        assertNull(SafeDocumentName.validate("Dune.m4b", epub))
        assertNull(SafeDocumentName.validate("Dune.exe", "audio/mp4"))
    }

    @Test
    fun anAudiobookNamePassesWithTheMimeTypeOfItsFormat() {
        assertEquals(
            "Dune (1965) [8982350c].m4b",
            SafeDocumentName.validate(
                "Dune (1965) [8982350c].m4b",
                DownloadMimeTypes.of(AssetFormat.M4B),
            ),
        )
        assertNull(
            SafeDocumentName.validate(
                "Dune (1965) [8982350c].m4b",
                DownloadMimeTypes.of(AssetFormat.MP3),
            ),
        )
    }
}
