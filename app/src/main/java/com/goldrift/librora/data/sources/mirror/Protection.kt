package com.goldrift.librora.data.sources.mirror

import java.util.Locale

/**
 * Bot protection vendors that SLUM states on a mirror card. Mirrors sort by increasing
 * [difficultyRank]: NONE, the native DiamWall tier, DDoS-Guard, Cloudflare, and UNKNOWN last so
 * an unclassified mirror never outranks a vendor the page names. A rank is never inferred from
 * an HTTP status.
 */
enum class Protection(val difficultyRank: Int) {
    NONE(0),
    DIAMWALL(1),
    DDOS_GUARD(2),
    CLOUDFLARE(3),
    UNKNOWN(4),
    ;

    companion object {
        fun fromVendor(value: String?): Protection {
            val normalized = value?.trim()?.lowercase(Locale.ROOT) ?: return UNKNOWN
            return when {
                normalized.isEmpty() -> UNKNOWN
                normalized.contains("cloudflare") -> CLOUDFLARE
                normalized.contains("diamwall") -> DIAMWALL
                normalized.contains("ddos") || normalized.contains("ddos-guard") -> DDOS_GUARD
                else -> UNKNOWN
            }
        }
    }
}
