package com.goldrift.librora.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "tag",
    indices = [Index(value = ["name"], unique = true)],
)
data class Tag(
    @PrimaryKey val id: String,
    val name: String,
)

@Entity(
    tableName = "work_tag",
    primaryKeys = ["workId", "tagId"],
    foreignKeys = [
        ForeignKey(
            entity = Work::class,
            parentColumns = ["id"],
            childColumns = ["workId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = Tag::class,
            parentColumns = ["id"],
            childColumns = ["tagId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("workId"),
        Index("tagId"),
    ],
)
data class WorkTag(
    val workId: String,
    val tagId: String,
)
