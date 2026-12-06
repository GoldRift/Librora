package com.goldrift.librora.core.model

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

object MagnetUri {
    private val INFO_HASH_PATTERN = Regex("^[0-9a-f]{40}$")

    /**
     * magnet:?xt=urn:btih:<hash>&dn=<encoded title>; null when the hash is not a 40-hex BTIH.
     *
     * The title is encoded for UTF-8 with spaces as `%20`, so `&`, `+`, `/`, `#`, quotes and
     * non-ASCII stay unambiguous inside the `dn` parameter.
     */
    fun btih(infoHash: String, title: String): String? {
        val hash = infoHash.trim().lowercase(Locale.ROOT)
        if (!INFO_HASH_PATTERN.matches(hash)) return null

        val encodedTitle = URLEncoder.encode(title, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
        return "magnet:?xt=urn:btih:$hash&dn=$encodedTitle"
    }
}
