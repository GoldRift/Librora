package com.goldrift.librora.core.database

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import com.goldrift.librora.core.model.SourceId
import kotlinx.coroutines.flow.Flow

@Dao
interface AssetSourceDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(source: AssetSource)

    @Upsert
    suspend fun upsert(source: AssetSource)

    @Update
    suspend fun update(source: AssetSource)

    @Delete
    suspend fun delete(source: AssetSource)

    @Query("DELETE FROM asset_source WHERE id = :sourceRowId")
    suspend fun deleteById(sourceRowId: String)

    @Query("SELECT * FROM asset_source WHERE id = :sourceRowId")
    suspend fun getById(sourceRowId: String): AssetSource?

    @Query(
        """
        SELECT * FROM asset_source
        WHERE assetId = :assetId AND sourceId = :sourceId AND sourceRef = :sourceRef
        LIMIT 1
        """,
    )
    suspend fun find(assetId: String, sourceId: SourceId, sourceRef: String): AssetSource?

    @Query("SELECT * FROM asset_source WHERE assetId = :assetId ORDER BY isPrimary DESC, firstSeenAt")
    suspend fun getByAssetId(assetId: String): List<AssetSource>

    @Query("SELECT * FROM asset_source WHERE assetId = :assetId ORDER BY isPrimary DESC, firstSeenAt")
    fun observeByAssetId(assetId: String): Flow<List<AssetSource>>

    @Query("SELECT * FROM asset_source ORDER BY isPrimary DESC, firstSeenAt")
    fun observeAll(): Flow<List<AssetSource>>

    @Query("SELECT * FROM asset_source ORDER BY isPrimary DESC, firstSeenAt")
    suspend fun getAll(): List<AssetSource>
}
