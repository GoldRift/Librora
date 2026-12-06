package com.goldrift.librora.core.database

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class TorBoxTorrentCacheTest {
    private lateinit var database: LibroraDatabase

    @Before
    fun openDatabase() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LibroraDatabase::class.java,
        ).build()
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun anEntryRoundTripsAndOneHashKeepsOneRow() = runBlocking {
        val dao = database.torBoxTorrentCacheDao()
        val entry = TorBoxTorrentCache(
            infoHash = HASH,
            torrentId = 42L,
            state = "downloading",
            updatedAt = 1_000L,
        )

        dao.upsert(entry)
        assertEquals(entry, dao.getByInfoHash(HASH))

        dao.upsert(entry.copy(torrentId = 43L, state = "completed", updatedAt = 2_000L))
        assertEquals(
            TorBoxTorrentCache(infoHash = HASH, torrentId = 43L, state = "completed", updatedAt = 2_000L),
            dao.getByInfoHash(HASH),
        )
    }

    @Test
    fun deletingAnEntryLeavesNoRow() = runBlocking {
        val dao = database.torBoxTorrentCacheDao()
        dao.upsert(TorBoxTorrentCache(infoHash = HASH, torrentId = 42L, state = "downloading", updatedAt = 1_000L))

        dao.deleteByInfoHash(HASH)

        assertNull(dao.getByInfoHash(HASH))
    }

    private companion object {
        const val HASH = "0123456789abcdef0123456789abcdef01234567"
    }
}
