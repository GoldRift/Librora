package com.goldrift.librora.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun keepsTheSourceNameForADownloadAndForcesTheFormatExtension() {
        val name = LibraryFilename.forDownload(
            sourceName = "Dune (1965) retail.epub",
            author = "Frank Herbert",
            title = "Dune",
            year = 1965,
            extension = "m4b",
        )

        assertEquals("Dune (1965) retail.m4b", name)
    }

    @Test
    fun aDownloadSourceNameLosesItsFolderAndIllegalCharacters() {
        val name = LibraryFilename.forDownload(
            sourceName = "Frank Herbert/Dune: Part..One.epub",
            author = null,
            title = "",
            year = null,
            extension = "epub",
        )

        assertEquals("Dune_ Part.One.epub", name)
    }

    @Test
    fun aDownloadWithNoUsableSourceNameFallsBackToAuthorTitleYear() {
        val name = LibraryFilename.forDownload(
            sourceName = "  ",
            author = "Ursula K Le Guin",
            title = "The Left Hand of Darkness",
            year = 1969,
            extension = "epub",
        )

        assertEquals("Ursula K Le Guin - The Left Hand of Darkness (1969).epub", name)
    }

    @Test
    fun aDownloadNameCollisionGetsANumericSuffixBeforeTheExtension() {
        val taken = setOf("Dune.m4b", "Dune (2).m4b")

        val name = LibraryFilename.forDownload(
            sourceName = "Dune.m4b",
            author = "Frank Herbert",
            title = "Dune",
            year = 1965,
            extension = "m4b",
        ) { it in taken }

        assertEquals("Dune (3).m4b", name)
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
    fun parsesLibroraForm() {
        val parsed = LibraryFilename.parse("Frank Herbert - Dune (1965) [01234567].epub")

        assertNotNull(parsed)
        assertEquals("Frank Herbert", parsed?.author)
        assertEquals("Dune", parsed?.title)
        assertEquals(1965, parsed?.year)
        assertEquals("01234567", parsed?.hashFragment)
        assertEquals("epub", parsed?.extension)
    }

    @Test
    fun parsesLibroraFormWithCollisionCounter() {
        val parsed = LibraryFilename.parse("Frank Herbert - Dune (1965) [01234567] (2).epub")

        assertNotNull(parsed)
        assertEquals("Frank Herbert", parsed?.author)
        assertEquals("Dune", parsed?.title)
        assertEquals(1965, parsed?.year)
        assertEquals("01234567", parsed?.hashFragment)
        assertEquals("epub", parsed?.extension)
    }

    @Test
    fun parsesPlainNameWithWholeStemAsTitle() {
        val plain = LibraryFilename.parse("Dune.epub")
        val spaced = LibraryFilename.parse("My Book.epub")

        assertNotNull(plain)
        assertNull(plain?.author)
        assertEquals("Dune", plain?.title)
        assertNull(plain?.year)
        assertNull(plain?.hashFragment)
        assertEquals("epub", plain?.extension)
        assertNotNull(spaced)
        assertNull(spaced?.author)
        assertEquals("My Book", spaced?.title)
        assertNull(spaced?.year)
        assertNull(spaced?.hashFragment)
    }

    @Test
    fun parsesYearWithoutHashAndAuthorWithoutYearOrHash() {
        val withYear = LibraryFilename.parse("Dune (1965).epub")
        val withAuthor = LibraryFilename.parse("Frank Herbert - Dune.epub")

        assertNotNull(withYear)
        assertNull(withYear?.author)
        assertEquals("Dune", withYear?.title)
        assertEquals(1965, withYear?.year)
        assertNull(withYear?.hashFragment)
        assertNotNull(withAuthor)
        assertEquals("Frank Herbert", withAuthor?.author)
        assertEquals("Dune", withAuthor?.title)
        assertNull(withAuthor?.year)
        assertNull(withAuthor?.hashFragment)
    }

    @Test
    fun parseReturnsNullForMissingExtensionOrBlankTitle() {
        assertNull(LibraryFilename.parse(".epub"))
        assertNull(LibraryFilename.parse("Dune"))
        assertNull(LibraryFilename.parse("Dune."))
        assertNull(LibraryFilename.parse("   .epub"))
        assertNull(LibraryFilename.parse(" [abc12345].epub"))
        assertNull(LibraryFilename.parse("Author - (1965) [abc12345].epub"))
    }

    @Test
    fun parseRoundTripsCreateOutput() {
        val name = LibraryFilename.create("Frank Herbert", "Dune", 1965, "epub", md5)
        val parsed = LibraryFilename.parse(name)

        assertEquals("Frank Herbert - Dune (1965) [01234567].epub", name)
        assertNotNull(parsed)
        assertEquals("Frank Herbert", parsed?.author)
        assertEquals("Dune", parsed?.title)
        assertEquals(1965, parsed?.year)
        assertEquals("01234567", parsed?.hashFragment)
        assertEquals("epub", parsed?.extension)
    }

    @Test
    fun parseLowercasesUppercaseExtension() {
        val parsed = LibraryFilename.parse("Dune.EPUB")

        assertNotNull(parsed)
        assertEquals("Dune", parsed?.title)
        assertEquals("epub", parsed?.extension)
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
