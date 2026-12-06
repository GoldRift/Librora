package com.goldrift.librora.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType

@Entity(
    tableName = "asset",
    foreignKeys = [
        ForeignKey(
            entity = Work::class,
            parentColumns = ["id"],
            childColumns = ["workId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("workId"),
        Index(value = ["contentKey"], unique = true),
    ],
)
data class Asset(
    @PrimaryKey val id: String,
    val workId: String,
    val mediaType: MediaType,
    val format: AssetFormat,
    val canonicalHashType: HashType,
    val canonicalHashValue: String?,
    val contentKey: String,
    val createdAt: Long,
    val updatedAt: Long,
    val fileMd5: String? = null,
    val fileSha256: String? = null,
    val sizeBytes: Long? = null,
    val durationSeconds: Long? = null,
    val bitrate: Int? = null,
    val localUri: String? = null,
    val localState: LocalState = LocalState.REMOTE,
)
