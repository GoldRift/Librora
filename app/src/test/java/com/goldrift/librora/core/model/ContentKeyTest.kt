package com.goldrift.librora.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ContentKeyTest {
    @Test
    fun md5KeyUsesMediaTypeAndNormalizedHash() {
        val key = ContentKey.md5(MediaType.EBOOK, "D41D8CD98F00B204E9800998ECF8427E")

        assertEquals("EBOOK:MD5:d41d8cd98f00b204e9800998ecf8427e", key.value)
        val parsed = ContentKey.parse(key.value) as ContentKey.Md5
        assertEquals(MediaType.EBOOK, parsed.mediaType)
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", parsed.md5)
    }

    @Test
    fun btihKeyRoundTripsWithoutAFileId() {
        val infoHash = "0123456789abcdef0123456789abcdef01234567"
        val key = ContentKey.btih(MediaType.AUDIOBOOK, infoHash)

        assertEquals("AUDIOBOOK:BTIH:$infoHash", key.value)
        val parsed = ContentKey.parse(key.value) as ContentKey.Btih
        assertEquals(MediaType.AUDIOBOOK, parsed.mediaType)
        assertEquals(infoHash, parsed.infoHash)
        assertEquals(null, parsed.fileId)
    }

    @Test
    fun btihKeyRoundTripsWithASelectedFileId() {
        val infoHash = "0123456789abcdef0123456789abcdef01234567"
        val key = ContentKey.btih(MediaType.AUDIOBOOK, infoHash, "789")

        assertEquals("AUDIOBOOK:BTIH:$infoHash:789", key.value)
        val parsed = ContentKey.parse(key.value) as ContentKey.Btih
        assertEquals(MediaType.AUDIOBOOK, parsed.mediaType)
        assertEquals(infoHash, parsed.infoHash)
        assertEquals("789", parsed.fileId)
    }

    @Test
    fun provisionalKeyKeepsTheSourceReference() {
        val key = ContentKey.provisional(MediaType.EBOOK, SourceId.ZLIBRARY, "zlib-123456")

        assertEquals("EBOOK:SOURCE:ZLIBRARY:zlib-123456", key.value)
        val parsed = ContentKey.parse(key.value) as ContentKey.Provisional
        assertEquals(MediaType.EBOOK, parsed.mediaType)
        assertEquals(SourceId.ZLIBRARY, parsed.source)
        assertEquals("zlib-123456", parsed.sourceRef)
    }

    @Test
    fun provisionalKeyWithUnknownValidSourceRoundTrips() {
        val id = SourceId("com.example.fixture")
        val key = ContentKey.provisional(MediaType.EBOOK, id, "ref-1")

        assertEquals("EBOOK:SOURCE:com.example.fixture:ref-1", key.value)
        val parsed = ContentKey.parse("EBOOK:SOURCE:com.example.fixture:ref-1") as ContentKey.Provisional
        assertEquals(key, parsed)
        assertEquals(id, parsed.source)
    }

    @Test
    fun ebookAndAudiobookNeverShareAKeyForTheSameHash() {
        val md5 = "d41d8cd98f00b204e9800998ecf8427e"

        val ebook = ContentKey.md5(MediaType.EBOOK, md5)
        val audiobook = ContentKey.md5(MediaType.AUDIOBOOK, md5)

        assertNotEquals(ebook.value, audiobook.value)
        assertNotEquals(ebook, audiobook)
    }

    @Test
    fun malformedKeysAreRejectedInsteadOfRepaired() {
        val malformed = listOf(
            "",
            "EBOOK",
            "EBOOK:MD5",
            "EBOOK:MD5:d41d8cd98f00b204e9800998ecf8427",
            "EBOOK:MD5:d41d8cd98f00b204e9800998ecf8427e0",
            "EBOOK:MD5:zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz",
            "EBOOK:BTIH:0123456789abcdef0123456789abcde",
            "EBOOK:BTIH:0123456789abcdef0123456789abcdef012345678",
            "EBOOK:BTIH:0123456789abcdef0123456789abcdef01234567:",
            "EBOOK:BTIH:0123456789abcdef0123456789abcdef01234567:789:extra",
            "EBOOK:SOURCE:ZLIBRARY",
            "EBOOK:SOURCE:ZLIBRARY:",
            "BOOK:MD5:d41d8cd98f00b204e9800998ecf8427e",
            "EBOOK:SHA1:d41d8cd98f00b204e9800998ecf8427e",
            "ebook:MD5:d41d8cd98f00b204e9800998ecf8427e",
        )

        malformed.forEach { value ->
            assertThrows(value, IllegalArgumentException::class.java) {
                ContentKey.parse(value)
            }
        }
    }

    @Test
    fun blankHashesAndReferencesAreRejectedWhenBuilding() {
        assertThrows(IllegalArgumentException::class.java) {
            ContentKey.md5(MediaType.EBOOK, " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ContentKey.btih(MediaType.AUDIOBOOK, "")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ContentKey.btih(MediaType.AUDIOBOOK, "0123456789abcdef0123456789abcdef01234567", " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ContentKey.provisional(MediaType.EBOOK, SourceId.ANNAS, " ")
        }
    }

    @Test
    fun hashFragmentIsTheCanonicalHashOrProvisionalReference() {
        val infoHash = "0123456789abcdef0123456789abcdef01234567"

        assertEquals("d41d8cd9", ContentKey.md5(MediaType.EBOOK, "d41d8cd98f00b204e9800998ecf8427e").hashFragment())
        assertEquals("01234567", ContentKey.btih(MediaType.AUDIOBOOK, infoHash, "789").hashFragment())
        assertEquals("zlib-123", ContentKey.provisional(MediaType.EBOOK, SourceId.ZLIBRARY, "zlib-123456").hashFragment())
    }
}
