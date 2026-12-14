package com.goldrift.librora.data.download

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class EpubCoverExtractorTest {
    private val jpegBytes = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe0.toByte(), 10, 11, 12)
    private val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 20, 21)

    @Test
    fun epub3CoverImagePropertyWinsAndPercentEncodedHrefResolves() {
        val epub = epub(
            "META-INF/container.xml" to containerXml("OEBPS/content.opf"),
            "OEBPS/content.opf" to opf(
                manifestItems = """
                    <item id="chap1" href="chap1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="cover-img" href="images/my%20cover.jpg" media-type="image/jpeg" properties="cover-image"/>
                """.trimIndent(),
            ),
            "OEBPS/images/my cover.jpg" to jpegBytes,
            "OEBPS/chap1.xhtml" to "<html/>".toByteArray(),
        )

        val cover = extract(epub)

        assertNotNull(cover)
        assertArrayEquals(jpegBytes, cover!!.bytes)
        assertEquals("jpg", cover.extension)
        assertEquals("image/jpeg", cover.mimeType)
    }

    @Test
    fun epub2GuideCoverPageImageIsUsed() {
        val epub = epub(
            "META-INF/container.xml" to containerXml("OEBPS/content.opf"),
            "OEBPS/content.opf" to opf(
                manifestItems = """
                    <item id="chap1" href="text/chap1.xhtml" media-type="application/xhtml+xml"/>
                """.trimIndent(),
                guide = """<reference type="cover" title="Cover" href="text/cover.xhtml"/>""",
            ),
            "OEBPS/text/cover.xhtml" to
                """<html><body><img src="../images/front.png" alt="cover"/></body></html>""".toByteArray(),
            "OEBPS/images/front.png" to pngBytes,
        )

        val cover = extract(epub)

        assertNotNull(cover)
        assertArrayEquals(pngBytes, cover!!.bytes)
        assertEquals("png", cover.extension)
        assertEquals("image/png", cover.mimeType)
    }

    @Test
    fun manifestItemIdCoverIsUsedWhenNothingElseMarksTheCover() {
        val epub = epub(
            "META-INF/container.xml" to containerXml("OEBPS/content.opf"),
            "OEBPS/content.opf" to opf(
                manifestItems = """
                    <item id="chap1" href="chap1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="cover" href="cover.jpg" media-type="image/jpeg"/>
                """.trimIndent(),
            ),
            "OEBPS/cover.jpg" to jpegBytes,
        )

        val cover = extract(epub)

        assertNotNull(cover)
        assertArrayEquals(jpegBytes, cover!!.bytes)
    }

    @Test
    fun opfIsFoundByExtensionWhenContainerIsMissing() {
        val epub = epub(
            "OPS/book.opf" to opf(
                manifestItems = """<item id="cover-img" href="pic.jpg" media-type="image/jpeg" properties="cover-image"/>""",
            ),
            "OPS/pic.jpg" to jpegBytes,
        )

        val cover = extract(epub)

        assertNotNull(cover)
        assertArrayEquals(jpegBytes, cover!!.bytes)
    }

    @Test
    fun returnsNullWhenNoCoverIsMarked() {
        val epub = epub(
            "META-INF/container.xml" to containerXml("OEBPS/content.opf"),
            "OEBPS/content.opf" to opf(
                manifestItems = """
                    <item id="chap1" href="chap1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="fig1" href="images/diagram.jpg" media-type="image/jpeg"/>
                """.trimIndent(),
            ),
            "OEBPS/images/diagram.jpg" to jpegBytes,
        )

        assertNull(extract(epub))
    }

    @Test
    fun returnsNullForNonZipBytesAndMissingStream() {
        assertNull(extract("this is not an epub".toByteArray()))
        assertNull(EpubCoverExtractor.extract { null })
    }

    @Test
    fun returnsNullWhenTheCoverImageExceedsTheSizeCap() {
        val epub = epub(
            "META-INF/container.xml" to containerXml("OEBPS/content.opf"),
            "OEBPS/content.opf" to opf(
                manifestItems = """<item id="cover-img" href="big.jpg" media-type="image/jpeg" properties="cover-image"/>""",
            ),
            "OEBPS/big.jpg" to ByteArray(5 * 1024 * 1024 + 1),
        )

        assertNull(extract(epub))
    }

    private fun extract(bytes: ByteArray): EmbeddedCover? =
        EpubCoverExtractor.extract { ByteArrayInputStream(bytes) }

    private fun epub(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, body) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(body)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun containerXml(opfPath: String): ByteArray =
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
          <rootfiles>
            <rootfile full-path="$opfPath" media-type="application/oebps-package+xml"/>
          </rootfiles>
        </container>
        """.trimIndent().toByteArray()

    private fun opf(manifestItems: String, guide: String = ""): ByteArray {
        // The XML declaration is prepended after trimIndent: interpolated col-0 lines would
        // otherwise defeat dedent and leave spaces before <?xml, which parsers reject.
        val body = """
        <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
          <manifest>
        ${manifestItems.trimIndent()}
          </manifest>
          <guide>
        ${guide.trimIndent()}
          </guide>
        </package>
        """.trimIndent()
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n$body".toByteArray()
    }
}
