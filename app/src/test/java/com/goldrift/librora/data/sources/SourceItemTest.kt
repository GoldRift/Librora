package com.goldrift.librora.data.sources

import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SourceItemTest {
    @Test
    fun md5HashBecomesTheCanonicalMd5ContentKey() {
        val item = sourceItem(
            hashType = HashType.MD5,
            hashValue = "D41D8CD98F00B204E9800998ECF8427E",
        )

        assertEquals("EBOOK:MD5:d41d8cd98f00b204e9800998ecf8427e", item.contentKey.value)
    }

    @Test
    fun btihHashBecomesTheCanonicalBtihContentKey() {
        val item = sourceItem(
            mediaType = MediaType.AUDIOBOOK,
            format = AssetFormat.M4B,
            hashType = HashType.BTIH,
            hashValue = "0123456789ABCDEF0123456789ABCDEF01234567",
        )

        assertEquals(
            "AUDIOBOOK:BTIH:0123456789abcdef0123456789abcdef01234567",
            item.contentKey.value,
        )
    }

    @Test
    fun absentHashBecomesTheProvisionalContentKeyForTheSource() {
        val item = sourceItem(
            sourceId = SourceId.ZLIBRARY,
            sourceRef = "zlib-123456",
            hashType = HashType.NONE,
            hashValue = null,
        )

        assertEquals("EBOOK:SOURCE:ZLIBRARY:zlib-123456", item.contentKey.value)
    }

    @Test
    fun invalidHashesAreRejectedInsteadOfInvented() {
        val invalidHashes = listOf(
            HashType.MD5 to null,
            HashType.MD5 to "d41d8cd98f00b204e9800998ecf8427",
            HashType.MD5 to "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz",
            HashType.BTIH to null,
            HashType.BTIH to "0123456789abcdef0123456789abcdef0123456",
            HashType.NONE to "d41d8cd98f00b204e9800998ecf8427e",
        )

        invalidHashes.forEach { (hashType, hashValue) ->
            assertThrows(
                "$hashType $hashValue",
                IllegalArgumentException::class.java,
            ) {
                sourceItem(hashType = hashType, hashValue = hashValue)
            }
        }
    }

    private fun sourceItem(
        sourceId: SourceId = SourceId.LIBGEN,
        sourceRef: String = "libgen-1",
        mediaType: MediaType = MediaType.EBOOK,
        format: AssetFormat = AssetFormat.EPUB,
        hashType: HashType,
        hashValue: String?,
    ): SourceItem = SourceItem(
        sourceId = sourceId,
        sourceRef = sourceRef,
        sourceUrl = "https://libgen.example/book/$sourceRef",
        title = "A Book",
        author = "An Author",
        description = "A description",
        coverUrl = "https://libgen.example/cover/$sourceRef.jpg",
        language = "en",
        year = 2024,
        publisher = "A Publisher",
        mediaType = mediaType,
        format = format,
        sizeBytes = 1024L,
        hashType = hashType,
        hashValue = hashValue,
    )
}
