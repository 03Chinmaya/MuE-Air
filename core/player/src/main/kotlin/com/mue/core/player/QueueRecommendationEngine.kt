package com.mue.core.player

import android.util.Log
import com.mue.core.database.SongDao
import com.mue.core.model.ProviderId
import com.mue.core.model.Track
import com.mue.core.providers.ContentQualityFilter
import com.mue.core.providers.InnerTubeXProvider
import com.mue.core.providers.ServerYouTubeProvider
import com.mue.core.providers.TrackDeduplicator
import com.mue.core.providers.TrackMatcher as JioSaavnTrackMatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

internal data class RadioResult(
    val tracks: List<Track>,
    val sourceStep: String
)

@Singleton
class QueueRecommendationEngine @Inject constructor(
    private val innerTubeXProvider: InnerTubeXProvider,
    private val serverYouTubeProvider: ServerYouTubeProvider,
    private val trackMatcher: JioSaavnTrackMatcher,
    private val songDao: SongDao
) {
    companion object {
        private const val TAG = "QueueRecoEngine"
        private const val MAX_PER_ARTIST = 2
        private const val MAX_FOR_SEED_ARTIST = 4
        const val MAX_AUTOPLAY_ITEMS = 20
        private const val STEP_RADIO_TIMEOUT_MS = 1500L
        private const val STEP_DEFAULT_TIMEOUT_MS = 1200L
    }

    suspend fun generateRadioCandidates(
        seedTrack: Track,
        recentTracks: List<Track> = emptyList(),
        sessionTasteVector: SessionTasteVector = SessionTasteVector()
    ): List<Track> = generateRadioResult(seedTrack, recentTracks, sessionTasteVector).tracks

    internal suspend fun generateRadioResult(
        seedTrack: Track,
        recentTracks: List<Track> = emptyList(),
        sessionTasteVector: SessionTasteVector = SessionTasteVector()
    ): RadioResult {
        return try {
            val recentTrackIds = recentTracks.map { it.id }.toSet()
            val recentDedupeKeys = recentTracks.map { TrackDeduplicator.dedupeKey(it) }.toSet()
            val seedArtist = cleanSeedArtist(seedTrack.artist)
            val seedArtistKey = seedArtist.lowercase()
            val primaryArtist = seedArtist.split(",", "&").firstOrNull()?.trim().orEmpty()
            val seedVideoId = seedTrack.youtubeVideoId ?: seedTrack.id
            val seedLanguage = ContentQualityFilter.inferLanguage(seedTrack)

            val hasYoutubeSeed = !seedTrack.youtubeVideoId.isNullOrBlank() ||
                (seedTrack.provider == ProviderId.YOUTUBE_MUSIC && seedTrack.id.length in 10..12)

            val seenIds = mutableSetOf(seedTrack.id)
            val seenDedupeKeys = mutableSetOf(TrackDeduplicator.dedupeKey(seedTrack))
            val artistCounts = mutableMapOf<String, Int>()
            val collected = mutableListOf<Track>()
            val contributingSteps = mutableListOf<String>()

            suspend fun appendStepResults(stepName: String, rawTracks: List<Track>) {
                if (rawTracks.isEmpty() || collected.size >= MAX_AUTOPLAY_ITEMS) return

                // Dedup across steps first
                val deduped = rawTracks.filter { candidate ->
                    val dKey = TrackDeduplicator.dedupeKey(candidate)
                    !recentTrackIds.contains(candidate.id) &&
                        !recentDedupeKeys.contains(dKey) &&
                        seenIds.add(candidate.id) &&
                        seenDedupeKeys.add(dKey)
                }

                // Filter AFTER dedup
                val filtered = deduped.filter { candidate ->
                    val artistKey = candidate.artist.lowercase().trim()
                    val skipPenalty = sessionTasteVector.penalizedArtists[artistKey] ?: 0
                    !candidate.title.equals(seedTrack.title, ignoreCase = true) &&
                        skipPenalty < 3 &&
                        !ContentQualityFilter.shouldReject(candidate) &&
                        ContentQualityFilter.isAcceptableForSeed(candidate, seedTrack)
                }
                if (filtered.isEmpty()) return

                // Intra-step scoring only (preserves strict Step A > Step B > Step C > Step D > Step E ordering)
                val scoredWithinStep = filtered.mapIndexed { idx, candidate ->
                    var score = 0.0
                    if (candidate.videoType == "ATV") score += 3.0
                    val isExactSeedArtist = candidate.artist.equals(seedArtist, ignoreCase = true)
                    val isSimilarArtist = !isExactSeedArtist && primaryArtist.length >= 3 && (
                        candidate.artist.contains(primaryArtist, ignoreCase = true) ||
                            seedArtist.contains(candidate.artist, ignoreCase = true)
                        )
                    val candLang = ContentQualityFilter.inferLanguage(candidate)
                    val isSameLang = seedLanguage != null && candLang != null &&
                        seedLanguage.equals(candLang, ignoreCase = true)

                    when {
                        isExactSeedArtist -> score += 20.0
                        isSameLang && isSimilarArtist -> score += 15.0
                        isSameLang -> score += 10.0
                        isSimilarArtist -> score += 8.0
                    }

                    val playCount = runCatching { songDao.getPlayCount(candidate.id) }.getOrNull() ?: 0
                    if (playCount > 0) score += 5.0

                    val artistKey = candidate.artist.lowercase().trim()
                    val likeCount = sessionTasteVector.likedArtists[artistKey] ?: 0
                    if (likeCount > 0) score += 8.0 * likeCount
                    val penalty = sessionTasteVector.penalizedArtists[artistKey] ?: 0
                    if (penalty > 0) score -= 10.0 * penalty

                    Triple(candidate, score, idx)
                }.sortedWith(
                    compareByDescending<Triple<Track, Double, Int>> { it.second }
                        .thenBy { it.third }
                ).map { it.first }

                var addedFromStep = 0
                for (track in scoredWithinStep) {
                    if (collected.size >= MAX_AUTOPLAY_ITEMS) break
                    val artistKey = track.artist.lowercase().trim()
                    val count = artistCounts.getOrDefault(artistKey, 0)
                    val cap = if (artistKey == seedArtistKey) MAX_FOR_SEED_ARTIST else MAX_PER_ARTIST
                    if (count < cap) {
                        artistCounts[artistKey] = count + 1
                        collected.add(track)
                        addedFromStep++
                    }
                }
                if (addedFromStep > 0) {
                    contributingSteps.add(stepName)
                }
            }

            // Step A (Primary): RDAMVM<videoId>
            if (hasYoutubeSeed && collected.size < MAX_AUTOPLAY_ITEMS) {
                val stepA = withTimeoutOrNull(STEP_RADIO_TIMEOUT_MS) {
                    runCatching { innerTubeXProvider.getRadioPlaylist(seedVideoId) }.getOrDefault(emptyList())
                }.orEmpty()
                appendStepResults("RDAMVM", stepA)
            }

            // Step B (Fill): Same artist
            if (collected.size < MAX_AUTOPLAY_ITEMS &&
                primaryArtist.isNotBlank() &&
                !seedArtist.equals("Unknown Artist", ignoreCase = true)
            ) {
                val stepB = withTimeoutOrNull(STEP_DEFAULT_TIMEOUT_MS) {
                    val artistId = seedTrack.artistChannelId?.takeIf { it.isNotBlank() } ?: primaryArtist
                    runCatching { innerTubeXProvider.getArtist(artistId) }.getOrDefault(emptyList())
                        .ifEmpty {
                            runCatching { innerTubeXProvider.search(primaryArtist, filter = "songs") }
                                .getOrDefault(emptyList())
                        }
                }.orEmpty()
                appendStepResults("ARTIST", stepB)
            }

            // Step C (Fill): Same album
            val albumId = seedTrack.albumId?.takeIf { it.isNotBlank() }
            if (collected.size < MAX_AUTOPLAY_ITEMS && albumId != null) {
                val stepC = withTimeoutOrNull(STEP_DEFAULT_TIMEOUT_MS) {
                    runCatching { innerTubeXProvider.getAlbum(albumId) }.getOrDefault(emptyList())
                }.orEmpty()
                appendStepResults("ALBUM", stepC)
            }

            // Step D (Fill): Related artist search
            if (collected.size < MAX_AUTOPLAY_ITEMS &&
                primaryArtist.isNotBlank() &&
                !seedArtist.equals("Unknown Artist", ignoreCase = true)
            ) {
                val stepD = withTimeoutOrNull(STEP_DEFAULT_TIMEOUT_MS) {
                    runCatching { innerTubeXProvider.search("$primaryArtist songs", filter = "songs") }
                        .getOrDefault(emptyList())
                        .ifEmpty {
                            runCatching { serverYouTubeProvider.search("$primaryArtist similar", filter = "songs") }
                                .getOrDefault(emptyList())
                        }
                }.orEmpty()
                appendStepResults("RELATED", stepD)
            }

            // Step E (Fill): Same language + era
            if (collected.size < MAX_AUTOPLAY_ITEMS && (!seedLanguage.isNullOrBlank() || seedTrack.year != null)) {
                val langEraQuery = "${seedLanguage.orEmpty()} songs ${seedTrack.year ?: ""}".trim()
                val stepE = withTimeoutOrNull(STEP_DEFAULT_TIMEOUT_MS) {
                    runCatching { innerTubeXProvider.search(langEraQuery, filter = "songs") }
                        .getOrDefault(emptyList())
                        .ifEmpty {
                            runCatching { serverYouTubeProvider.search(langEraQuery, filter = "songs") }
                                .getOrDefault(emptyList())
                        }
                }.orEmpty()
                appendStepResults("LANGUAGE_ERA", stepE)
            }

            val sourceStep = contributingSteps.firstOrNull() ?: "NONE"
            if (collected.size < 5) {
                runCatching {
                    Log.w(TAG, "QueueRecoEngine: sparse radio (${collected.size} items) steps=$contributingSteps")
                }
            } else {
                runCatching {
                    Log.d(TAG, "RadioResult(step=$sourceStep, steps=$contributingSteps, count=${collected.size}, top=${collected.take(5).map { it.title }})")
                }
            }

            val matched = coroutineScope {
                collected.map { track ->
                    async {
                        if (track.provider == ProviderId.YOUTUBE_MUSIC) {
                            withTimeoutOrNull(500L) {
                                runCatching { trackMatcher.match(track) }.getOrNull()
                            } ?: track
                        } else {
                            track
                        }
                    }
                }.awaitAll()
            }

            RadioResult(tracks = matched, sourceStep = sourceStep)
        } catch (e: Exception) {
            runCatching { Log.e(TAG, "Error generating radio candidates for seed track: ${seedTrack.title}", e) }
            RadioResult(tracks = emptyList(), sourceStep = "ERROR")
        }
    }

    private fun cleanSeedArtist(raw: String): String {
        return raw.split("•")
            .map { it.trim() }
            .firstOrNull { part ->
                part.isNotBlank() &&
                    !part.equals("Song", ignoreCase = true) &&
                    !part.equals("Video", ignoreCase = true) &&
                    !part.equals("Album", ignoreCase = true) &&
                    !part.equals("Single", ignoreCase = true) &&
                    !Regex("^\\d+:\\d{2}$").matches(part)
            }
            ?: raw.trim()
    }
}
