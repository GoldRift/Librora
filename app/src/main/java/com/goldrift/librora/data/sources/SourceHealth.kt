package com.goldrift.librora.data.sources

import com.goldrift.librora.core.database.SourceState

enum class SourceHealth(val storageValue: String) {
    UNKNOWN("UNKNOWN"),
    HEALTHY("HEALTHY"),
    DEGRADED("DEGRADED"),
    BLOCKED("BLOCKED"),
    ;

    companion object {
        fun fromStorageValue(value: String): SourceHealth =
            entries.firstOrNull { it.storageValue == value } ?: UNKNOWN
    }
}

val SourceState.healthStatus: SourceHealth
    get() = SourceHealth.fromStorageValue(health)
