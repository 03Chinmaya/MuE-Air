package com.mue.core.datastore

import com.mue.core.database.QuickPicksDao
import com.mue.core.database.QuickPicksEntity
import com.mue.core.model.Track
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class QuickPicksRepository @Inject constructor(
    private val quickPicksDao: QuickPicksDao
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = false
    }

    fun observe(): Flow<List<Track>> =
        quickPicksDao.observe().map { entities ->
            entities.mapNotNull { entity ->
                runCatching { json.decodeFromString<Track>(entity.trackJson) }.getOrNull()
            }
        }

    suspend fun onTap(track: Track) {
        val now = System.currentTimeMillis()
        quickPicksDao.upsert(
            QuickPicksEntity(
                trackId = track.id,
                trackJson = json.encodeToString(track),
                lastTappedAt = now,
                source = "manual"
            )
        )
    }

    suspend fun mergeServerPicks(remote: List<Track>, source: String = "home") {
        if (remote.isEmpty()) return
        // Preserve existing LRU timestamps for already-cached tracks; insert new ones at tail in order
        val tailBase = 1_000_000L
        val entities = remote.take(20).mapIndexed { idx, track ->
            QuickPicksEntity(
                trackId = track.id,
                trackJson = json.encodeToString(track),
                lastTappedAt = tailBase - idx,
                source = source
            )
        }
        quickPicksDao.insertIgnore(entities)
    }

    suspend fun pruneOld() {
        val cutoff = System.currentTimeMillis() - (30L * 24L * 60L * 60L * 1000L)
        quickPicksDao.deleteOlderThan(cutoff)
    }
}
