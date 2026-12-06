package com.goldrift.librora.data.sources.mirror

import java.util.Locale

/**
 * Sort order for catalogue output. A lower rank is offered first; DOWN is filtered out
 * before ordering, so its rank only keeps the enum complete.
 */
enum class SlumStatus(val rank: Int) {
    UP(0),
    PROTECTED(1),
    DEGRADED(2),
    UNKNOWN(3),
    DOWN(4),
    ;

    companion object {
        fun fromPage(value: String?): SlumStatus? {
            val normalized = value?.trim()?.uppercase(Locale.ROOT) ?: return null
            return entries.firstOrNull { it.name == normalized }
        }
    }
}
