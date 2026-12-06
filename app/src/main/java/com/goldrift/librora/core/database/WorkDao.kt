package com.goldrift.librora.core.database

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface WorkDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(work: Work)

    @Upsert
    suspend fun upsert(work: Work)

    @Update
    suspend fun update(work: Work)

    @Delete
    suspend fun delete(work: Work)

    @Query("DELETE FROM work WHERE id = :workId")
    suspend fun deleteById(workId: String)

    @Query("SELECT * FROM work WHERE id = :workId")
    suspend fun getById(workId: String): Work?

    @Query("SELECT * FROM work ORDER BY COALESCE(sortTitle, title) COLLATE NOCASE, title COLLATE NOCASE")
    suspend fun getAll(): List<Work>

    @Query("SELECT * FROM work ORDER BY COALESCE(sortTitle, title) COLLATE NOCASE, title COLLATE NOCASE")
    fun observeAll(): Flow<List<Work>>
}
