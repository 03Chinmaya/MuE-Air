package com.mue.core.player

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import android.util.Log
import com.mue.core.common.storage.AudioCacheManager
import com.mue.core.datastore.SettingsDataStore
import com.mue.core.model.ProviderId
import com.mue.core.model.Track
import com.mue.core.providerchain.Cap
import com.mue.core.providerchain.ProviderChainExecutor
import com.mue.core.providerchain.ProviderChains
import com.mue.core.providers.ContentQualityFilter
import com.mue.core.providers.InnerTubeXProvider
import com.mue.core.providers.JamendoProvider
import com.mue.core.providers.JioSaavnProvider
import com.mue.core.providers.ServerYouTubeProvider
import com.mue.core.providers.TrackMatcher as JioSaavnTrackMatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

@Singleton
class StreamUrlResolver @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloadManager: DownloadManager,
    private val audioCacheManager: AudioCacheManager,
    private val settingsDataStore: SettingsDataStore,
    private val jamendoProvider: JamendoProvider,
    private val trackMatcher: JioSaavnTrackMatcher,
    private val jioSaavnProvider: JioSaavnProvider,
    private val innerTubeXProvider: InnerTubeXProvider,
    private val serverYouTubeProvider: ServerYouTubeProvider
) {
    companion object {
        private const val TAG = "StreamUrlResolver"
        private const val TOTAL_BUDGET_CAP_MS = 12000L
        private const val JAMENDO_MIN_SIMILARITY = 0.85
    }

    private fun logDebug(msg: String) {
        try {
            Log.d(TAG, msg)
        } catch (_: Throwable) {
            println("[$TAG] $msg")
        }
    }

    private fun logWarn(msg: String) {
        try {
            Log.w(TAG, msg)
        } catch (_: Throwable) {
            println("[$TAG] WARN: $msg")
        }
    }

    private val negativeJamendoMatches = ConcurrentHashMap.newKeySet<String>()

    private fun localMediaStoreQuery(title: String, artist: String): String? {
        return try {
            val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DATA
            )
            val selection = "${MediaStore.Audio.Media.TITLE} LIKE ? OR ${MediaStore.Audio.Media.DATA} LIKE ?"
            val selectionArgs = arrayOf("%$title%", "%$title%")
            context.contentResolver.query(uri, projection, selection, selectionArgs, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val dataIndex = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
                    if (dataIndex >= 0) {
                        val path = cursor.getString(dataIndex)
                        if (!path.isNullOrBlank()) return path
                    }
                    val idIndex = cursor.getColumnIndex(MediaStore.Audio.Media._ID)
                    if (idIndex >= 0) {
                        val id = cursor.getLong(idIndex)
                        return ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id).toString()
                    }
                }
            }
            null
        } catch (e: Exception) {
            Log.w(TAG, "Local MediaStore query failed: ${e.message}")
            null
        }
    }

    /**
     * Resolves playable audio stream URL according to ProviderChains.playback:
     * 1. downloaded file (offline fast-path, 0 latency)
     * 2. JioSaavn 320 kbps (primary fast direct URL)
     * 3. InnerTubeX on-device stream
     * 4. InnerTune (disabled slot)
     * 5. Server youtubei.js stream
     * 6. Server ytmusic-api stream
     * 7. Jamendo FLAC (last-resort fallback; ContentQualityFilter + >=0.85 match required)
     * 8. Local MediaStore track
     */
    suspend fun resolve(track: Track): String? = withTimeoutOrNull(TOTAL_BUDGET_CAP_MS) {
        val quality = runCatching { settingsDataStore.streamingQualityFlow.firstOrNull() }.getOrNull() ?: "Auto"
        val needsYoutubeLookup = track.youtubeVideoId.isNullOrBlank() && track.provider != ProviderId.YOUTUBE_MUSIC
        var cachedFallbackVideoId: String? = track.youtubeVideoId?.takeIf { it.isNotBlank() }
        var didYoutubeTitleLookup = false

        suspend fun resolveYoutubeVideoId(): String? {
            if (!cachedFallbackVideoId.isNullOrBlank()) return cachedFallbackVideoId
            if (!needsYoutubeLookup) return track.id.takeIf { it.isNotBlank() }
            if (didYoutubeTitleLookup) return null
            didYoutubeTitleLookup = true
            val titleQuery = "${track.title} ${track.artist}".trim()
            if (titleQuery.isBlank()) return null
            cachedFallbackVideoId = runCatching {
                innerTubeXProvider.search(titleQuery)
                    .firstOrNull { !it.youtubeVideoId.isNullOrBlank() || it.id.isNotBlank() }
                    ?.let { it.youtubeVideoId ?: it.id }
            }.getOrNull() ?: runCatching {
                serverYouTubeProvider.search(titleQuery)
                    .firstOrNull { !it.youtubeVideoId.isNullOrBlank() }
                    ?.youtubeVideoId
            }.getOrNull()
            return cachedFallbackVideoId
        }

        suspend fun executeHop(linkId: String, block: suspend () -> String?): String? {
            val start = System.currentTimeMillis()
            val resolved = block()
            val elapsed = System.currentTimeMillis() - start
            logDebug("linkId=$linkId resolved=${elapsed}ms success=${!resolved.isNullOrBlank()}")
            return resolved
        }

        val result = ProviderChainExecutor.firstOf(
            links = ProviderChains.playback,
            capability = Cap.STREAM_LOSSY // Checks all stream and local caps in chain
        ) { link ->
            when (link.id) {
                "downloaded" -> withContext(Dispatchers.IO) {
                    executeHop(link.id) {
                        downloadManager.getDownloadedPath(track.id)
                            ?: audioCacheManager.getCachedPath(track.id)
                    }
                }

                "jiosaavn" -> withContext(Dispatchers.IO) {
                    executeHop(link.id) {
                        resolveViaJioSaavn(track, quality)
                    }
                }

                "innertubex" -> withContext(Dispatchers.IO) {
                    executeHop(link.id) {
                        val videoId = resolveYoutubeVideoId() ?: return@executeHop null
                        innerTubeXProvider.streamUrl(videoId)
                    }
                }

                "server-youtubei" -> withContext(Dispatchers.IO) {
                    executeHop(link.id) {
                        val videoId = resolveYoutubeVideoId() ?: return@executeHop null
                        val ytTrack = if (track.youtubeVideoId == videoId) track else track.copy(
                            provider = ProviderId.YOUTUBE_MUSIC,
                            youtubeVideoId = videoId
                        )
                        serverYouTubeProvider.getPlaybackSource(ytTrack, quality)?.streamUrl
                    }
                }

                "server-ytmusicapi" -> withContext(Dispatchers.IO) {
                    executeHop(link.id) {
                        val videoId = resolveYoutubeVideoId() ?: return@executeHop null
                        val ytTrack = if (track.youtubeVideoId == videoId) track else track.copy(
                            provider = ProviderId.YOUTUBE_MUSIC,
                            youtubeVideoId = videoId
                        )
                        serverYouTubeProvider.getPlaybackSource(ytTrack, quality)?.streamUrl
                    }
                }

                "jamendo" -> withContext(Dispatchers.IO) {
                    executeHop(link.id) {
                        resolveLastResortJamendoInternal(track)
                    }
                }

                "local" -> withContext(Dispatchers.IO) {
                    executeHop(link.id) {
                        localMediaStoreQuery(track.title, track.artist)
                    }
                }

                else -> null
            }
        }

        if (result != null) {
            logDebug("Resolved track '${track.title}' (${track.id}) via linkId: '${result.linkId}' in ${result.durationMs}ms")
            result.data
        } else {
            logWarn("All playback links in ProviderChains exhausted for track '${track.title}' (${track.id})")
            null
        }
    }

    suspend fun resolveYoutubeStreamByVideoId(videoId: String, track: Track, quality: String = "Auto"): String? =
        withContext(Dispatchers.IO) {
            val ytTrack = track.copy(provider = ProviderId.YOUTUBE_MUSIC, youtubeVideoId = videoId)
            val startServer = System.currentTimeMillis()
            val serverUrl = runCatching {
                serverYouTubeProvider.getPlaybackSource(ytTrack, quality)?.streamUrl
            }.getOrNull()
            logDebug("linkId=server-youtubei resolved=${System.currentTimeMillis() - startServer}ms success=${!serverUrl.isNullOrBlank()}")
            if (!serverUrl.isNullOrBlank()) return@withContext serverUrl

            val startItx = System.currentTimeMillis()
            val itxUrl = runCatching { innerTubeXProvider.streamUrl(videoId) }.getOrNull()
            logDebug("linkId=innertubex resolved=${System.currentTimeMillis() - startItx}ms success=${!itxUrl.isNullOrBlank()}")
            itxUrl
        }

    suspend fun resolveLastResortJamendo(track: Track): String? = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val url = resolveLastResortJamendoInternal(track)
        logDebug("linkId=jamendo resolved=${System.currentTimeMillis() - start}ms success=${!url.isNullOrBlank()}")
        url
    }

    private suspend fun resolveViaJioSaavn(track: Track, quality: String): String? {
        val targetTrack = if (track.provider == ProviderId.YOUTUBE_MUSIC) {
            runCatching { trackMatcher.match(track) }.getOrNull() ?: track
        } else {
            track
        }
        val directSource = runCatching { jioSaavnProvider.getPlaybackSource(targetTrack, quality) }.getOrNull()
        if (!directSource?.streamUrl.isNullOrBlank()) {
            return directSource?.streamUrl
        }
        val matches = runCatching { jioSaavnProvider.queryTracks("${track.title} ${track.artist}") }.getOrDefault(emptyList())
        val match = matches.firstOrNull() ?: return null
        return runCatching { jioSaavnProvider.getPlaybackSource(match, quality)?.streamUrl }.getOrNull()
    }

    private suspend fun resolveLastResortJamendoInternal(track: Track): String? {
        if (track.provider == ProviderId.JAMENDO) {
            return runCatching { jamendoProvider.getPlaybackSource(track)?.streamUrl }.getOrNull()
        }

        val matchKey = "${track.title}:::${track.artist}".lowercase().trim()
        if (negativeJamendoMatches.contains(matchKey)) {
            return null
        }

        val matches = runCatching { jamendoProvider.search("${track.title} ${track.artist}") }.getOrDefault(emptyList())
        val filtered = matches.filter { candidate ->
            !ContentQualityFilter.shouldReject(candidate) && isStrictJamendoMatch(track, candidate)
        }
        val best = filtered.firstOrNull()
        if (best != null) {
            val url = runCatching { jamendoProvider.getPlaybackSource(best)?.streamUrl }.getOrNull()
            if (!url.isNullOrBlank()) return url
        }
        negativeJamendoMatches.add(matchKey)
        return null
    }

    internal fun isStrictJamendoMatch(target: Track, candidate: Track): Boolean {
        val titleSim = stringSimilarity(normalizeForMatch(target.title), normalizeForMatch(candidate.title))
        if (titleSim < JAMENDO_MIN_SIMILARITY) return false
        val targetArtist = normalizeForMatch(target.artist)
        val candArtist = normalizeForMatch(candidate.artist)
        if (targetArtist.isBlank() || candArtist.isBlank()) return false
        val artistSim = if (candArtist.contains(targetArtist) || targetArtist.contains(candArtist)) {
            1.0
        } else {
            stringSimilarity(targetArtist, candArtist)
        }
        return (0.6 * titleSim + 0.4 * artistSim) >= JAMENDO_MIN_SIMILARITY
    }

    private fun normalizeForMatch(raw: String): String {
        return raw.lowercase()
            .replace(Regex("\\([^)]*\\)|\\[[^]]*\\]"), " ")
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun stringSimilarity(a: String, b: String): Double {
        if (a == b) return 1.0
        val maxLen = max(a.length, b.length)
        if (maxLen == 0) return 0.0
        val dist = levenshteinDistance(a, b)
        return (1.0 - dist.toDouble() / maxLen.toDouble()).coerceIn(0.0, 1.0)
    }

    private fun levenshteinDistance(a: String, b: String): Int {
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            curr.copyInto(prev)
        }
        return prev[b.length]
    }
}
