package com.goldrift.librora.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.goldrift.librora.core.model.SourceId

@Entity(tableName = "installed_extension")
data class InstalledExtension(
    @PrimaryKey val sourceId: SourceId,
    val name: String,
    val version: String,
    val apiVersion: Int,
    val origin: String,
    val signerFingerprint: String?,
    val manifestJson: String,
    val installedAt: Long,
    val remotelyDisabled: Boolean = false,
)
