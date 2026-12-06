package com.goldrift.librora.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import com.goldrift.librora.core.model.SourceId
import kotlinx.coroutines.flow.Flow

@Dao
interface SourceStateDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(state: SourceState)

    @Upsert
    suspend fun upsert(state: SourceState)

    @Update
    suspend fun update(state: SourceState)

    @Query("DELETE FROM source_state WHERE sourceId = :sourceId")
    suspend fun deleteById(sourceId: SourceId)

    @Query("SELECT * FROM source_state WHERE sourceId = :sourceId")
    suspend fun getById(sourceId: SourceId): SourceState?

    @Query("SELECT * FROM source_state ORDER BY sourceId")
    suspend fun getAll(): List<SourceState>

    @Query("SELECT * FROM source_state ORDER BY sourceId")
    fun observeAll(): Flow<List<SourceState>>
}
