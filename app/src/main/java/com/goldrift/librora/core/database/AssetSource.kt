package com.goldrift.librora.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.SourceId

@Entity(
    tableName = "asset_source",
    foreignKeys = [
        ForeignKey(
            entity = Asset::class,
            parentColumns = ["id"],
            childColumns = ["assetId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("assetId"),
        Index(value = ["assetId", "sourceId", "sourceRef"], unique = true),
    ],
)
data class AssetSource(
    @PrimaryKey val id: String,
    val assetId: String,
    val sourceId: SourceId,
    val sourceRef: String,
    val hashType: HashType,
    val firstSeenAt: Long,
    val lastSeenAt: Long,
    val sourceUrl: String? = null,
    val hashValue: String? = null,
    val isPrimary: Boolean = false,
)
