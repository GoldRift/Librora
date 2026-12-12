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

        val normalizedExtension = extension.trim().removePrefix(".").lowercase(Locale.ROOT)
        require(EXTENSION_PATTERN.matches(normalizedExtension)) {
            "Unsupported file extension: $extension"
        }

        val authorPart = sanitize(author).ifBlank { "Unknown" }
        val titlePart = sanitize(title).ifBlank { "Untitled" }
        val yearPart = year?.takeIf { it > 0 }?.let { " ($it)" }.orEmpty()
        val stem = "$authorPart - $titlePart$yearPart"
        val hashSuffix = " [$hashFragment]"
        val extensionSuffix = ".$normalizedExtension"

        var counter = 1
        while (true) {
            val collisionSuffix = if (counter == 1) "" else " ($counter)"
            val name = assemble(stem, hashSuffix + collisionSuffix + extensionSuffix)
            if (!isTaken(name)) return name
            counter++
        }
    }

    /**
     * Whether [name] is a name [create] produced: the stem ends with the `" [hash]"` fragment it
     * always appends, plus an optional collision counter, and the extension is the lowercase one
     * the library stores. Reconciliation keeps to documents that pass this check, so a file the
     * user keeps in the same folder is never mistaken for an orphan this app wrote.
     */
    fun carriesHashSuffix(name: String): Boolean {
        val extension = name.substringAfterLast('.', missingDelimiterValue = "")
        if (!EXTENSION_PATTERN.matches(extension)) return false
        val stem = name.substringBeforeLast('.', missingDelimiterValue = "")
        return HASH_SUFFIX.containsMatchIn(stem)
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
private val EXTENSION_PATTERN = Regex("^[a-z0-9]+$")

/** `" [01234567]"` or `" [zlib-123] (2)"`: the fragment is the sanitized hash, at most eight. */
private val HASH_SUFFIX = Regex(""" \[[\w.-]{1,8}]( \(\d+\))?$""")

private val HASH_FRAGMENT_SUFFIX = Regex(""" \[([\w.-]{1,8})]( \(\d+\))?$""")

private val YEAR_SUFFIX = Regex("""\((\d{4})\)$""")
