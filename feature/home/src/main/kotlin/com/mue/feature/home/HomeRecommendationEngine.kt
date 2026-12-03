package com.mue.feature.home

import android.util.Log
import com.mue.core.database.LibraryDao
import com.mue.core.database.SongDao
import com.mue.core.database.toDomain
import com.mue.core.model.ProviderId
import com.mue.core.model.Track
import com.mue.core.providers.ContentQualityFilter
import kotlinx.coroutines.flow.firstOrNull
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

@Singleton
class HomeRecommendationEngine @Inject constructor(
    private val libraryDao: LibraryDao,
    private val songDao: SongDao
) {
    companion object {
        private const val TAG = "HomeRecoEngine"
        private const val EPSILON = 0.15f // 15% exploration probability
    }

    private fun getTimePartition(timestampMs: Long): Int {
        val calendar = java.util.Calendar.getInstance().apply { timeInMillis = timestampMs }
        val hour = calendar.get(java.util.Calendar.HOUR_OF_DAY)
        return when (hour) {
            in 5..11 -> 0 // Morning (05:00 - 11:59)
            in 12..17 -> 1 // Afternoon (12:00 - 17:59)
            else -> 2 // Night (18:00 - 04:59)
        }
    }

    private fun isSameTimePartition(t1: Long, t2: Long): Boolean {
        return getTimePartition(t1) == getTimePartition(t2)
    }

    /**
     * Returns the user's top artists ranked by play count in the last 30 days
     * (from up to 200 recent plays, preventing stale taste).
     * Returns an empty list gracefully when history is empty (new users).
     */
    suspend fun getTopArtists(limit: Int = 3): List<String> {
        if (limit <= 0) return emptyList()
        return try {
            val thirtyDaysAgoMs = System.currentTimeMillis() - 30L * 24L * 3600L * 1000L
            val recent = libraryDao.getRecentHistory(200)
                .filter { it.playedAt >= thirtyDaysAgoMs && it.artist.isNotBlank() && !it.artist.equals("Unknown Artist", ignoreCase = true) }
            if (recent.isEmpty()) return emptyList()
            recent
                .groupingBy { it.artist.trim() }
                .eachCount()
                .entries
                .sortedByDescending { it.value }
                .take(limit)
                .map { it.key }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun isQuickPicksUnlocked(): Boolean {
        return try {
            libraryDao.getRecentHistory(200).distinctBy { it.providerTrackId }.isNotEmpty()
        } catch (_: Exception) {
            false
        }
    }

    suspend fun generateQuickPicks(fallbackTracks: List<Track> = emptyList()): List<Track> {
        return try {
            val history = libraryDao.getRecentHistory(200)
            val distinctCount = history.distinctBy { it.providerTrackId }.size
            if (distinctCount < 1) return emptyList()

            val now = System.currentTimeMillis()
            val groupedByTrack = history.groupBy { "${it.provider}:::${it.providerTrackId}" }

            val scoredTracks = groupedByTrack.mapNotNull { (_, plays) ->
                var score = 0.0
                for (play in plays) {
                    val hoursAgo = (now - play.playedAt).coerceAtLeast(0L) / (1000.0 * 3600.0)
                    // Recency decay: 7-day half life (168 hours)
                    score += 1.0 * kotlin.math.exp(-hoursAgo / 168.0)

                    // Fast skip penalty
                    if (play.skippedFast) {
                        score -= 3.0
                    }

                    // Completion boost
                    if (play.completionPercentage >= 80 || play.completed) {
                        score += 2.0
                    }

                    // Time-of-day boost
                    if (isSameTimePartition(play.playedAt, now)) {
                        score += 1.0
                    }
                }

                if (score <= 0.0) {
                    null
                } else {
                    val latest = plays.maxByOrNull { it.playedAt } ?: plays.first()
                    val domainSong = songDao.getSongById(latest.providerTrackId)?.toDomain()
                    val track = domainSong ?: Track(
                        id = latest.providerTrackId,
                        title = latest.title,
                        artist = latest.artist,
                        album = latest.album ?: "",
                        artworkUrl = latest.artworkUrl,
                        durationMs = latest.durationMs,
                        provider = try { ProviderId.valueOf(latest.provider) } catch (_: Exception) { ProviderId.JIOSAAVN },
                        youtubeVideoId = if (latest.provider == ProviderId.YOUTUBE_MUSIC.name) latest.providerTrackId else null,
                        language = latest.language
                    )

                    if (ContentQualityFilter.isAI(track) ||
                        ContentQualityFilter.isCounterfeit(track) ||
                        track.videoType == "UGC" ||
                        !ContentQualityFilter.isIndianOrRegional(track)
                    ) {
                        null
                    } else {
                        track to score
                    }
                }
            }

            val scored = scoredTracks
                .sortedByDescending { it.second }
                .map { it.first }
                .take(21)

            if (scored.size < 21 && fallbackTracks.isNotEmpty()) {
                val scoredIds = scored.map { it.id }.toSet()
                val backfill = fallbackTracks
                    .filter { it.id !in scoredIds && !ContentQualityFilter.shouldReject(it) && ContentQualityFilter.isIndianOrRegional(it) }
                    .take(21 - scored.size)
                scored + backfill
            } else {
                scored
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error generating quick picks", e)
            fallbackTracks.take(21)
        }
    }

    suspend fun rankCandidates(ytmCandidates: List<Track>): List<Track> {
        if (ytmCandidates.isEmpty()) return emptyList()

        return try {
            val history = libraryDao.getRecentHistory().firstOrNull() ?: emptyList()

            val nonIndianPlayCount = history.count { entity ->
                val t = Track(
                    id = entity.providerTrackId,
                    title = entity.title,
                    artist = entity.artist,
                    album = entity.album,
                    provider = try { ProviderId.valueOf(entity.provider) } catch (_: Exception) { ProviderId.JIOSAAVN },
                    language = entity.language
                )
                !ContentQualityFilter.isIndianOrRegional(t)
            }
            val regionalPriorWeight = maxOf(0.0, 1.0 - (nonIndianPlayCount / 50.0))

            // Pre-filter: drop AI, counterfeit, UGC tracks, and tracks with no album and no videoType
            val filteredCandidates = ytmCandidates.filter { track ->
                val isAiOrCounterfeit = ContentQualityFilter.isAI(track) || ContentQualityFilter.isCounterfeit(track)
                val isUgc = track.videoType == "UGC"
                val isUnverified = track.videoType == null && track.albumId == null && track.album.isNullOrBlank()
                val allowTrack = if (regionalPriorWeight > 0.8) ContentQualityFilter.isIndianOrRegional(track) else true
                !isAiOrCounterfeit && !isUgc && !isUnverified && allowTrack
            }

            // Top 5 recent artists from playback history
            val topArtists = history
                .map { it.artist.lowercase().trim() }
                .filter { it.isNotBlank() }
                .groupingBy { it }
                .eachCount()
                .entries
                .sortedByDescending { it.value }
                .take(5)
                .map { it.key }
                .toSet()

            val historyByTrackId = history.groupBy { it.providerTrackId }
            val historyByTitle = history.groupBy { it.title.lowercase().trim() }

            val scored = filteredCandidates.map { candidate ->
                var score = 0.0
                val playCount = songDao.getPlayCount(candidate.id) ?: 0

                // 1. Play count signal
                if (playCount >= 2) {
                    score += 2.0
                } else if (playCount == 0) {
                    // Novelty boost if never played
                    score += 1.0
                }

                // 2. Completion / Skip signals from history
                val trackHistory = historyByTrackId[candidate.id]
                    ?: historyByTitle[candidate.title.lowercase().trim()]
                    ?: emptyList()

                if (trackHistory.isNotEmpty()) {
                    val hasHighCompletion = trackHistory.any { it.completionPercentage >= 80 || it.completed }
                    val wasSkippedFast = trackHistory.any { it.skippedFast }

                    if (hasHighCompletion) {
                        score += 1.5
                    }
                    if (wasSkippedFast) {
                        score -= 3.0
                    }
                }

                // 3. Artist affinity signal
                val candidateArtist = candidate.artist.lowercase().trim()
                if (topArtists.any { candidateArtist.contains(it) || it.contains(candidateArtist) }) {
                    score += 1.0
                }

                // 4. Provenance boost (ATV +3.0, OMV +2.0)
                when (candidate.videoType) {
                    "ATV" -> score += 3.0
                    "OMV" -> score += 2.0
                }

                // 5. Decaying Indian regional prior (+1.5 at cold start, decays to 0 at 50 non-Indian plays)
                if (ContentQualityFilter.isIndianOrRegional(candidate)) {
                    score += 1.5 * regionalPriorWeight
                }

                candidate to score
            }

            val ranked = scored.sortedByDescending { it.second }.map { it.first }

            // 5. Epsilon-Greedy exploration (15% chance to explore)
            if (Random.nextFloat() < EPSILON && ranked.size > 2) {
                val exploreCount = minOf(5, ranked.size)
                val topSlice = ranked.take(exploreCount).shuffled()
                val remainder = ranked.drop(exploreCount)
                topSlice + remainder
            } else {
                ranked
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error ranking candidates in HomeRecommendationEngine, falling back to original order", e)
            ytmCandidates
        }
    }
}
