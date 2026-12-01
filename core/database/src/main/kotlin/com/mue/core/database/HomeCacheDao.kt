package com.mue.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface HomeCacheDao {
    @Query("SELECT * FROM home_cache ORDER BY position ASC")
    fun observeAll(): Flow<List<HomeCacheEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<HomeCacheEntity>)

    @Query("DELETE FROM home_cache WHERE fetchedAt < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long)

    @Query("DELETE FROM home_cache WHERE expiresAt < :nowMs")
    suspend fun deleteExpired(nowMs: Long)

    @Query("DELETE FROM home_cache")
    suspend fun clear()

    @Transaction
    suspend fun replaceAll(items: List<HomeCacheEntity>) {
        clear()
        if (items.isNotEmpty()) {
            upsertAll(items)
        }
    }

    @Query("SELECT MAX(fetchedAt) FROM home_cache")
    suspend fun lastFetchedAt(): Long?

    @Query(
        "SELECT * FROM playback_history " +
            "WHERE completionPercentage BETWEEN 20 AND 95 " +
            "AND playedAt >= :minPlayedAt " +
            "ORDER BY playedAt DESC LIMIT 50"
    )
    fun observeContinueCandidates(minPlayedAt: Long): Flow<List<PlaybackHistoryEntity>>
}
