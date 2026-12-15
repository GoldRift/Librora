package com.goldrift.librora.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

@Database(
    entities = [
        Work::class,
        Asset::class,
        AssetSource::class,
        DownloadJob::class,
        SourceState::class,
        SearchHistory::class,
        TorBoxTorrentCache::class,
        InstalledExtension::class,
    ],
    version = LibroraDatabase.VERSION,
    exportSchema = true,
)
@TypeConverters(LibroraTypeConverters::class)
abstract class LibroraDatabase : RoomDatabase() {
    abstract fun workDao(): WorkDao

    abstract fun assetDao(): AssetDao

    abstract fun assetSourceDao(): AssetSourceDao

    abstract fun downloadJobDao(): DownloadJobDao

    abstract fun sourceStateDao(): SourceStateDao

    abstract fun searchHistoryDao(): SearchHistoryDao

    abstract fun torBoxTorrentCacheDao(): TorBoxTorrentCacheDao

    abstract fun installedExtensionDao(): InstalledExtensionDao

    companion object {
        const val VERSION = 4
        const val NAME = "librora.db"

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "CREATE TABLE IF NOT EXISTS `torbox_torrent_cache` (`infoHash` TEXT NOT NULL, " +
                        "`torrentId` INTEGER NOT NULL, `state` TEXT NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`infoHash`))",
                )
                connection.execSQL(
                    "ALTER TABLE `download_job` ADD COLUMN `torboxQueuedId` INTEGER",
                )
                connection.execSQL(
                    "ALTER TABLE `download_job` ADD COLUMN `torboxActiveDownloads` INTEGER",
                )
                connection.execSQL(
                    "ALTER TABLE `download_job` ADD COLUMN `torboxActiveLimit` INTEGER",
                )
            }
        }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "CREATE TABLE IF NOT EXISTS `installed_extension` (`sourceId` TEXT NOT NULL, " +
                        "`name` TEXT NOT NULL, `version` TEXT NOT NULL, " +
                        "`apiVersion` INTEGER NOT NULL, `origin` TEXT NOT NULL, " +
                        "`signerFingerprint` TEXT, `manifestJson` TEXT NOT NULL, " +
                        "`installedAt` INTEGER NOT NULL, `remotelyDisabled` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`sourceId`))",
                )
            }
        }

        // Tags are gone from the product; the tables go so no dead schema stays in backups or scans.
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("DROP TABLE IF EXISTS `work_tag`")
                connection.execSQL("DROP TABLE IF EXISTS `tag`")
            }
        }
    }
}
