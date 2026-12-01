package com.mue.core.database

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "quick_picks_cache")
data class QuickPicksEntity(
    @PrimaryKey val trackId: String,
    val trackJson: String,
    val lastTappedAt: Long,
    val source: String = "home"
)

@Dao
interface QuickPicksDao {
    @Query("SELECT * FROM quick_picks_cache ORDER BY lastTappedAt DESC LIMIT 20")
    fun observe(): Flow<List<QuickPicksEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: QuickPicksEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(items: List<QuickPicksEntity>)

    @Query("UPDATE quick_picks_cache SET lastTappedAt = :ts WHERE trackId = :trackId")
    suspend fun touch(trackId: String, ts: Long)

    @Query("DELETE FROM quick_picks_cache WHERE lastTappedAt < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long)
}
