package com.mue.core.player

import android.util.Log
import com.mue.core.model.Track
import com.mue.core.providers.InnerTubeXProvider
import com.mue.core.providers.ServerYouTubeProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Resolves a matching YouTube videoId for JioSaavn-primary or unlinked tracks in the background.
 * Caches up to 200 trackId -> videoId mappings in memory so subsequent resolves avoid network calls.
 */
@Singleton
class TrackMatcher @Inject constructor(
    private val innerTubeXProvider: InnerTubeXProvider,
    private val serverYouTubeProvider: ServerYouTubeProvider
) {
    companion object {
        private const val TAG = "TrackMatcher"
        private const val CACHE_MAX_ENTRIES = 200
        private const val DURATION_TOLERANCE_MS = 4_000L
    }

    private val cache = object : LinkedHashMap<String, String>(CACHE_MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
            return size > CACHE_MAX_ENTRIES
        }
    }

    fun getCachedVideoId(trackId: String): String? = synchronized(cache) { cache[trackId] }

    suspend fun resolveVideoId(track: Track): String? = withContext(Dispatchers.IO) {
        getCachedVideoId(track.id)?.let { return@withContext it }
        track.youtubeVideoId?.takeIf { it.isNotBlank() }?.let { vid ->
            synchronized(cache) { cache[track.id] = vid }
            return@withContext vid
        }

        val query = "${track.title} ${track.artist}".trim()
        if (query.isBlank()) return@withContext null

        val directResults = runCatching { innerTubeXProvider.search(query) }.getOrDefault(emptyList())
        val results = if (directResults.isNotEmpty()) {
            directResults
        } else {
            runCatching { serverYouTubeProvider.search(query) }.getOrDefault(emptyList())
        }

        val best = pickBestMatch(track, results)
        val resolvedVideoId = best?.youtubeVideoId?.takeIf { it.isNotBlank() }
            ?: best?.id?.takeIf { it.isNotBlank() && it.length in 10..12 }
        if (!resolvedVideoId.isNullOrBlank()) {
            synchronized(cache) { cache[track.id] = resolvedVideoId }
        } else {
            runCatching { Log.d(TAG, "No videoId match found for track=${track.id}") }
        }
        resolvedVideoId
    }

    internal fun pickBestMatch(target: Track, candidates: List<Track>): Track? {
        if (candidates.isEmpty()) return null
        val targetTitle = normalize(target.title)
        val targetArtist = normalize(target.artist)

        var bestTrack: Track? = null
        var bestScore = Int.MIN_VALUE

        for (candidate in candidates) {
            val candTitle = normalize(candidate.title)
            val candArtist = normalize(candidate.artist)

            var score = 0
            score += when {
                candTitle == targetTitle -> 60
                candTitle.contains(targetTitle) || targetTitle.contains(candTitle) -> 40
                else -> {
                    val tWords = targetTitle.split(" ").filter { it.length > 2 }.toSet()
                    val cWords = candTitle.split(" ").filter { it.length > 2 }.toSet()
                    tWords.intersect(cWords).size * 15
                }
            }

            if (targetArtist.isNotEmpty() && candArtist.isNotEmpty()) {
                score += when {
                    candArtist == targetArtist || candArtist.contains(targetArtist) || targetArtist.contains(candArtist) -> 30
                    else -> {
                        val tArtists = targetArtist.split(" ", ",").filter { it.length > 2 }.toSet()
                        val cArtists = candArtist.split(" ", ",").filter { it.length > 2 }.toSet()
                        if (tArtists.intersect(cArtists).isNotEmpty()) 15 else 0
                    }
                }
            }

            if (target.durationMs > 0L && candidate.durationMs > 0L) {
                val diff = abs(target.durationMs - candidate.durationMs)
                score += when {
                    diff <= DURATION_TOLERANCE_MS -> 25
                    diff <= DURATION_TOLERANCE_MS * 2 -> 10
                    else -> -15
                }
            }

            if (candidate.videoType == "ATV") score += 10

            if (score > bestScore) {
                bestScore = score
                bestTrack = candidate
            }
        }
        return if (bestScore >= 40) bestTrack else candidates.firstOrNull()
    }

    private fun normalize(value: String): String {
        return value.lowercase()
            .replace(Regex("\\([^)]*\\)"), " ")
            .replace(Regex("\\[[^]]*\\]"), " ")
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
