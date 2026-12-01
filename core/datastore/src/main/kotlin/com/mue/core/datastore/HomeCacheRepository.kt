package com.mue.core.datastore

import android.util.Log
import com.mue.core.database.HomeCacheDao
import com.mue.core.database.HomeCacheEntity
import com.mue.core.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

data class CachedHomeSection(
    val id: String,
    val title: String,
    val items: List<Track>,
    val type: String,
    val position: Int,
    val fetchedAt: Long,
    val expiresAt: Long
)

@Singleton
class HomeCacheRepository @Inject constructor(
    private val homeCacheDao: HomeCacheDao
) {
    companion object {
        private const val TAG = "HomeCacheRepo"
        const val DEFAULT_TTL_MS = 24L * 3600L * 1000L
        const val TRENDING_TTL_MS = 12L * 3600L * 1000L
        const val RETENTION_48H_MS = 48L * 3600L * 1000L
        const val MAX_SECTIONS = 6
        const val MAX_TOTAL_TRACKS = 200
        private val EXCLUDED_SECTIONS = setOf(
            "quick_picks",
            "imported_playlists",
            "continue_listening"
        )
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = false
    }

    val cachedSections: Flow<List<CachedHomeSection>> =
        homeCacheDao.observeAll()
            .map { entities ->
                entities.mapNotNull { entity ->
                    val tracks = runCatching {
                        json.decodeFromString<List<Track>>(entity.tracksJson)
                    }.getOrNull() ?: return@mapNotNull null
                    if (tracks.isEmpty()) return@mapNotNull null
                    CachedHomeSection(
                        id = entity.sectionId,
                        title = entity.title,
                        items = tracks,
                        type = entity.type,
                        position = entity.position,
                        fetchedAt = entity.fetchedAt,
                        expiresAt = entity.expiresAt
                    )
                }
            }
            .flowOn(Dispatchers.IO)

    suspend fun writeSections(
        sections: List<CachedHomeSection>,
        perSectionTtl: Map<String, Long> = emptyMap(),
        nowMs: Long = System.currentTimeMillis()
    ) = withContext(Dispatchers.IO) {
        val eligible = sections
            .filter { it.id !in EXCLUDED_SECTIONS && it.items.isNotEmpty() }
            .sortedBy { it.position }
            .take(MAX_SECTIONS)

        // Cap total tracks at MAX_TOTAL_TRACKS (200), keeping earlier positions intact and trimming tail sections.
        var remainingBudget = MAX_TOTAL_TRACKS
        val cappedEntities = mutableListOf<HomeCacheEntity>()
        for ((index, sec) in eligible.withIndex()) {
            if (remainingBudget <= 0) break
            val itemsToStore = if (sec.items.size <= remainingBudget) {
                sec.items
            } else {
                sec.items.take(remainingBudget)
            }
            remainingBudget -= itemsToStore.size

            val ttlMs = perSectionTtl[sec.id]
                ?: if (sec.id == "trending_feed") TRENDING_TTL_MS else DEFAULT_TTL_MS
            val fetchedAt = if (sec.fetchedAt > 0L) sec.fetchedAt else nowMs
            val expiresAt = fetchedAt + ttlMs

            cappedEntities.add(
                HomeCacheEntity(
                    sectionId = sec.id,
                    title = sec.title,
                    type = sec.type,
                    position = index,
                    tracksJson = json.encodeToString(itemsToStore),
                    fetchedAt = fetchedAt,
                    expiresAt = expiresAt
                )
            )
        }

        homeCacheDao.replaceAll(cappedEntities)
        val totalTracks = MAX_TOTAL_TRACKS - remainingBudget
        runCatching {
            Log.d(TAG, "writeSections sections=${cappedEntities.size} totalTracks=$totalTracks")
        }
    }

    suspend fun clearStale(nowMs: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        homeCacheDao.deleteExpired(nowMs)
    }

    suspend fun purgeOlderThan48h(nowMs: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        homeCacheDao.deleteOlderThan(nowMs - RETENTION_48H_MS)
    }

    suspend fun lastFetchedAt(): Long? = withContext(Dispatchers.IO) {
        homeCacheDao.lastFetchedAt()
    }
}
