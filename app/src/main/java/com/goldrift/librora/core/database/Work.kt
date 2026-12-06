package com.goldrift.librora.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "work")
data class Work(
    @PrimaryKey val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val sortTitle: String? = null,
    val author: String? = null,
    val narrator: String? = null,
    val description: String? = null,
    val coverUrl: String? = null,
    val language: String? = null,
    val year: Int? = null,
    val publisher: String? = null,
    val metadataJson: String? = null,
    val metadataSource: String? = null,
)
