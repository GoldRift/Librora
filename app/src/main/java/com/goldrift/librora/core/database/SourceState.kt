package com.goldrift.librora.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.goldrift.librora.core.model.SourceId

@Entity(tableName = "source_state")
data class SourceState(
    @PrimaryKey val sourceId: SourceId,
    val enabled: Boolean = true,
    val health: String = UNKNOWN_HEALTH,
    val lastError: String? = null,
    val lastSuccess: Long? = null,
    val parserVersion: String? = null,
) {
    companion object {
        const val UNKNOWN_HEALTH = "UNKNOWN"
    }
}
