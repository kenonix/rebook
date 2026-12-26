package com.rebook.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.rebook.app.data.local.entity.SyncBaselineEntity

@Dao
interface SyncBaselineDao {
    @Query("SELECT * FROM sync_baselines")
    suspend fun getAllBaselines(): List<SyncBaselineEntity>

    @Query("SELECT * FROM sync_baselines WHERE contentHash = :contentHash LIMIT 1")
    suspend fun getByContentHash(contentHash: String): SyncBaselineEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBaseline(baseline: SyncBaselineEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBaselines(baselines: List<SyncBaselineEntity>)
}
