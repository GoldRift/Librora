package com.goldrift.librora.data.sources.libgen

import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.SourceItem
import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** Raised when a page is recognisable as LibGen but its result table yields no usable row. */
class LibGenParseException(message: String) : Exception(message)

sealed interface LibGenSearchPage {
    data class Results(val items: List<SourceItem>) : LibGenSearchPage

    data object Empty : LibGenSearchPage
}

/**
 * The fields a LibGen detail page publishes. [downloadUrl] is the direct `get.php` link when the
 * page carries one; the legacy layout resolves it through an `ads.php` form step instead.
 * [sizeBytes] may be a converted display figure, while [exactSizeBytes] is only the parenthesised
 * byte count.
 */
data class LibGenDetail(
    val md5: String,
    val title: String,
    val author: String?,
    val publisher: String?,
    val year: Int?,
    val language: String?,
    val sizeBytes: Long?,
    val exactSizeBytes: Long?,
    val format: AssetFormat?,
    val fileName: String?,
    val downloadUrl: String?,
    val coverUrl: String?,
)

/**
 * Parses the two LibGen layouts from saved HTML. Pure: no network, no coroutines, and every link
 * is made absolute against [baseUrl] so the adapter never has to join strings.
 *
 * Both layouts publish the MD5 and only the MD5, so every item is canonical from the start.
 */
class LibGenParser {
    fun parseSearch(html: String, baseUrl: String): LibGenSearchPage {
        val document = parseDocument(html, baseUrl)

        if (document.selectFirst("table#tablelibgen") != null) {
            val items = document.select("table#tablelibgen tr")
                .mapNotNull { parseLiRow(it) }
            if (items.isEmpty()) {
                throw LibGenParseException("LibGen li results table had no parseable rows")
            }
            return LibGenSearchPage.Results(items)
        }

        if (document.selectFirst("table.c") != null) {
            val items = document.select("table.c tr")
                .drop(1)
                .mapNotNull { parseLegacyRow(it) }
            if (items.isEmpty()) {
                throw LibGenParseException("LibGen legacy results table had no parseable rows")
            }
            return LibGenSearchPage.Results(items)
        }

        if (isLibGenChrome(document)) return LibGenSearchPage.Empty
        throw LibGenParseException("Page is not a LibGen search page")
    }

    fun parseDetail(html: String, baseUrl: String): LibGenDetail? {
        val document = parseDocument(html, baseUrl)
        val md5 = detailMd5(document, baseUrl) ?: return null
        val title = detailValue(document, "Title") ?: return null
        val sizeText = detailValue(document, "Size")
        val sizeBytes = sizeText?.let(::parseSizeBytes)
        val exactSizeBytes = sizeText?.let(::parseExactSizeBytes)
        val format = detailValue(document, "Extension")?.let(::assetFormat)

        return LibGenDetail(
            md5 = md5,
            title = title,
            author = detailValue(document, "Author(s)"),
            publisher = detailValue(document, "Publisher"),
            year = detailValue(document, "Year")?.let(::parseYear),
            language = detailValue(document, "Language"),
            sizeBytes = sizeBytes,
            exactSizeBytes = exactSizeBytes,
            format = format,
            fileName = fileName(document),
            downloadUrl = parseDownloadLink(html, baseUrl, md5),
            coverUrl = detailCoverUrl(document),
        )
    }

    /** Returns the absolute direct-download link for [md5], or null when the page has none. */
    fun parseDownloadLink(html: String, baseUrl: String, md5: String): String? {
        val wanted = md5.lowercase(Locale.ROOT)
        if (!MD5_PATTERN.matches(wanted)) return null

        return parseDocument(html, baseUrl)
            .select("a[href]")
            .asSequence()
            .map { it.absUrl("href") }
            .firstOrNull { link ->
                val url = link.toHttpUrlOrNull() ?: return@firstOrNull false
                url.encodedPath.substringAfterLast('/') == "get.php" &&
                    url.queryParameter("md5")?.lowercase(Locale.ROOT) == wanted
            }
    }

    /**
     * Saved LibGen captures start with a UTF-8 BOM. The JVM decoder leaves it in the string and
     * Jsoup then treats the head as body text, so strip it before parsing.
     */
    private fun parseDocument(html: String, baseUrl: String): Document =
        Jsoup.parse(html.removePrefix("\uFEFF"), baseUrl)

    private fun parseLiRow(row: Element): SourceItem? {
        val cells = row.children().filter { it.normalName() == "td" }
        if (cells.size < 9) return null

        val titleCell = cells[0]
        // The li layout puts the get.php and ads.php MD5 links in the last, Mirrors cell.
        val md5 = extractMd5(row.select("a[href]").map { it.attr("href") }) ?: return null
        val anchors = titleCell.select("a[href]")
        val titleAnchor = anchors.firstOrNull { anchor ->
            anchor.attr("href").contains("edition.php", ignoreCase = true) &&
                isTitleText(anchor.text()) &&
                anchor.absUrl("href").isNotBlank()
        } ?: return null
        val title = anchorText(titleAnchor)
        if (title.isBlank()) return null

        return SourceItem(
            sourceId = SourceId.LIBGEN,
            sourceRef = md5,
            sourceUrl = titleAnchor.absUrl("href"),
            title = title,
            author = cells[1].text().trim().ifBlank { null },
            publisher = cells[2].text().trim().ifBlank { null },
            year = parseYear(cells[3].text()),
            language = cells[4].text().trim().ifBlank { null },
            mediaType = MediaType.EBOOK,
            format = assetFormat(cells[7].text()),
            sizeBytes = parseSizeBytes(cells[6].text()),
            hashType = HashType.MD5,
            hashValue = md5,
        )
    }

    private fun parseLegacyRow(row: Element): SourceItem? {
        val cells = row.children().filter { it.normalName() == "td" }
        if (cells.size < 9) return null

        val titleCell = cells[2]
        val anchors = titleCell.select("a[href]")
        val md5 = extractMd5(anchors.map { it.attr("href") }) ?: return null
        val titleAnchor = anchors.firstOrNull { anchor ->
            anchor.attr("href").contains("book/index.php", ignoreCase = true) &&
                anchorText(anchor).isNotBlank() &&
                anchor.absUrl("href").isNotBlank()
        } ?: return null
        val title = anchorText(titleAnchor)
        if (title.isBlank()) return null

        return SourceItem(
            sourceId = SourceId.LIBGEN,
            sourceRef = md5,
            sourceUrl = titleAnchor.absUrl("href"),
            title = title,
            author = cells[1].text().trim().ifBlank { null },
            publisher = cells[3].text().trim().ifBlank { null },
            year = parseYear(cells[4].text()),
            language = cells[6].text().trim().ifBlank { null },
            mediaType = MediaType.EBOOK,
            format = assetFormat(cells[8].text()),
            sizeBytes = parseSizeBytes(cells[7].text()),
            hashType = HashType.MD5,
            hashValue = md5,
        )
    }

    /**
     * The li title anchor also wraps a year and the legacy anchor appends ISBN text after a `<br>`.
     * An ISBN-only anchor is never the title.
     */
    private fun isTitleText(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if (ISBN_ONLY_PATTERN.matches(trimmed)) return false
        return !YEAR_ONLY_PATTERN.matches(trimmed)
    }

    private fun anchorText(anchor: Element): String {
        val html = anchor.html()
        val lineBreak = LINE_BREAK_PATTERN.find(html)
        val raw = if (lineBreak == null) html else html.substring(0, lineBreak.range.first)
        return normalize(Jsoup.parseBodyFragment(raw).text())
    }

    private fun detailMd5(document: Document, baseUrl: String): String? {
        baseUrl.toHttpUrlOrNull()
            ?.queryParameter("md5")
            ?.lowercase(Locale.ROOT)
            ?.takeIf(MD5_PATTERN::matches)
            ?.let { return it }

        document.select("tr")
            .firstOrNull { row ->
                row.children().size >= 2 && normalize(row.child(0).text()) == "MD5"
            }
            ?.let { row ->
                MD5_IN_TEXT_PATTERN.find(row.child(1).text())
                    ?.let { return it.value.lowercase(Locale.ROOT) }
            }

        return extractMd5(document.select("a[href]").map { it.attr("href") })
    }

    /** A li page labels values in a `<p><strong>Label:</strong>`; the legacy layout uses a `<td>`. */
    private fun detailValue(document: Document, label: String): String? {
        val expected = "$label:"

        document.select("td")
            .firstOrNull { normalize(it.text()) == expected }
            ?.nextElementSibling()
            ?.takeIf { it.normalName() == "td" }
            ?.text()
            ?.let(::normalize)
            ?.takeIf { it.isNotEmpty() }
            ?.let { return it }

        document.select("p")
            .firstOrNull { paragraph ->
                paragraph.selectFirst("strong")
                    ?.let { normalize(it.text()) == expected } == true
            }
            ?.let { paragraph ->
                normalize(paragraph.text().removePrefix(expected))
                    .takeIf { it.isNotEmpty() }
                    ?.let { return it }
            }

        val strong = document.select("strong").firstOrNull { normalize(it.text()) == expected }
            ?: return null
        strong.nextElementSibling()
            ?.takeIf { it.normalName() == "nobr" }
            ?.let { return normalize(it.text()).takeIf(String::isNotEmpty) }
        return strong.nextSibling()?.toString()?.let(::normalize)?.takeIf { it.isNotEmpty() }
    }

    /** The detail page's cover image; both layouts serve it from a `covers/` path, made absolute. */
    private fun detailCoverUrl(document: Document): String? =
        document.select("img[src]")
            .firstOrNull { it.attr("src").contains("covers/", ignoreCase = true) }
            ?.absUrl("src")
            ?.takeIf(String::isNotBlank)

    private fun fileName(document: Document): String? {
        document.selectFirst("input#textarea-example")
            ?.attr("value")
            ?.let(::normalize)
            ?.takeIf { it.isNotEmpty() }
            ?.let { return it }

        return document.select("input[value]")
            .map { it.attr("value") }
            .firstOrNull { value -> value.isNotBlank() && '.' in value }
            ?.trim()
    }

    private fun isLibGenChrome(document: Document): Boolean {
        if (document.title().contains("Library Genesis", ignoreCase = true)) return true
        return document.select("form").any { form ->
            val action = form.attr("action").lowercase(Locale.ROOT)
            (action.contains("search.php") || action.contains("index.php")) &&
                form.selectFirst("input[name=req]") != null
        }
    }

    private fun extractMd5(hrefs: List<String>): String? {
        for (href in hrefs) {
            for (pattern in MD5_URL_PATTERNS) {
                pattern.find(href)?.let { return it.groupValues[1].lowercase(Locale.ROOT) }
            }
        }
        return null
    }

    private fun parseYear(text: String): Int? {
        val match = YEAR_PATTERN.find(normalize(text)) ?: return null
        return match.groupValues[1].toIntOrNull()?.takeIf { it in 1..MAX_YEAR }
    }

    /** Handles the search page "26 MB", "781 kB" and the detail page "26 MB (27585735 B)". */
    private fun parseSizeBytes(text: String): Long? {
        parseExactSizeBytes(text)?.let { return it }

        val match = SIZE_PATTERN.find(normalize(text)) ?: return null
        val amount = match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val multiplier = when (match.groupValues[2].lowercase(Locale.ROOT)) {
            "b" -> BYTES
            "kb" -> BYTES * KILOBYTE
            "mb" -> BYTES * KILOBYTE * KILOBYTE
            "gb" -> BYTES * KILOBYTE * KILOBYTE * KILOBYTE
            "tb" -> BYTES * KILOBYTE * KILOBYTE * KILOBYTE * KILOBYTE
            else -> return null
        }
        return (amount * multiplier).toLong()
    }

    /** The parenthesised byte count: the only size a page publishes exactly. */
    private fun parseExactSizeBytes(text: String): Long? {
        val match = EXACT_BYTES_PATTERN.find(normalize(text)) ?: return null
        return match.groupValues[1].replace(" ", "").toLongOrNull()
    }

    private fun assetFormat(text: String): AssetFormat? = when (normalize(text).lowercase(Locale.ROOT)) {
        "epub" -> AssetFormat.EPUB
        "pdf" -> AssetFormat.PDF
        else -> null
    }

    private fun normalize(text: String): String =
        text.replace('\u00a0', ' ').trim().replace(WHITESPACE_PATTERN, " ")

    private companion object {
        val MD5_PATTERN = Regex("^[0-9a-f]{32}$")
        val MD5_IN_TEXT_PATTERN = Regex("[0-9a-fA-F]{32}")
        val YEAR_PATTERN = Regex("""^(\d{4})(?:\D|$)""")
        val YEAR_ONLY_PATTERN = Regex("""^\d{4}(?:[-–/][A-Za-z]+)?$""")
        val ISBN_ONLY_PATTERN = Regex("""^[\d\s\-–;,.]+$""")
        val LINE_BREAK_PATTERN = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
        val WHITESPACE_PATTERN = Regex("\\s+")
        val EXACT_BYTES_PATTERN = Regex(
            """\(([\d\s]+)\s*(?:bytes?|[bB])\)""",
            RegexOption.IGNORE_CASE,
        )
        val SIZE_PATTERN = Regex("""^([\d]+(?:[.,]\d+)?)\s*([kmgt]?b)$""", RegexOption.IGNORE_CASE)

        val MD5_URL_PATTERNS = listOf(
            Regex("""[?&]md5=([0-9a-fA-F]{32})"""),
            Regex("""/md5/([0-9a-fA-F]{32})"""),
            Regex("""/main/([0-9a-fA-F]{32})"""),
            Regex("""/edit/([0-9a-fA-F]{32})"""),
        )

        const val MAX_YEAR = 9999
        const val BYTES = 1L
        const val KILOBYTE = 1024L
    }
}
