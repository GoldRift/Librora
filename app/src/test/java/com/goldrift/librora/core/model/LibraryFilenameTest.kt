package com.goldrift.librora.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryFilenameTest {
    private val md5 = "0123456789abcdef0123456789abcdef"

    @Test
    fun buildsAuthorTitleYearHashAndExtension() {
        val name = LibraryFilename.create(
            author = "Frank Herbert",
            title = "Dune",
            year = 1965,
            extension = "epub",
            hash = md5,
        )

        assertEquals("Frank Herbert - Dune (1965) [01234567].epub", name)
    }

    @Test
    fun omitsTheYearWhenItIsUnknown() {
        val name = LibraryFilename.create(
            author = "Frank Herbert",
            title = "Dune",
            year = null,
            extension = ".EPUB",
            hash = md5,
        )

        assertEquals("Frank Herbert - Dune [01234567].epub", name)
    }

    @Test
    fun sanitizesIllegalCharactersInEveryComponent() {
        val name = LibraryFilename.create(
            author = "AC/DC",
            title = "Live: Back\\In?",
            year = 1991,
            extension = "mp3",
            hash = md5,
        )

        assertEquals("AC_DC - Live_ Back_In_ (1991) [01234567].mp3", name)
    }

    @Test
    fun capsTheWholeNameAt180CharactersAndKeepsTheHashSuffix() {
        val name = LibraryFilename.create(
            author = "A".repeat(100),
            title = "B".repeat(200),
            year = 2024,
            extension = "epub",
            hash = md5,
        )

        assertTrue(name.length <= 180)
        assertTrue(name.endsWith(" [01234567].epub"))
    }

    @Test
    fun appendsANumericSuffixOnCollision() {
        val taken = mutableSetOf<String>()
        val first = LibraryFilename.create("Frank Herbert", "Dune", 1965, "epub", md5) { it in taken }
        taken += first

        val second = LibraryFilename.create("Frank Herbert", "Dune", 1965, "epub", md5) { it in taken }
        taken += second

        val third = LibraryFilename.create("Frank Herbert", "Dune", 1965, "epub", md5) { it in taken }

        assertEquals("Frank Herbert - Dune (1965) [01234567].epub", first)
        assertEquals("Frank Herbert - Dune (1965) [01234567] (2).epub", second)
        assertEquals("Frank Herbert - Dune (1965) [01234567] (3).epub", third)
    }

    @Test
    fun collisionSuffixStaysWithinTheLengthCap() {
        val longTitle = "B".repeat(200)
        val taken = mutableSetOf(
            LibraryFilename.create("A".repeat(100), longTitle, 2024, "epub", md5),
        )

        val name = LibraryFilename.create("A".repeat(100), longTitle, 2024, "epub", md5) { it in taken }

        assertTrue(name.length <= 180)
        assertTrue(name.endsWith(" [01234567] (2).epub"))
    }

    @Test
    fun usesOnlyTheFirstEightCharactersOfAProvisionalReference() {
        val name = LibraryFilename.create(
            author = "Ursula K. Le Guin",
            title = "A Wizard of Earthsea",
            year = 1968,
            extension = "epub",
            hash = "zlib-123456",
        )

        assertEquals("Ursula K. Le Guin - A Wizard of Earthsea (1968) [zlib-123].epub", name)
    }

    @Test
    fun recognisesTheHashSuffixItAlwaysAppends() {
        val name = LibraryFilename.create(
            author = "Frank Herbert",
            title = "Dune",
            year = 1965,
            extension = "epub",
            hash = md5,
        )
        val provisional = LibraryFilename.create(
            author = null,
            title = "Dune",
            year = null,
            extension = "m4b",
            hash = "zlib-123456",
        )

        assertTrue(LibraryFilename.carriesHashSuffix(name))
        assertTrue(LibraryFilename.carriesHashSuffix(provisional))
        assertTrue(
            LibraryFilename.carriesHashSuffix("Frank Herbert - Dune (1965) [01234567] (2).epub"),
        )
        assertFalse(LibraryFilename.carriesHashSuffix("Frank Herbert - Dune (1965).epub"))
        assertFalse(
            LibraryFilename.carriesHashSuffix("Dune [01234567] the novel.epub"),
        )
        assertFalse(LibraryFilename.carriesHashSuffix("Frank Herbert - Dune (1965) [012345678].epub"))
        assertFalse(LibraryFilename.carriesHashSuffix("Dune"))
    }

    @Test
    fun rejectsABlankHashAndAnUnsafeExtension() {
        assertThrows(IllegalArgumentException::class.java) {
            LibraryFilename.create("Frank Herbert", "Dune", 1965, "epub", " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            LibraryFilename.create("Frank Herbert", "Dune", 1965, "e/pub", md5)
        }
    }
}
