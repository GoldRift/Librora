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
interface AssetDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(asset: Asset)

    @Upsert
    suspend fun upsert(asset: Asset)

    @Update
    suspend fun update(asset: Asset)

    @Delete
    suspend fun delete(asset: Asset)

    @Query("DELETE FROM asset WHERE id = :assetId")
    suspend fun deleteById(assetId: String)

    @Query("SELECT * FROM asset WHERE id = :assetId")
    suspend fun getById(assetId: String): Asset?

    @Query("SELECT * FROM asset")
    suspend fun getAll(): List<Asset>

    @Query("SELECT * FROM asset")
    fun observeAll(): Flow<List<Asset>>

    @Query("SELECT * FROM asset WHERE contentKey = :contentKey")
    suspend fun getByContentKey(contentKey: String): Asset?

    @Query("SELECT * FROM asset WHERE workId = :workId ORDER BY mediaType, format")
    suspend fun getByWorkId(workId: String): List<Asset>

    @Query("SELECT * FROM asset WHERE workId = :workId ORDER BY mediaType, format")
    fun observeByWorkId(workId: String): Flow<List<Asset>>
}
