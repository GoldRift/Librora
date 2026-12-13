package com.goldrift.librora.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.goldrift.librora.core.model.SourceId
import kotlinx.coroutines.flow.Flow

@Dao
interface InstalledExtensionDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(extension: InstalledExtension)

    @Upsert
    suspend fun upsert(extension: InstalledExtension)

    @Query("DELETE FROM installed_extension WHERE sourceId = :sourceId")
    suspend fun deleteById(sourceId: SourceId)

    @Query("SELECT * FROM installed_extension WHERE sourceId = :sourceId")
    suspend fun getById(sourceId: SourceId): InstalledExtension?

    @Query("SELECT * FROM installed_extension ORDER BY sourceId")
    suspend fun getAll(): List<InstalledExtension>

    @Query("SELECT * FROM installed_extension ORDER BY sourceId")
    fun observeAll(): Flow<List<InstalledExtension>>

    @Query("UPDATE installed_extension SET remotelyDisabled = :disabled WHERE sourceId = :sourceId")
    suspend fun setRemotelyDisabled(sourceId: SourceId, disabled: Boolean)
}
