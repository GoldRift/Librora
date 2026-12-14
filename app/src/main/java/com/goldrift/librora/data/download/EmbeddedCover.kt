package com.goldrift.librora.data.download

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.goldrift.librora.core.model.AssetFormat
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Document
import org.w3c.dom.Element

/** One cover image lifted out of a book file. The caller owns [bytes]. */
data class EmbeddedCover(
    val bytes: ByteArray,
    val extension: String,
    val mimeType: String,
) {
    override fun equals(other: Any?): Boolean =
        other is EmbeddedCover &&
            bytes.contentEquals(other.bytes) &&
            extension == other.extension &&
            mimeType == other.mimeType

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + extension.hashCode()
        result = 31 * result + mimeType.hashCode()
        return result
    }
}

/** Lifts the cover a file carries itself: the EPUB cover image, or an audio file's embedded picture. */
interface EmbeddedCoverExtractor {
    suspend fun extract(uri: String, format: AssetFormat): EmbeddedCover?
}

class AndroidEmbeddedCoverExtractor(
    private val context: Context,
) : EmbeddedCoverExtractor {
    override suspend fun extract(uri: String, format: AssetFormat): EmbeddedCover? =
        withContext(Dispatchers.IO) {
            try {
                when (format) {
                    AssetFormat.EPUB -> EpubCoverExtractor.extract {
                        context.contentResolver.openInputStream(Uri.parse(uri))
                    }

                    AssetFormat.PDF -> null

                    else -> audioCover(uri)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                null
            }
        }

    private fun audioCover(uri: String): EmbeddedCover? {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, Uri.parse(uri))
            val bytes = retriever.embeddedPicture ?: return null
            if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES) return null
            val (extension, mimeType) = sniffImageExtension(bytes) ?: ("jpg" to "image/jpeg")
            return EmbeddedCover(bytes, extension, mimeType)
        } finally {
            retriever.release()
        }
    }

    private companion object {
        // Keeps an embedded picture bounded; an oversize one is skipped, never truncated.
        const val MAX_IMAGE_BYTES = 5 * 1024 * 1024
    }
}

/**
 * Finds an EPUB's cover image in the OPF manifest, in order: the EPUB 3 `cover-image`
 * property, an image item whose id is `cover`, the EPUB 2 guide cover (an image, or the
 * first image on the cover page), then any image item whose file name contains `cover`.
 * Any failure — not a zip, no container, no marked cover — yields null so the caller
 * keeps its badge fallback.
 */
object EpubCoverExtractor {
    private const val MAX_IMAGE_BYTES = 5 * 1024 * 1024
    private const val MAX_XML_BYTES = 8 * 1024 * 1024
    private const val MAX_ENTRIES = 100_000
    private val IMG_SRC = Regex("""<img\b[^>]*\bsrc\s*=\s*(?:"([^"]+)"|'([^']+)')""", RegexOption.IGNORE_CASE)

    fun extract(openStream: () -> InputStream?): EmbeddedCover? {
        try {
            val container = readEntryText(openStream, listOf(CONTAINER_PATH), ignoreCase = true)
            val opfPath = container?.let { rootFilePath(parseXml(it)) } ?: firstOpfPath(openStream)
                ?: return null
            val opf = readEntryText(openStream, listOf(opfPath))?.let { parseXml(it) } ?: return null

            val items = manifestItems(opf)
            val (direct, guideHref) = coverCandidates(items, opf)
            for (href in direct) {
                imageCover(openStream, resolveHref(opfPath, href))?.let { return it }
            }
            if (guideHref != null) {
                imageCover(openStream, resolveHref(opfPath, guideHref))?.let { return it }
                guidePageImage(openStream, opfPath, guideHref)?.let { return it }
            }
            return null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            return null
        }
    }

    private const val CONTAINER_PATH = "META-INF/container.xml"

    private data class ManifestItem(
        val id: String,
        val href: String,
        val mediaType: String,
        val properties: Set<String>,
    )

    private fun coverCandidates(
        items: List<ManifestItem>,
        opf: Document,
    ): Pair<List<String>, String?> {
        val direct = mutableListOf<String>()
        fun offer(href: String?) {
            if (!href.isNullOrBlank() && href !in direct) direct += href
        }
        items.firstOrNull { "cover-image" in it.properties }?.let { offer(it.href) }
        items.firstOrNull { it.id.equals("cover", ignoreCase = true) && it.mediaType.startsWith("image/") }
            ?.let { offer(it.href) }
        items.firstOrNull {
            it.mediaType.startsWith("image/") &&
                it.href.substringAfterLast('/').contains("cover", ignoreCase = true)
        }?.let { offer(it.href) }
        return direct to guideCoverHref(opf)
    }

    private fun imageCover(openStream: () -> InputStream?, candidatePaths: List<String>): EmbeddedCover? {
        for (candidate in candidatePaths) {
            val bytes = readEntry(openStream, listOf(candidate), MAX_IMAGE_BYTES.toLong()) ?: continue
            val (extension, mimeType) = extensionForPath(candidate, bytes) ?: continue
            return EmbeddedCover(bytes, extension, mimeType)
        }
        return null
    }

    /** EPUB 2 cover page: the guide href names an XHTML page whose first image is the cover. */
    private fun guidePageImage(
        openStream: () -> InputStream?,
        opfPath: String,
        pageHref: String,
    ): EmbeddedCover? {
        for (pagePath in resolveHref(opfPath, pageHref)) {
            val page = readEntryText(openStream, listOf(pagePath)) ?: continue
            val match = IMG_SRC.find(page) ?: continue
            val src = (match.groupValues[1].ifBlank { match.groupValues[2] }).substringBefore('#')
            if (src.isBlank()) continue
            val pageDir = pagePath.substringBeforeLast('/', "")
            val joined = if (pageDir.isEmpty()) src else "$pageDir/$src"
            for (imagePath in listOf(normalizePath(joined), normalizePath(percentDecode(joined)))) {
                val bytes = readEntry(openStream, listOf(imagePath), MAX_IMAGE_BYTES.toLong()) ?: continue
                val (extension, mimeType) = extensionForPath(imagePath, bytes) ?: continue
                return EmbeddedCover(bytes, extension, mimeType)
            }
        }
        return null
    }

    // Null when neither the entry name nor the bytes say this is an image (a cover page, say).
    private fun extensionForPath(path: String, bytes: ByteArray): Pair<String, String>? {
        val extension = path.substringAfterLast('.', "").lowercase()
        val byExtension = when (extension) {
            "jpg", "jpeg" -> "jpg" to "image/jpeg"
            "png" -> "png" to "image/png"
            "webp" -> "webp" to "image/webp"
            "gif" -> "gif" to "image/gif"
            else -> null
        }
        return byExtension ?: sniffImageExtension(bytes)
    }

    private fun readEntryText(
        openStream: () -> InputStream?,
        candidates: List<String>,
        ignoreCase: Boolean = false,
    ): String? {
        val bytes = readEntry(openStream, candidates, MAX_XML_BYTES.toLong(), ignoreCase) ?: return null
        return bytes.toString(Charsets.UTF_8)
    }

    private fun readEntry(
        openStream: () -> InputStream?,
        candidates: List<String>,
        maxBytes: Long,
        ignoreCase: Boolean = false,
    ): ByteArray? {
        val stream = try {
            openStream()
        } catch (failure: Exception) {
            null
        } ?: return null
        ZipInputStream(stream).use { zip ->
            var scanned = 0
            var entry = zip.nextEntry
            while (entry != null && scanned++ <= MAX_ENTRIES) {
                val matches = if (ignoreCase) {
                    candidates.any { it.equals(entry.name, ignoreCase = true) }
                } else {
                    entry.name in candidates
                }
                if (matches) return readCapped(zip, maxBytes)
                entry = zip.nextEntry
            }
            return null
        }
    }

    private fun firstOpfPath(openStream: () -> InputStream?): String? {
        val stream = try {
            openStream()
        } catch (failure: Exception) {
            null
        } ?: return null
        ZipInputStream(stream).use { zip ->
            var scanned = 0
            var entry = zip.nextEntry
            while (entry != null && scanned++ <= MAX_ENTRIES) {
                if (entry.name.endsWith(".opf", ignoreCase = true)) return entry.name
                entry = zip.nextEntry
            }
            return null
        }
    }

    private fun readCapped(stream: InputStream, maxBytes: Long): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0L
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun parseXml(xml: String): Document? = try {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.isXIncludeAware = false
        factory.isExpandEntityReferences = false
        // The file is the user's own book, but a hostile EPUB must not turn the parser into a
        // network client; each hardening knob is best-effort because parsers differ.
        for (feature in listOf(
            "http://xml.org/sax/features/external-general-entities",
            "http://xml.org/sax/features/external-parameter-entities",
            "http://apache.org/xml/features/nonvalidating/load-external-dtd",
        )) {
            try {
                factory.setFeature(feature, false)
            } catch (_: Exception) {
            }
        }
        for (attribute in listOf("ACCESS_EXTERNAL_DTD", "ACCESS_EXTERNAL_SCHEMA")) {
            try {
                factory.setAttribute(attribute, "")
            } catch (_: Exception) {
            }
        }
        factory.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
    } catch (failure: Exception) {
        null
    }

    private fun elements(document: Document): List<Element> {
        val nodes = document.getElementsByTagName("*")
        return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
    }

    private fun Element.localName(): String =
        localName ?: tagName.substringAfter(':')

    private fun rootFilePath(document: Document?): String? =
        document?.let { doc ->
            elements(doc).firstOrNull { it.localName() == "rootfile" }
                ?.getAttribute("full-path")?.takeIf { it.isNotBlank() }
        }

    private fun manifestItems(document: Document): List<ManifestItem> =
        elements(document)
            .filter { it.localName() == "item" }
            .map { element ->
                ManifestItem(
                    id = element.getAttribute("id"),
                    href = element.getAttribute("href"),
                    mediaType = element.getAttribute("media-type").lowercase(),
                    properties = element.getAttribute("properties")
                        .split(Regex("\\s+"))
                        .map { it.lowercase() }
                        .filter { it.isNotBlank() }
                        .toSet(),
                )
            }
            .filter { it.href.isNotBlank() }

    private fun guideCoverHref(document: Document): String? =
        elements(document)
            .firstOrNull {
                it.localName() == "reference" &&
                    it.getAttribute("type").equals("cover", ignoreCase = true)
            }
            ?.getAttribute("href")?.takeIf { it.isNotBlank() }

    private fun resolveHref(opfPath: String, href: String): List<String> {
        val clean = href.substringBefore('#').substringBefore('?')
        if (clean.isBlank()) return emptyList()
        val baseDir = opfPath.substringBeforeLast('/', "")
        val joined = if (baseDir.isEmpty()) clean else "$baseDir/$clean"
        return listOf(normalizePath(joined), normalizePath(percentDecode(joined))).distinct()
    }

    private fun normalizePath(path: String): String {
        val parts = mutableListOf<String>()
        for (segment in path.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts += segment
            }
        }
        return parts.joinToString("/")
    }

    private fun percentDecode(value: String): String {
        if ('%' !in value) return value
        val out = ByteArrayOutputStream()
        var index = 0
        while (index < value.length) {
            val char = value[index]
            val hex = if (char == '%' && index + 2 < value.length) {
                value.substring(index + 1, index + 3).toIntOrNull(16)
            } else {
                null
            }
            if (hex != null) {
                out.write(hex)
                index += 3
            } else {
                out.write(char.toString().toByteArray(Charsets.UTF_8))
                index++
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }
}

/** Image type from the leading bytes, for formats that carry no reliable extension or MIME type. */
internal fun sniffImageExtension(bytes: ByteArray): Pair<String, String>? = when {
    bytes.size >= 3 &&
        bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() && bytes[2] == 0xff.toByte() ->
        "jpg" to "image/jpeg"

    bytes.size >= 8 &&
        bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4e.toByte() && bytes[3] == 0x47.toByte() ->
        "png" to "image/png"

    bytes.size >= 12 &&
        bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
        bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
        bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte() ->
        "webp" to "image/webp"

    bytes.size >= 6 &&
        bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte() &&
        bytes[3] == '8'.code.toByte() &&
        (bytes[4] == '7'.code.toByte() || bytes[4] == '9'.code.toByte()) && bytes[5] == 'a'.code.toByte() ->
        "gif" to "image/gif"

    else -> null
}