package com.goldrift.librora.data.sources.zlibrary

/**
 * Reads the seed and the comparison byte index out of a DiamWall 503 page without running any of
 * its JavaScript. The page hides both in a string array that an obfuscated rotation shuffles at
 * load time, so the array is replayed here in Kotlin: rotate it the way the page does, then read
 * the position the page's own accessor call reads.
 *
 * Returns null whenever the page does not carry the full shape. A wrong answer would be replayed
 * as a bad cookie and burn the retry, so refusing is the only safe fallback.
 */
class DiamWallChallengeParser {
    fun parse(html: String): DiamWallChallenge? {
        val rotation = rotationCall(html) ?: return null
        val config = configArray(html, rotation.arrayName) ?: return null
        val rotated = rotateLeft(config, rotation.count)

        for (init in SEED_INIT.findAll(html)) {
            val (seedVariable, accessorName, _, indexLiteral) = init.destructured
            val accessorIndex = hexOrDecimal(indexLiteral) ?: continue
            val base = accessorBase(html, accessorName, rotation.arrayName) ?: continue
            val seed = rotated.getOrNull(accessorIndex - base) ?: continue
            if (!SEED_PATTERN.matches(seed)) continue

            val offset = comparisonOffset(html, seedVariable) ?: continue
            val digit = seed.getOrNull(offset)?.digitToIntOrNull(HEX_RADIX) ?: continue
            return DiamWallChallenge(seed = seed, comparisonByteIndex = digit)
        }
        return null
    }

    /**
     * The rotation IIFE moves the config array with `push(shift())`, so the count it runs is a left
     * rotation. It sits in the IIFE's argument list, and only the helper body identifies it.
     */
    private fun rotationCall(html: String): RotationCall? {
        for (match in ROTATION_CALL.findAll(html)) {
            val helperStart = maxOf(0, match.range.first - ROTATION_BODY_WINDOW)
            val helper = html.substring(helperStart, match.range.first)
            if (!ROTATION_STEP.containsMatchIn(helper)) continue

            val count = hexOrDecimal(match.groupValues[2]) ?: continue
            return RotationCall(arrayName = match.groupValues[1], count = count)
        }
        return null
    }

    private fun configArray(html: String, arrayName: String): List<String>? {
        val literal = Regex(
            """(?<![\w$])${Regex.escape(arrayName)}\s*=\s*\[([^]]*)]""",
        ).find(html)?.groupValues?.get(1) ?: return null

        val values = STRING_LITERAL.findAll(literal)
            .map { match -> match.groups[1]?.value ?: match.groups[2]?.value.orEmpty() }
            .toList()
        return values.takeIf { it.isNotEmpty() }
    }

    private fun rotateLeft(values: List<String>, count: Int): List<String> {
        val shift = count % values.size
        return values.drop(shift) + values.take(shift)
    }

    /** The accessor rewrites its index as `arg = arg - base` before it reads the config array. */
    private fun accessorBase(html: String, accessorName: String, arrayName: String): Int? {
        val pattern = Regex(
            """(?<![\w$])${Regex.escape(accessorName)}\s*=\s*function\s*\(\s*([A-Za-z_$][\w$]*)\s*""" +
                """(?:,\s*[A-Za-z_$][\w$]*\s*)?\)\s*\{\s*""" +
                """(?:\1\s*=\s*\1\s*-\s*(0x[0-9a-fA-F]+|\d+)\s*;)?""" +
                """[\s\S]{0,$ACCESSOR_BODY_WINDOW}?${Regex.escape(arrayName)}\s*\[\s*\1\s*]""",
        )
        val match = pattern.find(html) ?: return null
        return hexOrDecimal(match.groupValues[2].ifEmpty { "0" })
    }

    /** The page takes the `[0xN]` character of the seed and parses it as the compared byte index. */
    private fun comparisonOffset(html: String, seedVariable: String): Int? {
        val match = Regex(
            """parseInt\s*\(\s*(['"])0x\1\s*\+\s*${Regex.escape(seedVariable)}\s*\[\s*(0x[0-9a-fA-F]+|\d+)\s*]""",
        ).find(html) ?: return null
        return hexOrDecimal(match.groupValues[2])
    }

    private fun hexOrDecimal(literal: String): Int? =
        if (literal.startsWith("0x", ignoreCase = true)) {
            literal.substring(2).toIntOrNull(HEX_RADIX)
        } else {
            literal.toIntOrNull()
        }

    private data class RotationCall(val arrayName: String, val count: Int)

    private companion object {
        const val HEX_RADIX = 16
        const val ROTATION_BODY_WINDOW = 400
        const val ACCESSOR_BODY_WINDOW = 200

        // The brace is escaped because Android's ICU regex rejects a bare `}` that the JVM accepts.
        val ROTATION_CALL = Regex("""\}\s*\)?\s*\(\s*([A-Za-z_$][\w$]*)\s*,\s*(0x[0-9a-fA-F]+|\d+)\s*\)""")
        val ROTATION_STEP = Regex("""\[\s*['"]shift['"]\s*]\s*\(\s*\)""")
        val STRING_LITERAL = Regex("""'([^'\\]*)'|"([^"\\]*)\"""")
        val SEED_INIT = Regex(
            """(?<![\w$])(?:const|let|var)\s+([A-Za-z_$][\w$]*)\s*=""" +
                """\s*([A-Za-z_$][\w$]*)\s*\(\s*(['"]?)(0x[0-9a-fA-F]+|\d+)\3\s*\)""",
        )
        val SEED_PATTERN = Regex("[0-9a-fA-F]{32,}")
    }
}
