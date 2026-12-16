package com.goldrift.librora.core.model

import java.util.Locale

object LibraryFilename {
    const val MAX_LENGTH = 180

    data class ParsedFilename(
        val author: String?,
        val title: String,
        val year: Int?,
        val hashFragment: String?,
        val extension: String,
    )

    fun create(
        author: String?,
        title: String,
        year: Int?,
        extension: String,
        hash: String,
        isTaken: (String) -> Boolean = { false },
    ): String {
        val hashFragment = sanitize(hash).take(8)
        require(hashFragment.isNotEmpty()) { "A canonical hash or provisional reference is required" }

        val normalizedExtension = normalizeExtension(extension)
        val hashSuffix = " [$hashFragment]"
        val extensionSuffix = ".$normalizedExtension"

        var counter = 1
        while (true) {
            val collisionSuffix = if (counter == 1) "" else " ($counter)"
            val name = assemble(friendlyStem(author, title, year), hashSuffix + collisionSuffix + extensionSuffix)
            if (!isTaken(name)) return name
            counter++
        }
    }

    /**
     * The name a download is saved under: the source's own file name (path stripped, sanitized)
     * with the format's extension, or `Author - Title (Year).ext` when the source gives none.
     */
    fun forDownload(
        sourceName: String?,
        author: String?,
        title: String,
        year: Int?,
        extension: String,
        isTaken: (String) -> Boolean = { false },
    ): String {
        val normalizedExtension = normalizeExtension(extension)
        val stem = sourceStem(sourceName) ?: friendlyStem(author, title, year)
        val extensionSuffix = ".$normalizedExtension"

        var counter = 1
        while (true) {
            val collisionSuffix = if (counter == 1) "" else " ($counter)"
            val name = assemble(stem + collisionSuffix, extensionSuffix)
            if (!isTaken(name)) return name
            counter++
        }
    }

    /**
     * Reads back the [create] form `"Author - Title (Year) [hash8].ext"`. Every part after the
     * title is optional, so a plain picked file parses with the whole stem as its title. Returns
     * null when the extension is empty or the title left after stripping is blank.
     */
    fun parse(name: String): ParsedFilename? {
        val rawExtension = name.substringAfterLast('.', missingDelimiterValue = "")
        if (rawExtension.isEmpty()) return null
        val stem = name.substringBeforeLast('.', missingDelimiterValue = "")
        if (stem.isBlank()) return null

        var remaining = stem
        var hashFragment: String? = null
        HASH_FRAGMENT_SUFFIX.find(remaining)?.let { match ->
            hashFragment = match.groupValues[1]
            remaining = remaining.substring(0, match.range.first)
        }

        var year: Int? = null
        YEAR_SUFFIX.find(remaining)?.let { match ->
            year = match.groupValues[1].toIntOrNull()
            remaining = remaining.substring(0, match.range.first)
        }

        val separatorIndex = remaining.indexOf(" - ")
        val author = if (separatorIndex >= 0) {
            remaining.substring(0, separatorIndex).trim().ifBlank { null }
        } else {
            null
        }
        val title = if (separatorIndex >= 0) {
            remaining.substring(separatorIndex + 3).trim()
        } else {
            remaining.trim()
        }
        if (title.isBlank()) return null

        return ParsedFilename(
            author = author,
            title = title,
            year = year,
            hashFragment = hashFragment,
            extension = rawExtension.lowercase(Locale.ROOT),
        )
    }

    private fun normalizeExtension(extension: String): String {
        val normalizedExtension = extension.trim().removePrefix(".").lowercase(Locale.ROOT)
        require(EXTENSION_PATTERN.matches(normalizedExtension)) {
            "Unsupported file extension: $extension"
        }
        return normalizedExtension
    }

    private fun friendlyStem(author: String?, title: String, year: Int?): String {
        val authorPart = sanitize(author).ifBlank { "Unknown" }
        val titlePart = sanitize(title).ifBlank { "Untitled" }
        val yearPart = year?.takeIf { it > 0 }?.let { " ($it)" }.orEmpty()
        return "$authorPart - $titlePart$yearPart"
    }

    /** The stem of a source's file name, or null when the source gives no usable name. */
    private fun sourceStem(sourceName: String?): String? {
        val fileName = sourceName.orEmpty().substringAfterLast('/').substringAfterLast('\\')
        val sanitized = sanitize(fileName)
        val stem = sanitized.substringBeforeLast('.', sanitized).replace(MULTIPLE_DOTS, ".")
        if (stem.isBlank() || stem.startsWith('.')) return null
        return stem
    }

    private fun assemble(stem: String, tail: String): String {
        val available = MAX_LENGTH - tail.length
        require(available >= 1) { "The extension is too long for the filename limit" }
        val truncatedStem = if (stem.length <= available) stem else stem.take(available)
        return truncatedStem.trimEnd(' ', '.', '-', '_') + tail
    }

    private fun sanitize(value: String?): String =
        value.orEmpty()
            .replace(ILLEGAL_CHARACTERS, "_")
            .replace(WHITESPACE, " ")
            .trim()
}

private val ILLEGAL_CHARACTERS = Regex("""[\\/:*?"<>|\u0000-\u001F\u007F]""")
private val WHITESPACE = Regex("\\s+")
private val MULTIPLE_DOTS = Regex("""\.{2,}""")
private val EXTENSION_PATTERN = Regex("^[a-z0-9]+$")

private val HASH_FRAGMENT_SUFFIX = Regex(""" \[([\w.-]{1,8})]( \(\d+\))?$""")

private val YEAR_SUFFIX = Regex("""\((\d{4})\)$""")
