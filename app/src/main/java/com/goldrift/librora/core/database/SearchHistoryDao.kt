package com.goldrift.librora.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface SearchHistoryDao {
    @Insert
    suspend fun insert(history: SearchHistory): Long

    @Query("SELECT * FROM search_history ORDER BY lastUsedAt DESC, id DESC")
    suspend fun getAll(): List<SearchHistory>

    @Query("SELECT * FROM search_history ORDER BY lastUsedAt DESC, id DESC LIMIT :limit")
    suspend fun getRecent(limit: Int): List<SearchHistory>

    @Query("DELETE FROM search_history")
    suspend fun clear()
}
