package com.goldrift.librora.core.database

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface TagDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(tag: Tag)

    @Upsert
    suspend fun upsert(tag: Tag)

    @Delete
    suspend fun delete(tag: Tag)

    @Query("DELETE FROM tag WHERE id = :tagId")
    suspend fun deleteById(tagId: String)

    @Query("SELECT * FROM tag WHERE id = :tagId")
    suspend fun getById(tagId: String): Tag?

    @Query("SELECT * FROM tag WHERE name = :name")
    suspend fun getByName(name: String): Tag?

    @Query("SELECT * FROM tag ORDER BY name COLLATE NOCASE")
    suspend fun getAll(): List<Tag>

    @Query("SELECT * FROM tag ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<Tag>>

    @Query("SELECT * FROM work_tag ORDER BY workId, tagId")
    suspend fun getAllWorkTags(): List<WorkTag>

    @Query("SELECT * FROM work_tag ORDER BY workId, tagId")
    fun observeAllWorkTags(): Flow<List<WorkTag>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addToWork(workTag: WorkTag)

    @Query("DELETE FROM work_tag WHERE workId = :workId AND tagId = :tagId")
    suspend fun removeFromWork(workId: String, tagId: String)

    @Query(
        """
        SELECT tag.* FROM tag
        INNER JOIN work_tag ON work_tag.tagId = tag.id
        WHERE work_tag.workId = :workId
        ORDER BY tag.name COLLATE NOCASE
        """,
    )
    suspend fun getTagsForWork(workId: String): List<Tag>

    @Query(
        """
        SELECT tag.* FROM tag
        INNER JOIN work_tag ON work_tag.tagId = tag.id
        WHERE work_tag.workId = :workId
        ORDER BY tag.name COLLATE NOCASE
        """,
    )
    fun observeTagsForWork(workId: String): Flow<List<Tag>>
}
