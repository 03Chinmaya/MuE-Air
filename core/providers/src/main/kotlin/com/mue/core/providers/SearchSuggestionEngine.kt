package com.mue.core.providers

import com.mue.core.model.Track
import com.mue.core.network.JioSaavnApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class QuerySuggestion(
    val text: String,
    val isLocal: Boolean = false
)

data class Suggestions(
    val queries: List<QuerySuggestion> = emptyList(),
    val tracks: List<Track> = emptyList()
) {
    val isEmpty: Boolean get() = queries.isEmpty() && tracks.isEmpty()
}

/**
 * SearchSuggestionEngine:
 * Fires InnerTube autocomplete, JioSaavn autocomplete, and JioSaavn fast track search
 * in parallel, merges with fuzzy local matches & Levenshtein typo correction.
 */
@Singleton
class SearchSuggestionEngine @Inject constructor(
    private val innerTubeXProvider: InnerTubeXProvider,
    private val jioSaavnApiClient: JioSaavnApiClient
) {
    companion object {
        const val DID_YOU_MEAN_PREFIX = "Did you mean: "
    }

    fun localSuggestions(
        query: String,
        localCandidates: List<String>,
        localTracks: List<Track> = emptyList()
    ): Suggestions {
        val trimmed = query.trim()
        if (trimmed.length < 2) return Suggestions()
        return mergeSuggestions(
            query = trimmed,
            localCandidates = localCandidates,
            ytAuto = emptyList(),
            jioAuto = emptyList(),
            tracks = localTracks
        )
    }

    suspend fun getSuggestions(
        query: String,
        localCandidates: List<String> = emptyList()
    ): Suggestions = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return@withContext Suggestions()

        val (ytAuto, jioAuto, jioTracks) = coroutineScope {
            val ytAutoDeferred = async {
                runCatching { innerTubeXProvider.getSearchSuggestions(trimmed) }
                    .getOrDefault(emptyList())
            }
            val jioAutoDeferred = async {
                runCatching { jioSaavnApiClient.autocomplete(trimmed) }
                    .getOrDefault(emptyList())
            }
            val jioTracksDeferred = async {
                runCatching { jioSaavnApiClient.suggestTracks(trimmed, limit = 5) }
                    .getOrDefault(emptyList())
            }
            Triple(ytAutoDeferred.await(), jioAutoDeferred.await(), jioTracksDeferred.await())
        }

        val tracks = if (jioTracks.isNotEmpty()) {
            jioTracks.take(5)
        } else {
            runCatching { innerTubeXProvider.search(trimmed).take(5) }
                .getOrDefault(emptyList())
        }

        mergeSuggestions(
            query = trimmed,
            localCandidates = localCandidates,
            ytAuto = ytAuto,
            jioAuto = jioAuto,
            tracks = tracks
        )
    }

    internal fun mergeSuggestions(
        query: String,
        localCandidates: List<String>,
        ytAuto: List<String>,
        jioAuto: List<String>,
        tracks: List<Track>
    ): Suggestions {
        val trimmed = query.trim()
        val queryLower = trimmed.lowercase()

        val localFuzzy = localCandidates
            .asSequence()
            .map { it.trim() }
            .filter { candidate ->
                candidate.isNotBlank() &&
                    (candidate.contains(trimmed, ignoreCase = true) ||
                        similarity(trimmed, candidate) >= 0.45)
            }
            .distinctBy { it.lowercase() }
            .toList()

        val localTypoTarget = bestTypoTarget(queryLower, localCandidates)
        val remoteTypoTarget = if (localTypoTarget == null) {
            bestTypoTarget(queryLower, listOfNotNull(ytAuto.firstOrNull(), jioAuto.firstOrNull()))
        } else {
            null
        }
        val didYouMeanTarget = localTypoTarget ?: remoteTypoTarget

        val seen = HashSet<String>()
        val mergedQueries = ArrayList<QuerySuggestion>(5)

        if (didYouMeanTarget != null) {
            val label = "$DID_YOU_MEAN_PREFIX$didYouMeanTarget"
            seen.add(didYouMeanTarget.lowercase())
            seen.add(label.lowercase())
            mergedQueries.add(QuerySuggestion(text = label, isLocal = false))
        }

        val orderedCandidates = buildList {
            localFuzzy.forEach { add(QuerySuggestion(text = it, isLocal = true)) }
            ytAuto.forEach { add(QuerySuggestion(text = it, isLocal = false)) }
            jioAuto.forEach { add(QuerySuggestion(text = it, isLocal = false)) }
        }

        for (candidate in orderedCandidates) {
            if (mergedQueries.size >= 5) break
            val cleanText = candidate.text.trim()
            if (cleanText.isEmpty()) continue
            val key = cleanText.lowercase()
            if (seen.add(key)) {
                mergedQueries.add(candidate.copy(text = cleanText))
            }
        }

        return Suggestions(
            queries = mergedQueries.take(5),
            tracks = tracks.distinctBy { "${it.provider.name}:${it.id.lowercase()}" }.take(5)
        )
    }

    /**
     * Returns the closest candidate within Levenshtein distance 1..2 that isn't simply
     * a longer prefix match of the current query (normal autocomplete).
     */
    private fun bestTypoTarget(queryLower: String, candidates: List<String>): String? {
        var best: String? = null
        var bestDist = Int.MAX_VALUE
        for (raw in candidates) {
            val clean = raw.trim()
            if (clean.isEmpty()) continue
            val candLower = clean.lowercase()
            if (candLower == queryLower) continue
            if (candLower.startsWith(queryLower)) continue
            val dist = levenshtein(queryLower, candLower)
            if (dist in 1..2 && dist < bestDist) {
                bestDist = dist
                best = clean
            }
        }
        return best
    }

    /**
     * Returns best fuzzy match using normalized Levenshtein similarity.
     */
    fun bestFuzzyMatch(query: String, candidates: List<String>): String? {
        val clean = query.trim().lowercase()
        if (clean.isBlank() || candidates.isEmpty()) return null
        return candidates
            .asSequence()
            .filter { it.isNotBlank() }
            .maxByOrNull { similarity(clean, it.lowercase()) }
            ?.takeIf { similarity(clean, it.lowercase()) >= 0.50 }
    }

    private fun similarity(a: String, b: String): Double {
        val lhs = a.trim().lowercase()
        val rhs = b.trim().lowercase()
        if (lhs == rhs) return 1.0
        val maxLen = maxOf(lhs.length, rhs.length)
        if (maxLen == 0) return 1.0
        val dist = levenshtein(lhs, rhs)
        return 1.0 - (dist.toDouble() / maxLen.toDouble())
    }

    private fun levenshtein(lhs: String, rhs: String): Int {
        val m = lhs.length
        val n = rhs.length
        val dp = IntArray(n + 1) { it }
        for (i in 1..m) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..n) {
                val temp = dp[j]
                val cost = if (lhs[i - 1] == rhs[j - 1]) 0 else 1
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + cost)
                prev = temp
            }
        }
        return dp[n]
    }
}
