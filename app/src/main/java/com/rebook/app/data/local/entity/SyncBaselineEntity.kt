package com.rebook.app.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 3-Way SFTP sync baseline mapping each synced book's content hash to its last-known
 * relative path on both server and local storage. Used strictly for move/rename detection
 * without ever propagating deletions.
 */
@Entity(tableName = "sync_baselines")
data class SyncBaselineEntity(
    @PrimaryKey val contentHash: String,
    val quickHash: String = "",
    val relPath: String,
    val fileName: String,
    val fileSizeBytes: Long,
    val remoteMtimeSec: Long = 0L,
    val lastSyncedAt: Long = 0L
)
