package com.goldrift.librora.domain.library

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.Work
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val TAG_NOW = 1_700_000_000_000L
private const val TAG_WORK_ID = "work-tags-1"

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LibraryTagsTest {
    private lateinit var database: LibroraDatabase
    private lateinit var libraryTags: LibraryTags

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, LibroraDatabase::class.java).build()
        libraryTags = LibraryTags(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun getOrCreateTagTrimsAndReusesCaseInsensitively() = runBlocking {
        val first = libraryTags.getOrCreateTag(" Fiction ")
        assertNotNull(first)
        assertEquals("Fiction", first!!.name)

        val second = libraryTags.getOrCreateTag("fiction")
        assertNotNull(second)
        assertEquals(first.id, second!!.id)
        assertEquals(1, database.tagDao().getAll().size)
    }

    @Test
    fun getOrCreateTagRedactsSecretsFromTheName() = runBlocking {
        val tag = libraryTags.getOrCreateTag("Fiction Bearer SECRETB https://x.test/b?token=SECRET1")

        assertNotNull(tag)
        assertEquals("Fiction Bearer [redacted] https://x.test/b?token=[redacted]", tag!!.name)
        assertEquals(
            "Fiction Bearer [redacted] https://x.test/b?token=[redacted]",
            database.tagDao().getAll().single().name,
        )
    }

    @Test
    fun getOrCreateTagBlankWritesNothing() = runBlocking {
        assertNull(libraryTags.getOrCreateTag("   "))
        assertNull(libraryTags.getOrCreateTag(""))
        assertTrue(database.tagDao().getAll().isEmpty())
    }

    @Test
    fun assignTagIsIdempotentAndRemoveTagRemovesTheAssignment() = runBlocking {
        seedWork()
        val tag = libraryTags.getOrCreateTag("Fiction")!!

        libraryTags.assignTag(TAG_WORK_ID, tag.id)
        libraryTags.assignTag(TAG_WORK_ID, tag.id)
        assertEquals(1, database.tagDao().getAllWorkTags().size)

        libraryTags.removeTag(TAG_WORK_ID, tag.id)
        assertTrue(database.tagDao().getAllWorkTags().isEmpty())
    }

    @Test
    fun usedTagsOnlyListsTagsWithAnAssignmentWhileTheRowSurvives() = runBlocking {
        seedWork()
        val tag = libraryTags.getOrCreateTag("Fiction")!!

        assertTrue(libraryTags.usedTags().isEmpty())

        libraryTags.assignTag(TAG_WORK_ID, tag.id)
        assertEquals(listOf(tag.id), libraryTags.usedTags().map { it.id })

        libraryTags.removeTag(TAG_WORK_ID, tag.id)
        assertTrue(libraryTags.usedTags().isEmpty())
        assertNotNull(database.tagDao().getById(tag.id))
    }

    private suspend fun seedWork() {
        database.workDao().insert(
            Work(id = TAG_WORK_ID, title = "Dune", createdAt = TAG_NOW, updatedAt = TAG_NOW),
        )
    }
}
