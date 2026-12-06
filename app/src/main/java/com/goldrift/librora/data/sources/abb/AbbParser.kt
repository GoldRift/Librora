package com.goldrift.librora.data.sources.abb

import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.SourceItem
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** Raised when an AudiobookBay page is recognisable but its DOM no longer matches the fixture. */
class AbbParseException(message: String) : Exception(message)

sealed interface AbbSearchPage {
    data class Results(val items: List<SourceItem>) : AbbSearchPage

    data object Empty : AbbSearchPage
}

/**
 * The fields an AudiobookBay book page publishes. [infoHash] is the BTIH of the torrent and is
 * public on the page; it identifies the torrent, never the bytes of one audio file inside it.
 */
data class AbbDetail(
    val title: String,
    val authors: String?,
    val infoHash: String,
    val language: String?,
    val format: AssetFormat?,
    val sizeBytes: Long?,
    val coverUrl: String?,
)

/**
 * Parses AudiobookBay search and book pages from saved HTML and normalises book URLs.
 *
 * Pure: no network, no coroutines. Every link is made absolute against the fetched page so the
 * adapter never joins strings. Sizes are reported by the site in binary units ("13.3 GBs"), so
 * the multipliers are 1024-based.
 */
class AbbParser {
    fun parseSearch(html: String, pageUrl: String): AbbSearchPage {
        val document = parseDocument(html, pageUrl)
        val cards = document.select("div.post")

        if (cards.isEmpty()) {
            if (hasNoResultsMarker(document)) return AbbSearchPage.Empty
            throw AbbParseException("Page is not an AudiobookBay search page")
        }

        val items = cards.mapNotNull(::parseCard)
        if (items.isEmpty()) {
            throw AbbParseException("AudiobookBay search cards had no usable item")
        }
        return AbbSearchPage.Results(items)
    }

    /**
     * Reads one book page. A page without a title or without an info hash is a parse failure:
     * the adapter reports it as a source-specific refusal and never invents metadata.
     */
    fun parseDetail(html: String, pageUrl: String): AbbDetail {
        val document = parseDocument(html, pageUrl)

        val title = detailTitle(document)
        if (title.isBlank()) throw AbbParseException("AudiobookBay detail page has no title")

        val infoHash = detailInfoHash(document)
            ?: throw AbbParseException("AudiobookBay detail page has no info hash")

        return AbbDetail(
            title = title,
            authors = detailAuthors(document),
            infoHash = infoHash,
            language = detailLanguage(document),
            format = detailFormat(document),
            sizeBytes = detailSizeBytes(document),
            coverUrl = detailCoverUrl(document),
        )
    }

    /**
     * Validates a book page URL and returns the canonical URL to fetch, or null when the link is
     * not an AudiobookBay book page.
     *
     * The `/audio-books/<slug>/` alias is live but answers with a 301 whose body is a meta refresh
     * and which has no Location header, so the shared client refuses it. Canonicalising to the
     * `/abss/<slug>/` route before the request avoids that redirect entirely. The scheme is
     * upgraded and the host replaced by [baseUrl], so nothing outside the configured allowlisted
     * base is ever fetched.
     */
    fun canonicalBookUrl(rawUrl: String, baseUrl: HttpUrl): String? {
        val parsed = rawUrl.trim().toHttpUrlOrNull() ?: return null
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
        if (!AbbHostPolicy.isAllowedHost(parsed.host)) return null
        val standardPort = when (parsed.scheme) {
            "https" -> HTTPS_PORT
            "http" -> HTTP_PORT
            else -> return null
        }
        if (parsed.port != standardPort) return null

        val path = parsed.encodedPath
        val slug = BOOK_PATH_PATTERN.matchEntire(path)?.groupValues?.get(1)
            ?.lowercase(Locale.ROOT)
            ?: return null

        return baseUrl.newBuilder()
            .encodedPath("/abss/$slug/")
            .query(null)
            .fragment(null)
            .build()
            .toString()
    }

    /** True when [value] is a 40-character hexadecimal BTIH, which is the only hash ABB publishes. */
    fun isInfoHash(value: String): Boolean = INFO_HASH_PATTERN.matches(value.trim())

    /**
     * Builds the magnet locally from the public info hash and the page title. The title is encoded
     * for UTF-8 with spaces as `%20`, so `&`, `+`, `/`, `#`, quotes and non-ASCII stay unambiguous
     * inside the `dn` parameter. Returns null when [infoHash] is not a 40-hex BTIH.
     */
    fun buildMagnet(infoHash: String, title: String): String? {
        val hash = infoHash.trim().lowercase(Locale.ROOT)
        if (!INFO_HASH_PATTERN.matches(hash)) return null

        val encodedTitle = URLEncoder.encode(title, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
        return "magnet:?xt=urn:btih:$hash&dn=$encodedTitle"
    }

    private fun parseCard(card: Element): SourceItem? {
        val titleAnchor = card.selectFirst("div.postTitle h2 a[href]") ?: return null
        val title = normalize(titleAnchor.text())
        if (title.isBlank()) return null

        val sourceUrl = titleAnchor.absUrl("href")
        if (sourceUrl.isBlank()) return null

        val slug = slugOf(sourceUrl) ?: return null

        return SourceItem(
            sourceId = SourceId.ABB,
            sourceRef = slug,
            sourceUrl = sourceUrl,
            title = title,
            language = cardLanguage(card),
            mediaType = MediaType.AUDIOBOOK,
            format = cardFormat(card),
            sizeBytes = cardSizeBytes(card),
            coverUrl = cardCoverUrl(card),
            hashType = HashType.NONE,
            hashValue = null,
        )
    }

    private fun slugOf(url: String): String? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        return BOOK_PATH_PATTERN.matchEntire(parsed.encodedPath)
            ?.groupValues?.get(1)
            ?.lowercase(Locale.ROOT)
    }

    private fun cardLanguage(card: Element): String? {
        val info = card.selectFirst("div.postInfo") ?: return null
        // The keywords live in a child span, so ownText holds only "Category: ... Language: English".
        val match = LANGUAGE_PATTERN.find(normalize(info.ownText())) ?: return null
        return match.groupValues[1].trim().ifBlank { null }
    }

    private fun cardFormat(card: Element): AssetFormat? {
        val content = card.selectFirst("div.postContent") ?: return null
        val match = FORMAT_PATTERN.find(normalize(content.text())) ?: return null
        return assetFormat(match.groupValues[1])
    }

    private fun cardSizeBytes(card: Element): Long? {
        val content = card.selectFirst("div.postContent") ?: return null
        val text = normalize(content.text())
        val label = text.indexOf("File Size:", ignoreCase = true)
        if (label < 0) return null
        return parseSizeBytes(text.substring(label + FILE_SIZE_LABEL.length))
    }

    private fun cardCoverUrl(card: Element): String? {
        val image = card.selectFirst("div.postContent img[src]") ?: return null
        return image.absUrl("src").trim().ifBlank { null }
    }

    private fun detailTitle(document: Document): String {
        val heading = document.selectFirst("h1[itemprop=name]")
            ?: document.selectFirst("div.postTitle h1")
            ?: return ""
        return normalize(heading.text())
    }

    private fun detailAuthors(document: Document): String? {
        val authors = document.select("span.author")
            .map { normalize(it.text()) }
            .filter { it.isNotEmpty() }
        return authors.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }

    private fun detailLanguage(document: Document): String? {
        val language = document.selectFirst("span[itemprop=inLanguage]") ?: return null
        return normalize(language.text()).ifBlank { null }
    }

    private fun detailFormat(document: Document): AssetFormat? {
        document.selectFirst("span.format[itemprop=encodingFormat]")?.let { span ->
            assetFormat(normalize(span.text()))?.let { return it }
        }
        val description = document.selectFirst("div.desc") ?: return null
        val match = FORMAT_PATTERN.find(normalize(description.text())) ?: return null
        return assetFormat(match.groupValues[1])
    }

    private fun detailSizeBytes(document: Document): Long? {
        val text = labelledCell(document, "Combined File Size") ?: return null
        return parseSizeBytes(text)
    }

    private fun detailCoverUrl(document: Document): String? {
        val image = document.selectFirst("img[itemprop=image]") ?: return null
        return image.absUrl("src").trim().ifBlank { null }
    }

    /** The hash is the value of the `td` whose next `td` holds exactly 40 hex characters. */
    private fun detailInfoHash(document: Document): String? {
        val value = labelledCell(document, "Info Hash") ?: return null
        val hash = value.trim().lowercase(Locale.ROOT)
        return hash.takeIf(INFO_HASH_PATTERN::matches)
    }

    private fun labelledCell(document: Document, label: String): String? {
        val labelCell = document.select("td").firstOrNull { cell ->
            normalize(cell.text()).trimEnd(':', ' ').trim() == label
        } ?: return null
        val valueCell = labelCell.nextElementSibling()
            ?.takeIf { it.normalName() == "td" }
            ?: return null
        return normalize(valueCell.text()).ifBlank { null }
    }

    /** "13.3 GBs", "338.93 MBs" and "976.37 KBs" are binary units on ABB. */
    private fun parseSizeBytes(text: String): Long? {
        val match = SIZE_PATTERN.find(normalize(text)) ?: return null
        val amount = match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val multiplier = when (match.groupValues[2].lowercase(Locale.ROOT)) {
            "k" -> KIBIBYTE
            "m" -> MEBIBYTE
            "g" -> GIBIBYTE
            "t" -> TEBIBYTE
            else -> BYTE
        }
        return (amount * multiplier).toLong()
    }

    private fun assetFormat(text: String): AssetFormat? {
        val normalized = normalize(text).uppercase(Locale.ROOT)
        return AssetFormat.entries.firstOrNull { it.storageValue == normalized }
    }

    private fun hasNoResultsMarker(document: Document): Boolean =
        document.select("h3").any { normalize(it.text()) == NO_RESULTS_MARKER }

    private fun parseDocument(html: String, baseUrl: String): Document =
        Jsoup.parse(html.removePrefix("\uFEFF"), baseUrl)

    private fun normalize(text: String): String =
        text.replace('\u00a0', ' ').trim().replace(WHITESPACE_PATTERN, " ")

    private companion object {
        val BOOK_PATH_PATTERN = Regex("^/(?:abss|audio-books)/([a-z0-9][a-z0-9-]*)/?$")
        val INFO_HASH_PATTERN = Regex("^[0-9a-f]{40}$")
        val FORMAT_PATTERN = Regex("""Format:\s*([^\s/]+)""", RegexOption.IGNORE_CASE)
        val LANGUAGE_PATTERN = Regex("""Language:\s*([A-Za-z][A-Za-z '()./-]*)""")
        val SIZE_PATTERN = Regex(
            """([0-9]+(?:[.,][0-9]+)?)\s*([kmgt])?b(?:ytes?|s)?""",
            RegexOption.IGNORE_CASE,
        )
        val WHITESPACE_PATTERN = Regex("\\s+")

        const val FILE_SIZE_LABEL = "File Size:"
        const val NO_RESULTS_MARKER = "Not Found"
        const val HTTP_PORT = 80
        const val HTTPS_PORT = 443

        const val BYTE = 1L
        const val KIBIBYTE = 1024L
        const val MEBIBYTE = KIBIBYTE * 1024L
        const val GIBIBYTE = MEBIBYTE * 1024L
        const val TEBIBYTE = GIBIBYTE * 1024L
    }
}
