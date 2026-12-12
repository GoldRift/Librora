package com.goldrift.librora.data.sources.zlibrary

import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.SourceItem
import java.util.Locale
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** Raised when the document is not a Z-Library search page at all. */
class ZLibraryParseException(message: String) : Exception(message)

/**
 * [Empty] means the search page carries no cards; [Unparsed] means it carries cards that yielded
 * no item, which is parser drift and not "no results". The adapter reports the two differently.
 */
sealed interface ZLibrarySearchPage {
    data class Results(val items: List<SourceItem>) : ZLibrarySearchPage

    data object Empty : ZLibrarySearchPage

    data object Unparsed : ZLibrarySearchPage
}

/**
 * The fields a Z-Library book page publishes. [downloadUrl] is the page's own `/dl/` link, made
 * absolute but otherwise untouched; the adapter validates it before the engine sees it.
 */
data class ZLibraryDetail(
    val bookId: String,
    val title: String,
    val author: String?,
    val description: String?,
    val coverUrl: String?,
    val language: String?,
    val year: Int?,
    val publisher: String?,
    val format: AssetFormat?,
    val sizeBytes: Long?,
    val downloadUrl: String?,
)

/**
 * Parses the Z-Library search page and book page from saved HTML. Pure: no network, no coroutines,
 * and every link is made absolute against [baseUrl]. The pages publish no MD5, so every item is
 * provisional and keyed on the book id.
 */
class ZLibraryParser {
    fun parseSearch(html: String, baseUrl: String): ZLibrarySearchPage {
        val document = Jsoup.parse(html, baseUrl)
        if (document.selectFirst("#searchResultBox") == null) {
            // A mirror whose search service is down answers a genuine search shell (search form,
            // ": search on Z-Library" title) with a "temporary unavailable" banner and no result
            // box. That page arrived and yielded nothing, so the adapter reports it degraded
            // instead of failing every mirror with a parse error.
            if (document.title().lowercase(Locale.ROOT).contains(SEARCH_TITLE_MARKER)) {
                return ZLibrarySearchPage.Unparsed
            }
            throw ZLibraryParseException("Page is not a Z-Library search page")
        }

        val cards = document.select("z-bookcard")
        if (cards.isEmpty()) return ZLibrarySearchPage.Empty

        val items = cards.mapNotNull(::parseCard)
        return if (items.isEmpty()) ZLibrarySearchPage.Unparsed else ZLibrarySearchPage.Results(items)
    }

    fun parseDetail(html: String, baseUrl: String): ZLibraryDetail? {
        val document = Jsoup.parse(html, baseUrl)
        if (document.selectFirst("div.bookDetailsBox") == null) return null
        val title = document.selectFirst("h1.book-title")?.text()?.let(::normalize) ?: return null
        val bookId = bookId(document, baseUrl) ?: return null

        val fileValue = normalize(propertyValue(document, "property__file").orEmpty())
        val extension = fileValue.substringBefore(',')

        return ZLibraryDetail(
            bookId = bookId,
            title = title,
            author = document.selectFirst("div.cardBooks i a")?.text()?.let(::optional),
            description = document.selectFirst("#bookDescriptionBox")?.text()?.let(::optional),
            coverUrl = document.selectFirst("z-cover img")?.absUrl("src")?.takeIf(String::isNotBlank),
            language = propertyValue(document, "property_language")?.let(::optional),
            year = propertyValue(document, "property_year")?.let(::parseYear),
            publisher = propertyValue(document, "property_publisher")?.let(::optional),
            format = assetFormat(extension),
            sizeBytes = parseSizeBytes(fileValue.substringAfter(',', "")),
            downloadUrl = document.selectFirst("a.addDownloadedBook")
                ?.absUrl("href")
                ?.takeIf(String::isNotBlank),
        )
    }

    /** Returns the absolute file link for [bookId], or null when the page has none for that book. */
    fun parseFileLink(html: String, baseUrl: String, bookId: String): String? {
        val wanted = bookId.trim()
        if (wanted.isEmpty()) return null
        val document = Jsoup.parse(html, baseUrl)

        document.select("z-bookcard")
            .firstOrNull { it.attr("id").trim() == wanted && it.hasAttr("download") }
            ?.fileLink("download")
            ?.let { return it }

        if (bookId(document, baseUrl) != wanted) return null

        return document.selectFirst("a.addDownloadedBook[href]")?.fileLink("href")
    }

    private fun Element.fileLink(attribute: String): String? {
        val raw = attr(attribute).trim()
        if (raw.isEmpty()) return null
        // Jsoup rebuilds a resolved link from scheme, host, port and path, which drops userinfo.
        // Keeping the attribute as written when its authority carries credentials lets the
        // adapter's mirror guard see them and refuse the link instead of resolving it.
        if (authorityHasUserInfo(raw)) return if (raw.startsWith("//")) "https:$raw" else raw
        return absUrl(attribute).takeIf(String::isNotBlank)
    }

    private fun authorityHasUserInfo(link: String): Boolean {
        val afterScheme = when {
            link.startsWith("//") -> link.substring(2)
            else -> SCHEME_PATTERN.find(link)?.let { link.substring(it.range.last + 1) } ?: return false
        }
        return afterScheme.takeWhile { it != '/' && it != '?' && it != '#' }.contains('@')
    }

    private fun parseCard(card: Element): SourceItem? {
        val sourceRef = card.attr("id").trim()
        if (sourceRef.isEmpty() || sourceRef.any { it == ':' || it.isWhitespace() }) return null

        val sourceUrl = card.absUrl("href")
        if (sourceUrl.isBlank()) return null

        val title = normalize(card.selectFirst("div[slot=title]")?.text().orEmpty())
        if (title.isEmpty()) return null

        return SourceItem(
            sourceId = SourceId.ZLIBRARY,
            sourceRef = sourceRef,
            sourceUrl = sourceUrl,
            title = title,
            author = card.selectFirst("div[slot=author]")?.text()?.let(::optional),
            coverUrl = card.selectFirst("img")?.absUrl("data-src")?.takeIf(String::isNotBlank),
            language = optional(card.attr("language")),
            year = parseYear(card.attr("year")),
            mediaType = MediaType.EBOOK,
            format = assetFormat(card.attr("extension")),
            sizeBytes = parseSizeBytes(card.attr("filesize")),
            hashType = HashType.NONE,
        )
    }

    private fun bookId(document: Document, baseUrl: String): String? {
        val fromPage = normalize(document.selectFirst("div.cardBooks[data-book_id]")?.attr("data-book_id").orEmpty())
        if (fromPage.isNotEmpty()) return fromPage
        return BOOK_PATH_PATTERN.find(baseUrl)?.groupValues?.get(1)
    }

    private fun propertyValue(document: Document, property: String): String? =
        document.selectFirst(".$property .property_value")
            ?.text()
            ?.let(::normalize)
            ?.takeIf(String::isNotEmpty)

    /** Z-Library writes year="0" when the year is unknown, so only 1..9999 survives. */
    private fun parseYear(text: String): Int? = normalize(text).toIntOrNull()?.takeIf { it in 1..MAX_YEAR }

    /** Z-Library publishes "1.85 MB" and "731 KB" only; there is no exact byte count to read. */
    private fun parseSizeBytes(text: String): Long? {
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

    private fun assetFormat(text: String): AssetFormat? = when (normalize(text).lowercase(Locale.ROOT)) {
        "epub" -> AssetFormat.EPUB
        "pdf" -> AssetFormat.PDF
        else -> null
    }

    private fun optional(text: String): String? = normalize(text).takeIf(String::isNotEmpty)

    private fun normalize(text: String): String =
        text.replace('\u00a0', ' ').trim().replace(WHITESPACE_PATTERN, " ")

    companion object {
        const val PARSER_VERSION = "1"

        private const val SEARCH_TITLE_MARKER = ": search on z-library"

        private val SCHEME_PATTERN = Regex("""^[A-Za-z][A-Za-z0-9+.-]*://""")
        private val WHITESPACE_PATTERN = Regex("\\s+")
        private val SIZE_PATTERN = Regex("""^([\d]+(?:[.,]\d+)?)\s*([kmgt]?b)$""", RegexOption.IGNORE_CASE)
        private val BOOK_PATH_PATTERN = Regex("""/book/([^/?#]+)""")

        private const val MAX_YEAR = 9999
        private const val BYTES = 1L
        private const val KILOBYTE = 1024L
    }
}
