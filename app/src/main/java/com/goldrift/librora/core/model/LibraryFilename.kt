package com.goldrift.librora.core.model

import java.util.Locale

object LibraryFilename {
    const val MAX_LENGTH = 180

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
