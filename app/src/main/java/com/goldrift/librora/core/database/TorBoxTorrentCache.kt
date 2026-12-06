package com.goldrift.librora.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * The BTIH to TorBox torrent id cache that keeps a create from walking every mylist page.
 * [state] is the last TorBox state seen for [torrentId], so a failed torrent is never reused;
 * the row is deleted whenever the torrent is deleted or reported as failed.
 */
@Entity(tableName = "torbox_torrent_cache")
data class TorBoxTorrentCache(
    @PrimaryKey val infoHash: String,
    val torrentId: Long,
    val state: String,
    val updatedAt: Long,
)
