package com.goldrift.librora.domain.library

import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.Tag
import com.goldrift.librora.core.database.TagDao
import com.goldrift.librora.core.database.WorkTag
import com.goldrift.librora.core.security.Redactor
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LibraryTags @Inject constructor(database: LibroraDatabase) {
    private val tagDao: TagDao = database.tagDao()

    suspend fun getOrCreateTag(name: String): Tag? {
        val trimmed = Redactor.redactText(name.trim())
        if (trimmed.isEmpty()) return null
        // The unique index on name is binary-collated, so "Fiction" and "fiction" would be
        // distinct rows; reuse is matched case-insensitively against getAll() instead.
        tagDao.getAll().firstOrNull { it.name.equals(trimmed, ignoreCase = true) }?.let { return it }
        val tag = Tag(id = UUID.randomUUID().toString(), name = trimmed)
        tagDao.insert(tag)
        return tag
    }

    suspend fun assignTag(workId: String, tagId: String) {
        tagDao.addToWork(WorkTag(workId = workId, tagId = tagId))
    }

    suspend fun removeTag(workId: String, tagId: String) {
        tagDao.removeFromWork(workId, tagId)
    }

    suspend fun usedTags(): List<Tag> {
        val usedIds = tagDao.getAllWorkTags().map { it.tagId }.toSet()
        return tagDao.getAll().filter { it.id in usedIds }
    }
}
