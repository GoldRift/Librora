package com.goldrift.librora.core.database

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert

@Dao
interface TorBoxTorrentCacheDao {
    @Upsert
    suspend fun upsert(entry: TorBoxTorrentCache)

    @Query("SELECT * FROM torbox_torrent_cache WHERE infoHash = :infoHash")
    suspend fun getByInfoHash(infoHash: String): TorBoxTorrentCache?

    @Query("DELETE FROM torbox_torrent_cache WHERE infoHash = :infoHash")
    suspend fun deleteByInfoHash(infoHash: String)
}
