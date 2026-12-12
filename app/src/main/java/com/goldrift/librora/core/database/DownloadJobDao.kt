package com.goldrift.librora.core.database

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import com.goldrift.librora.core.model.DownloadState
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadJobDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(job: DownloadJob)

    @Upsert
    suspend fun upsert(job: DownloadJob)

    @Update
    suspend fun update(job: DownloadJob)

    @Delete
    suspend fun delete(job: DownloadJob)

    @Query("DELETE FROM download_job WHERE id = :jobId")
    suspend fun deleteById(jobId: String)

    @Query("DELETE FROM download_job WHERE state = :state")
    suspend fun deleteByState(state: DownloadState)

    @Query("SELECT * FROM download_job WHERE id = :jobId")
    suspend fun getById(jobId: String): DownloadJob?

    @Query("SELECT * FROM download_job WHERE assetId = :assetId ORDER BY createdAt DESC")
    suspend fun getByAssetId(assetId: String): List<DownloadJob>

    @Query("SELECT * FROM download_job WHERE state = :state ORDER BY createdAt ASC")
    suspend fun getByState(state: DownloadState): List<DownloadJob>

    @Query("SELECT * FROM download_job ORDER BY createdAt DESC")
    suspend fun getAll(): List<DownloadJob>

    @Query("SELECT * FROM download_job ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadJob>>

    @Query("SELECT * FROM download_job WHERE state = :state ORDER BY createdAt ASC")
    fun observeByState(state: DownloadState): Flow<List<DownloadJob>>
}
