package com.mue.core.providers

import android.util.Log
import com.mue.core.database.SongDao
import com.mue.core.database.toDomain
import com.mue.core.database.toEntity
import com.mue.core.model.ProviderId
import com.mue.core.model.Track
import com.mue.core.providerchain.Cap
import com.mue.core.providerchain.ProviderChains
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

data class PagedResult(
    val items: List<Track>,
    val winnerProvider: String,
    val continuations: Map<String, String?> = emptyMap()
)

@Singleton
class SearchCoordinator @Inject constructor(
    private val songDao: SongDao,
    private val innerTubeXProvider: InnerTubeXProvider,
    private val serverYouTubeProvider: ServerYouTubeProvider,
    private val jioSaavnProvider: JioSaavnProvider,
    private val jamendoProvider: JamendoProvider,
    private val pipedProvider: PipedProvider? = null,
    private val invidiousProvider: InvidiousProvider? = null
) {
    companion object {
        private const val TAG = "SearchCoordinator"
        private const val HEDGE_DELAY_MS = 1200L
        private const val MERGE_WINDOW_MS = 400L
    }

    private val compilationKeywords = listOf(
        "mix", "mashup", "compilation", "jukebox", "nonstop", "top 100", "top hits",
        "best songs", "all songs", "audio jukebox"
    )

    private suspend fun executeMetadataLink(linkId: String, query: String, filter: String? = null): List<Track> {
        return try {
            when (linkId) {
                "innertubex" -> innerTubeXProvider.search(query, filter)
                "server-youtubei" -> serverYouTubeProvider.search(query, filter, "youtubei")
                "server-ytmusicapi" -> serverYouTubeProvider.search(query, filter, "ytmusicapi")
                "jiosaavn" -> jioSaavnProvider.queryTracks(query)
                "jamendo" -> jamendoProvider.search(query)
                else -> emptyList()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Search link '$linkId' failed: ${e.message}")
            emptyList()
        }
    }

    private fun rankAndFilterTracks(
        tracks: List<Track>,
        query: String,
        chainRanks: Map<String, Int> = emptyMap()
    ): List<Track> {
        val qLower = query.lowercase().trim()
        val qTokens = qLower.split(Regex("\\s+")).filter { it.isNotBlank() }
        val isExplicitQuery = Regex("\\b(cover|remix|live|acoustic|flip)\\b", RegexOption.IGNORE_CASE).containsMatchIn(query)

        // Drop AI, Counterfeit, UGC (unless explicit), and blacklisted terms (unless in query)
        val filtered = tracks.filter { !ContentQualityFilter.shouldReject(it, query) }

        // Score and rank
        val scoredTracks = filtered.map { track ->
            val titleLower = track.title.lowercase().trim()
            val artistLower = track.artist.lowercase().trim()
            val albumLower = (track.album ?: "").lowercase().trim()

            var score = 0

            // Chain rank boost: InnerTubeX outranks JioSaavn/Jamendo
            val chainRank = chainRanks[track.id] ?: when (track.provider) {
                ProviderId.YOUTUBE_MUSIC -> 0
                ProviderId.JIOSAAVN -> 2
                ProviderId.JAMENDO -> 3
                else -> 4
            }
            score += (10 - minOf(chainRank, 10)) * 50

            // 1. Exact/Normalized title match
            val normTitle = titleLower.replace(Regex("[^a-z0-9]"), "")
            val normQuery = qLower.replace(Regex("[^a-z0-9]"), "")
            if (normTitle == normQuery) {
                score += 100
            } else if (titleLower.startsWith(qLower)) {
                score += 60
            } else if (titleLower.contains(qLower)) {
                score += 40
            }

            // Word-level token match
            val matchedTokens = qTokens.count { token -> titleLower.contains(token) || artistLower.contains(token) }
            score += matchedTokens * 10

            // 2. Genuine Release Boost
            val isGenuine = !track.album.isNullOrBlank() &&
                !albumLower.contains("unknown") &&
                (track.provider == ProviderId.JIOSAAVN || track.durationMs > 0L)
            if (isGenuine) {
                score += 150
            }

            // 3. Provenance scoring with ATV boost and UGC penalty
            when (track.videoType) {
                "ATV" -> score += 200       // Official Art Track
                "OMV" -> score += 100       // Official Music Video
                "UGC" -> {
                    if (isExplicitQuery) score += 50 else score -= 300
                }
                else -> {}
            }

            // 4. Official artist presence
            if (artistLower.isNotBlank() && artistLower != "unknown artist" && artistLower != "various artists") {
                score += 20
            }

            // 5. Creator / Bootleg / Cover Penalty (-200) unless explicitly in search query
            val hasCreatorKeywords = ContentQualityFilter.BLACKLIST_KEYWORDS.any { kw -> titleLower.contains(kw) && !qLower.contains(kw) }
            if (hasCreatorKeywords) {
                score -= 200
            }

            // 6. Demote long mixes / compilations to the very bottom
            val isLongMix = (track.durationMs > 7 * 60 * 1000L) || compilationKeywords.any { titleLower.contains(it) }
            if (isLongMix && !qLower.contains("mix") && !qLower.contains("jukebox")) {
                score -= 250
            }

            track to (chainRank to score)
        }

        return scoredTracks
            .filter { (track, rankAndScore) ->
                val (_, score) = rankAndScore
                if (track.videoType == "UGC" && !isExplicitQuery && score < 0) false else true
            }
            .sortedWith(
                compareBy<Pair<Track, Pair<Int, Int>>> { it.second.first }
                    .thenByDescending { it.second.second }
            )
            .map { it.first }
    }

    fun getLastDidYouMean(): DidYouMean? = innerTubeXProvider.getLastDidYouMean()
    fun getLastShowingResultsFor(): ShowingResultsFor? = innerTubeXProvider.getLastShowingResultsFor()
    fun getLastChips(): List<Chip> = innerTubeXProvider.getLastChips()
    fun getLastTopResult(): CardShelfHeader? = innerTubeXProvider.getLastTopResult()

    fun search(query: String): Flow<List<Track>> = searchPaged(query, null).map { it.items }

    fun search(query: String, filter: String? = null): Flow<List<Track>> =
        searchPaged(query, filter).map { it.items }

    suspend fun loadMore(
        query: String,
        category: String,
        winnerProvider: String,
        token: String
    ): PagedResult {
        if (query.isBlank() || token.isBlank()) {
            return PagedResult(emptyList(), winnerProvider, emptyMap())
        }
        val normCat = category.lowercase()
        return when (winnerProvider) {
            "innertubex" -> {
                val res = runCatching {
                    innerTubeXProvider.searchPaged(query, filter = normCat, continuation = token)
                }.getOrNull() ?: return PagedResult(emptyList(), winnerProvider, emptyMap())
                val filtered = TrackDeduplicator.deduplicate(res.tracks.filter { !ContentQualityFilter.shouldReject(it, query) })
                PagedResult(filtered, "innertubex", res.continuations)
            }
            "server-youtubei", "server-ytmusicapi" -> {
                val engine = if (winnerProvider == "server-youtubei") "youtubei" else "ytmusicapi"
                val resp = runCatching {
                    serverYouTubeProvider.searchFull(
                        query = query,
                        filter = normCat,
                        engine = engine,
                        continuation = token
                    )
                }.getOrNull() ?: return PagedResult(emptyList(), winnerProvider, emptyMap())
                val rawItems = when (normCat) {
                    "albums" -> resp.albums.map { it.toTrack() }
                    "playlists" -> resp.playlists.map { it.toTrack() }
                    "videos" -> resp.videos.map { it.toTrack() }.filter { !ContentQualityFilter.shouldReject(it, query) }
                    else -> resp.tracks.map { it.toTrack() }.filter { !ContentQualityFilter.shouldReject(it, query) }
                }
                val conts = resp.continuations ?: mapOf(normCat to resp.continuation)
                PagedResult(TrackDeduplicator.deduplicate(rawItems), winnerProvider, conts)
            }
            else -> PagedResult(emptyList(), winnerProvider, emptyMap())
        }
    }

    fun searchPaged(query: String, filter: String? = null): Flow<PagedResult> = channelFlow {
        if (query.isBlank()) {
            send(PagedResult(emptyList(), "none", emptyMap()))
            return@channelFlow
        }

        // 1. Instant local Room search
        val localResults = try {
            songDao.searchSongs("$query*").first().map { it.toDomain() }
        } catch (_: Exception) {
            emptyList()
        }
        if (localResults.isNotEmpty()) {
            send(PagedResult(rankAndFilterTracks(localResults, query), "local", emptyMap()))
        }

        // 2. Multi-source hedged fan-out (InnerTubeX primary, Piped + Invidious parallel, Server hedged at 1200ms)
        try {
            coroutineScope {
                val searchStartMs = System.currentTimeMillis()
                val metadataLinks = ProviderChains.metadata.filter { it.enabled && Cap.METADATA in it.caps }
                val collectedTracks = mutableListOf<Track>()
                val chainRanks = ConcurrentHashMap<String, Int>()
                var winningContinuations: Map<String, String?> = emptyMap()

                val primaryLink = metadataLinks.firstOrNull { it.id == "innertubex" } ?: metadataLinks.firstOrNull()
                val fallbackLinks = metadataLinks.filter { it.id != primaryLink?.id }

                val primaryDeferred = primaryLink?.let { link ->
                    async {
                        val paged = withTimeoutOrNull(link.budgetMs) {
                            if (link.id == "innertubex") {
                                val res = innerTubeXProvider.searchPaged(query, filter)
                                if (res.tracks.isNotEmpty()) res
                                else InnerTubePagedResult(executeMetadataLink(link.id, query, filter), res.continuations)
                            } else {
                                InnerTubePagedResult(executeMetadataLink(link.id, query, filter), emptyMap())
                            }
                        } ?: InnerTubePagedResult(emptyList(), emptyMap())
                        paged.tracks.forEach { chainRanks[it.id] = 0 }
                        paged
                    }
                }

                // Parallel best-effort sources fire at t=0 alongside primary
                val pipedDeferred = pipedProvider?.let { piped ->
                    async {
                        val res = runCatching {
                            withTimeoutOrNull(2500L) { piped.search(query, filter) }
                        }.getOrNull() ?: emptyList()
                        res.forEach { chainRanks.putIfAbsent(it.id, 2) }
                        "piped" to res
                    }
                }

                val invidiousDeferred = invidiousProvider?.let { inv ->
                    async {
                        val res = runCatching {
                            withTimeoutOrNull(1500L) { inv.search(query, filter) }
                        }.getOrNull() ?: emptyList()
                        res.forEach { chainRanks.putIfAbsent(it.id, 3) }
                        "invidious" to res
                    }
                }

                // Launch server hedge timer: after 1200ms, start fallbacks if primary hasn't returned
                val fallbackJobs = mutableListOf<kotlinx.coroutines.Deferred<PagedResult>>()
                var hedgeFired = false
                val serverDeferred = async {
                    if (primaryDeferred != null && !primaryDeferred.isCompleted) {
                        delay(HEDGE_DELAY_MS)
                    }
                    val primaryNow = if (primaryDeferred != null && primaryDeferred.isCompleted) {
                        primaryDeferred.await().tracks
                    } else emptyList()
                    if (primaryNow.isNotEmpty()) {
                        PagedResult(emptyList(), "server", emptyMap())
                    } else {
                        hedgeFired = true
                        val defs = fallbackLinks.map { link ->
                            val budget = if (link.id.startsWith("server")) 3500L else link.budgetMs
                            async {
                                val paged = withTimeoutOrNull(budget) {
                                    if (link.id == "server-youtubei" || link.id == "server-ytmusicapi") {
                                        val engine = if (link.id == "server-youtubei") "youtubei" else "ytmusicapi"
                                        val resp = serverYouTubeProvider.searchFull(query, filter = filter, engine = engine)
                                        val itemsFromResp = if (resp != null) {
                                            when (filter?.lowercase()) {
                                                "albums" -> resp.albums.map { it.toTrack() }
                                                "playlists" -> resp.playlists.map { it.toTrack() }
                                                "videos" -> resp.videos.map { it.toTrack() }
                                                    .filter { !ContentQualityFilter.shouldReject(it, query) }
                                                else -> resp.tracks.map { it.toTrack() }
                                                    .filter { !ContentQualityFilter.shouldReject(it, query) }
                                            }
                                        } else {
                                            emptyList()
                                        }
                                        val items = itemsFromResp.ifEmpty {
                                            executeMetadataLink(link.id, query, filter)
                                        }
                                        val conts = resp?.continuations ?: resp?.continuation?.let {
                                            mapOf((filter?.lowercase() ?: "songs") to it)
                                        }.orEmpty()
                                        PagedResult(items, link.id, conts)
                                    } else {
                                        PagedResult(executeMetadataLink(link.id, query, filter), link.id, emptyMap())
                                    }
                                } ?: PagedResult(emptyList(), link.id, emptyMap())
                                paged.items.forEach { chainRanks.putIfAbsent(it.id, 1) }
                                paged
                            }
                        }
                        fallbackJobs.addAll(defs)
                        val awaited = defs.map { it.await() }
                        val firstWinner = awaited.firstOrNull { it.items.isNotEmpty() }
                        PagedResult(
                            items = awaited.flatMap { it.items },
                            winnerProvider = firstWinner?.winnerProvider ?: "server",
                            continuations = firstWinner?.continuations ?: emptyMap()
                        )
                    }
                }

                var serverCount = 0
                var pipedCount = 0
                var invidiousCount = 0
                var winner = "none"

                val primaryPaged = primaryDeferred?.await() ?: InnerTubePagedResult(emptyList(), emptyMap())
                val primaryRes = primaryPaged.tracks

                if (primaryRes.isNotEmpty() && !hedgeFired) {
                    // Fast path: primary succeeded within 1200ms — cancel all extras immediately
                    collectedTracks.addAll(primaryRes)
                    winner = primaryLink?.id ?: "innertubex"
                    winningContinuations = primaryPaged.continuations
                    pipedDeferred?.cancel()
                    invidiousDeferred?.cancel()
                    fallbackJobs.forEach { it.cancel() }
                    serverDeferred.cancel()
                } else {
                    val serverExtraDeferred = async {
                        val r = serverDeferred.await()
                        r.winnerProvider to r
                    }
                    val pipedPagedDeferred = pipedDeferred?.let { d ->
                        async {
                            val (src, items) = d.await()
                            src to PagedResult(items, src, emptyMap())
                        }
                    }
                    val invidiousPagedDeferred = invidiousDeferred?.let { d ->
                        async {
                            val (src, items) = d.await()
                            src to PagedResult(items, src, emptyMap())
                        }
                    }
                    val pendingExtras = listOfNotNull(serverExtraDeferred, pipedPagedDeferred, invidiousPagedDeferred).toMutableList()
                    var firstNonEmptyExtra: PagedResult? = null

                    if (primaryRes.isNotEmpty()) {
                        // Primary succeeded late (> 1200ms)
                        collectedTracks.addAll(primaryRes)
                        winner = primaryLink?.id ?: "innertubex"
                        winningContinuations = primaryPaged.continuations
                        val currentDedup = TrackDeduplicator.deduplicate(localResults + collectedTracks)
                        send(PagedResult(rankAndFilterTracks(currentDedup, query, chainRanks), winner, winningContinuations))

                        val extra = withTimeoutOrNull(MERGE_WINDOW_MS) {
                            while (pendingExtras.isNotEmpty()) {
                                val (doneDef, pair) = select<Pair<kotlinx.coroutines.Deferred<Pair<String, PagedResult>>, Pair<String, PagedResult>>> {
                                    pendingExtras.forEach { d -> d.onAwait { d to it } }
                                }
                                pendingExtras.remove(doneDef)
                                val (src, paged) = pair
                                when {
                                    src.startsWith("server") -> serverCount = paged.items.size
                                    src == "piped" -> pipedCount = paged.items.size
                                    src == "invidious" -> invidiousCount = paged.items.size
                                }
                                if (paged.items.isNotEmpty()) return@withTimeoutOrNull paged
                            }
                            null
                        }
                        if (extra != null) {
                            firstNonEmptyExtra = extra
                            collectedTracks.addAll(extra.items)
                        }
                    } else {
                        while (pendingExtras.isNotEmpty()) {
                            val (doneDef, pair) = select<Pair<kotlinx.coroutines.Deferred<Pair<String, PagedResult>>, Pair<String, PagedResult>>> {
                                pendingExtras.forEach { d -> d.onAwait { d to it } }
                            }
                            pendingExtras.remove(doneDef)
                            val (src, paged) = pair
                            when {
                                src.startsWith("server") -> serverCount = paged.items.size
                                src == "piped" -> pipedCount = paged.items.size
                                src == "invidious" -> invidiousCount = paged.items.size
                            }
                            if (paged.items.isNotEmpty()) {
                                firstNonEmptyExtra = paged
                                collectedTracks.addAll(paged.items)
                                winner = paged.winnerProvider
                                winningContinuations = paged.continuations
                                break
                            }
                        }
                    }

                    pendingExtras.forEach { it.cancel() }
                    fallbackJobs.forEach { it.cancel() }
                    if (firstNonEmptyExtra == null && primaryRes.isEmpty()) {
                        winner = "none"
                    }
                }

                val totalElapsed = System.currentTimeMillis() - searchStartMs
                runCatching {
                    Log.d(
                        TAG,
                        "src=inner<${primaryRes.size}> server<$serverCount> piped<$pipedCount> invidious<$invidiousCount> winner=$winner elapsed=${totalElapsed}ms"
                    )
                }

                val allCombined = TrackDeduplicator.deduplicate(localResults + collectedTracks)
                val rankedResults = rankAndFilterTracks(allCombined, query, chainRanks)
                send(PagedResult(rankedResults, winner, winningContinuations))

                // Cache remote results in Room database
                val remoteToCache = collectedTracks.map { it.toEntity() }
                if (remoteToCache.isNotEmpty()) {
                    try {
                        songDao.insertAll(remoteToCache)
                    } catch (_: Exception) {}
                }
            }
        } catch (e: Exception) {
            runCatching { Log.e(TAG, "Remote search error for $query", e) }
            if (localResults.isEmpty()) {
                send(PagedResult(emptyList(), "none", emptyMap()))
            }
        }
    }
}
