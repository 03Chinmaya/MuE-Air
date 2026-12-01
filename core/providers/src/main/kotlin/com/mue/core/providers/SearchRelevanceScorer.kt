package com.mue.core.providers

import com.mue.core.model.Track
import java.text.Normalizer

enum class SearchIntentKind {
    SONG,
    ALBUM,
    ARTIST,
    PLAYLIST,
    VIDEO,
    GENERIC
}

/**
 * Pure JVM relevance scorer for search results.
 * Scores a [Track] against a user query and [SearchIntentKind] in [0f, 1f]
 * using title match (0.45), artist match (0.25), metadata popularity proxies (0.15),
 * and intent kind alignment (0.15).
 */
object SearchRelevanceScorer {

    sealed class Decision {
        object Allow : Decision()
        data class Block(val score: Float, val reason: String) : Decision()
        data class Warn(val score: Float, val reason: String) : Decision()
    }

    private val DIACRITICS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val TOKEN_REGEX = Regex("[\\p{Alnum}]+")

    fun score(
        track: Track,
        query: String,
        intent: SearchIntentKind = SearchIntentKind.GENERIC
    ): Float {
        val queryNorm = normalizeText(query)
        val queryTokens = tokenize(queryNorm)
        if (queryTokens.isEmpty() || queryTokens.all { it.length < 2 }) {
            return 0f
        }

        val titleNorm = normalizeText(track.title)
        val titleTokens = tokenize(titleNorm)
        val titleMatch = when {
            titleNorm.isNotEmpty() && titleNorm == queryNorm -> 1.0f
            queryTokens.all { qt -> titleTokens.any { tt -> tt == qt || tt.contains(qt) } } -> 0.85f
            else -> {
                val matched = queryTokens.count { qt ->
                    titleTokens.any { tt -> tt == qt || tt.contains(qt) }
                }
                if (matched > 0 && matched * 2 >= queryTokens.size) 0.4f else 0f
            }
        }

        val artistNorm = normalizeText(track.artist)
        val artistTokens = tokenize(artistNorm)
        val artistMatch = when {
            artistNorm.isNotEmpty() && artistNorm == queryNorm -> 1.0f
            artistNorm.isNotEmpty() && (
                artistNorm.contains(queryNorm) ||
                    queryTokens.any { qt -> artistTokens.any { at -> at == qt || at.contains(qt) || qt.contains(at) } }
                ) -> 0.5f
            else -> 0f
        }

        var popularity = 0f
        if (track.isOfficial) popularity += 0.05f
        if (!track.album.isNullOrBlank()) popularity += 0.05f
        if (track.year != null && track.year!! > 0) popularity += 0.05f
        if (track.durationMs in 60_000L..1_200_000L) popularity += 0.05f
        popularity = popularity.coerceAtMost(0.15f)

        val intentMatch = when (intent) {
            SearchIntentKind.SONG ->
                if (track.type.equals("song", ignoreCase = true) || track.videoType == "ATV") 0.15f else 0f
            SearchIntentKind.VIDEO ->
                if (track.type.equals("video", ignoreCase = true) ||
                    track.videoType == "OMV" ||
                    track.videoType == "UGC"
                ) 0.15f else 0f
            SearchIntentKind.ALBUM ->
                if (track.type.equals("album", ignoreCase = true) ||
                    (!track.albumId.isNullOrBlank() && track.type == null)
                ) 0.15f else 0f
            SearchIntentKind.ARTIST ->
                if (track.type.equals("artist", ignoreCase = true) || !track.artistChannelId.isNullOrBlank()) 0.15f else 0f
            SearchIntentKind.PLAYLIST ->
                if (track.type.equals("playlist", ignoreCase = true)) 0.15f else 0f
            SearchIntentKind.GENERIC ->
                if (!track.type.isNullOrBlank() || track.isOfficial) 0.10f else 0.05f
        }

        return (titleMatch * 0.45f + artistMatch * 0.25f + popularity + intentMatch).coerceIn(0f, 1f)
    }

    fun shouldBlock(
        track: Track,
        query: String,
        intent: SearchIntentKind = SearchIntentKind.GENERIC,
        didYouMeanPresent: Boolean,
        threshold: Float = 0.35f
    ): Decision {
        val queryTokens = tokenize(normalizeText(query))
        if (queryTokens.isEmpty() || queryTokens.all { it.length < 2 }) {
            return Decision.Block(0f, "nonsense_query")
        }

        val relevance = score(track, query, intent)
        return when {
            relevance >= threshold -> Decision.Allow
            didYouMeanPresent -> Decision.Block(relevance, "low_relevance_did_you_mean")
            else -> Decision.Warn(relevance, "low_relevance")
        }
    }

    private fun normalizeText(input: String): String {
        val decomposed = Normalizer.normalize(input, Normalizer.Form.NFD)
        return DIACRITICS_REGEX.replace(decomposed, "").lowercase().trim()
    }

    private fun tokenize(normalized: String): List<String> =
        TOKEN_REGEX.findAll(normalized).map { it.value }.toList()
}
