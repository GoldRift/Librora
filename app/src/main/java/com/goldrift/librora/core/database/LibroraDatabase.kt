package com.goldrift.librora.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [
        Work::class,
        Asset::class,
        AssetSource::class,
        DownloadJob::class,
        Tag::class,
        WorkTag::class,
        SourceState::class,
        SearchHistory::class,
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

    abstract fun tagDao(): TagDao

    abstract fun sourceStateDao(): SourceStateDao

    abstract fun searchHistoryDao(): SearchHistoryDao

    companion object {
        const val VERSION = 1
        const val NAME = "librora.db"
    }
}
