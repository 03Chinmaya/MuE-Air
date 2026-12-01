package com.mue.core.datastore

import com.mue.core.database.HomeCacheDao
import com.mue.core.database.HomeCacheEntity
import com.mue.core.database.PlaybackHistoryEntity
import com.mue.core.model.ProviderId
import com.mue.core.model.Track
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private class FakeHomeCacheDao : HomeCacheDao {
    private val rows = MutableStateFlow<List<HomeCacheEntity>>(emptyList())
    val continueRows = MutableStateFlow<List<PlaybackHistoryEntity>>(emptyList())

    override fun observeAll(): Flow<List<HomeCacheEntity>> =
        rows.map { it.sortedBy { row -> row.position } }

    override suspend fun upsertAll(items: List<HomeCacheEntity>) {
        val byId = rows.value.associateBy { it.sectionId }.toMutableMap()
        items.forEach { byId[it.sectionId] = it }
        rows.value = byId.values.toList()
    }

    override suspend fun deleteOlderThan(cutoffMs: Long) {
        rows.value = rows.value.filter { it.fetchedAt >= cutoffMs }
    }

    override suspend fun deleteExpired(nowMs: Long) {
        rows.value = rows.value.filter { it.expiresAt >= nowMs }
    }

    override suspend fun clear() {
        rows.value = emptyList()
    }

    override suspend fun lastFetchedAt(): Long? = rows.value.maxOfOrNull { it.fetchedAt }

    override fun observeContinueCandidates(minPlayedAt: Long): Flow<List<PlaybackHistoryEntity>> =
        continueRows.map { list ->
            list.filter { it.completionPercentage in 20..95 && it.playedAt >= minPlayedAt }
                .sortedByDescending { it.playedAt }
                .take(50)
        }

    fun snapshot(): List<HomeCacheEntity> = rows.value.sortedBy { it.position }
}

class HomeCacheRepositoryTest {

    private fun track(id: String) = Track(
        id = id,
        title = "Title $id",
        artist = "Artist $id",
        album = "Album",
        artworkUrl = "",
        durationMs = 180_000L,
        provider = ProviderId.YOUTUBE_MUSIC
    )

    private fun section(id: String, pos: Int, count: Int, fetchedAt: Long = 1_000_000L) =
        CachedHomeSection(
            id = id,
            title = id,
            items = (1..count).map { track("${id}_$it") },
            type = "CAROUSEL",
            position = pos,
            fetchedAt = fetchedAt,
            expiresAt = fetchedAt
        )

    @Test
    fun `writeSections excludes local sections and sets 12h trending vs 24h others`() = runBlocking {
        val dao = FakeHomeCacheDao()
        val repo = HomeCacheRepository(dao)
        val now = 1_000_000L

        repo.writeSections(
            listOf(
                section("continue_listening", 0, 3, now),
                section("quick_picks", 1, 5, now),
                section("imported_playlists", 2, 2, now),
                section("trending_feed", 3, 4, now),
                section("new_releases", 4, 4, now)
            ),
            nowMs = now
        )

        val stored = dao.snapshot()
        assertEquals(listOf("trending_feed", "new_releases"), stored.map { it.sectionId })
        assertEquals(now + HomeCacheRepository.TRENDING_TTL_MS, stored[0].expiresAt)
        assertEquals(now + HomeCacheRepository.DEFAULT_TTL_MS, stored[1].expiresAt)

        val decoded = repo.cachedSections.first()
        assertEquals(2, decoded.size)
        assertEquals(4, decoded[0].items.size)
    }

    @Test
    fun `writeSections caps total tracks at 200 and rows at 6`() = runBlocking {
        val dao = FakeHomeCacheDao()
        val repo = HomeCacheRepository(dao)
        val now = 2_000_000L

        // 7 sections x 50 tracks = 350 tracks -> should cap at 200 tracks (4 x 50) and <= 6 rows
        val sections = (0 until 7).map { i -> section("sec_$i", i, 50, now) }
        repo.writeSections(sections, nowMs = now)

        val decoded = repo.cachedSections.first()
        assertTrue(decoded.size <= HomeCacheRepository.MAX_SECTIONS)
        val totalTracks = decoded.sumOf { it.items.size }
        assertEquals(HomeCacheRepository.MAX_TOTAL_TRACKS, totalTracks)
    }

    @Test
    fun `purgeOlderThan48h deletes old rows and keeps fresh rows`() = runBlocking {
        val dao = FakeHomeCacheDao()
        val repo = HomeCacheRepository(dao)
        val now = 10_000_000_000L
        val oldTime = now - HomeCacheRepository.RETENTION_48H_MS - 1_000L

        dao.upsertAll(
            listOf(
                HomeCacheEntity("old_sec", "Old", "CAROUSEL", 0, "[]", oldTime, oldTime + 1000L),
                HomeCacheEntity("fresh_sec", "Fresh", "CAROUSEL", 1, "[]", now - 1000L, now + 1000L)
            )
        )
        repo.purgeOlderThan48h(nowMs = now)

        assertEquals(listOf("fresh_sec"), dao.snapshot().map { it.sectionId })
    }

    @Test
    fun `ContinueListeningRepository dedupes by providerTrackId and caps at 10`() = runBlocking {
        val dao = FakeHomeCacheDao()
        val repo = ContinueListeningRepository(dao)
        val now = 5_000_000_000L

        val history = (1..15).map { idx ->
            PlaybackHistoryEntity(
                id = "h_$idx",
                provider = ProviderId.YOUTUBE_MUSIC.name,
                providerTrackId = if (idx <= 2) "dup_track" else "track_$idx",
                title = "Song $idx",
                artist = "Artist",
                playedAt = now - idx * 1000L,
                completionPercentage = 35
            )
        }
        dao.continueRows.value = history

        val result = repo.observeContinue(nowMs = now).first()
        assertEquals(10, result.size)
        assertEquals(1, result.count { it.id == "dup_track" })
    }
}
