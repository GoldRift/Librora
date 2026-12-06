package com.goldrift.librora.core.database

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.gson.JsonParser
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LibroraDatabaseMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun deleteDatabase() {
        context.deleteDatabase(DATABASE_NAME)
    }

    @Test
    fun migratingFromOneToTwoKeepsRowsAndAddsTheTorBoxCache() = runBlocking {
        createVersionOneDatabase()

        val database = Room.databaseBuilder(context, LibroraDatabase::class.java, DATABASE_NAME)
            .addMigrations(LibroraDatabase.MIGRATION_1_2)
            .build()
        try {
            assertEquals("Dune", database.workDao().getById(WORK_ID)?.title)
            assertEquals(ASSET_KEY, database.assetDao().getById(ASSET_ID)?.contentKey)

            // The row survived the added columns, and the new cache table is usable straight away.
            val job = database.downloadJobDao().getById(JOB_ID)
            assertEquals("TORBOX_DOWNLOADING", job?.state?.storageValue)
            assertNull(job?.torboxQueuedId)
            val entry = TorBoxTorrentCache(
                infoHash = INFO_HASH,
                torrentId = 42L,
                state = "downloading",
                updatedAt = 3_000L,
            )
            database.torBoxTorrentCacheDao().upsert(entry)
            assertEquals(entry, database.torBoxTorrentCacheDao().getByInfoHash(INFO_HASH))
        } finally {
            database.close()
        }
    }

    /** Builds the version 1 schema from Room's own exported schema file, then seeds two rows. */
    private fun createVersionOneDatabase() {
        context.deleteDatabase(DATABASE_NAME)
        val file = context.getDatabasePath(DATABASE_NAME)
        file.parentFile?.mkdirs()
        val sqlite = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            val entities = JsonParser.parseString(SCHEMA_FILE.readText()).asJsonObject
                .getAsJsonObject("database")
                .getAsJsonArray("entities")
            for (element in entities) {
                val entity = element.asJsonObject
                val table = entity.get("tableName").asString
                sqlite.execSQL(entity.get("createSql").asString.replace(TABLE_NAME_PLACEHOLDER, table))
                entity.get("indices")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { index ->
                    sqlite.execSQL(
                        index.asJsonObject.get("createSql").asString
                            .replace(TABLE_NAME_PLACEHOLDER, table),
                    )
                }
            }
            sqlite.execSQL(
                "INSERT INTO work (id, title, createdAt, updatedAt) VALUES " +
                    "('$WORK_ID', 'Dune', 1000, 2000)",
            )
            sqlite.execSQL(
                "INSERT INTO asset (id, workId, mediaType, format, canonicalHashType, " +
                    "canonicalHashValue, contentKey, createdAt, updatedAt, localState) VALUES " +
                    "('$ASSET_ID', '$WORK_ID', 'AUDIOBOOK', 'M4B', 'BTIH', '$INFO_HASH', " +
                    "'$ASSET_KEY', 1000, 2000, 'REMOTE')",
            )
            sqlite.execSQL(
                "INSERT INTO download_job (id, assetId, kind, createdAt, updatedAt, state, " +
                    "progress, attempts, torboxTorrentId) VALUES " +
                    "('$JOB_ID', '$ASSET_ID', 'TORBOX', 1000, 2000, 'TORBOX_DOWNLOADING', 0.5, 0, 42)",
            )
            sqlite.version = 1
        } finally {
            sqlite.close()
        }
    }

    private companion object {
        const val DATABASE_NAME = "migration-test.db"
        const val TABLE_NAME_PLACEHOLDER = "\${TABLE_NAME}"
        const val WORK_ID = "work-1"
        const val ASSET_ID = "asset-1"
        const val JOB_ID = "job-1"
        const val INFO_HASH = "0123456789abcdef0123456789abcdef01234567"
        const val ASSET_KEY = "AUDIOBOOK:BTIH:$INFO_HASH"

        // Unit tests run with the module directory as the working directory.
        val SCHEMA_FILE = File("schemas/com.goldrift.librora.core.database.LibroraDatabase/1.json")
    }
}
