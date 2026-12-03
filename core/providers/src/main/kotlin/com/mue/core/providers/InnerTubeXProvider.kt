package com.mue.core.providers

import android.util.Log
import com.mue.core.model.PlaybackSource
import com.mue.core.model.ProviderId
import com.mue.core.model.Track
import io.ktor.client.HttpClient
import io.ktor.client.request.headers
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * InnerTubeXProvider:
 * On-device primary client for YouTube Music's InnerTube (youtubei/v1) API using WEB_REMIX / ANDROID contexts.
 * Direct device-to-YouTube communication without server hops for low-latency search, browsing, and stream resolution.
 */
data class InnerTubePagedResult(
    val tracks: List<Track>,
    val continuations: Map<String, String?>
)

@Singleton
class InnerTubeXProvider @Inject constructor(
    @Named("fast") private val httpClient: HttpClient
) : MusicProvider {
    override val providerId: ProviderId = ProviderId.YOUTUBE_MUSIC

    companion object {
        private const val TAG = "InnerTubeX"
        private const val BASE_URL = "https://music.youtube.com/youtubei/v1"
        private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        private const val CLIENT_VERSION = "1.20240101.01.00"
        private const val CACHE_TTL_MS = 5 * 60 * 1000L
    }

    init {
        if (BuildConfig.INNERTUBE_API_KEY.length < 30) {
            Log.w(TAG, "INNERTUBE_API_KEY missing or too short (<30 chars) — set it in local.properties or env")
        }
    }

    private data class CachedSearch(
        val tracks: List<Track>,
        val didYouMean: DidYouMean?,
        val showingResultsFor: ShowingResultsFor?,
        val topResult: CardShelfHeader?,
        val chips: List<Chip>,
        val continuations: Map<String, String?> = emptyMap(),
        val at: Long
    )

    private val cache = object : LinkedHashMap<String, CachedSearch>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedSearch>?): Boolean {
            return size > 64
        }
    }

    internal var nowMsProvider: () -> Long = { System.currentTimeMillis() }
    internal var postInnerTubeOverride: (suspend (String, String) -> JsonObject?)? = null

    @Volatile
    private var lastTopResult: CardShelfHeader? = null

    @Volatile
    private var lastDidYouMean: DidYouMean? = null

    @Volatile
    private var lastShowingResultsFor: ShowingResultsFor? = null

    @Volatile
    private var lastChips: List<Chip> = emptyList()

    fun getLastTopResult(): CardShelfHeader? = lastTopResult
    fun getLastDidYouMean(): DidYouMean? = lastDidYouMean
    fun getLastShowingResultsFor(): ShowingResultsFor? = lastShowingResultsFor
    fun getLastChips(): List<Chip> = lastChips

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun buildWebRemixContext(): String {
        return """
            {
                "context": {
                    "client": {
                        "clientName": "WEB_REMIX",
                        "clientVersion": "$CLIENT_VERSION",
                        "hl": "en",
                        "gl": "IN"
                    }
                }
            }
        """.trimIndent()
    }

    private fun buildAndroidPlayerContext(videoId: String): String {
        return """
            {
                "context": {
                    "client": {
                        "clientName": "ANDROID",
                        "clientVersion": "19.09.37",
                        "hl": "en"
                    }
                },
                "videoId": "$videoId"
            }
        """.trimIndent()
    }

    private suspend fun postInnerTube(endpoint: String, bodyJson: String): JsonObject? = withContext(Dispatchers.IO) {
        postInnerTubeOverride?.let { return@withContext it(endpoint, bodyJson) }
        val apiKey = BuildConfig.INNERTUBE_API_KEY
        require(apiKey.isNotBlank()) {
            "INNERTUBE_API_KEY missing — set it in local.properties or env"
        }
        try {
            val response: HttpResponse = httpClient.post("$BASE_URL/$endpoint?key=$apiKey&prettyPrint=false") {
                contentType(ContentType.Application.Json)
                headers {
                    append("User-Agent", USER_AGENT)
                    append("Referer", "https://music.youtube.com/")
                    append("Origin", "https://music.youtube.com")
                    append("X-YouTube-Client-Name", "67")
                    append("X-YouTube-Client-Version", CLIENT_VERSION)
                }
                setBody(bodyJson)
            }
            if (response.status == HttpStatusCode.OK) {
                val text = response.bodyAsText()
                if (text.isNotBlank()) {
                    return@withContext json.parseToJsonElement(text).jsonObject
                }
            } else {
                Log.w(TAG, "InnerTube request to $endpoint failed with status ${response.status}")
            }
        } catch (e: Exception) {
            runCatching { Log.w(TAG, "Exception during InnerTube request to $endpoint: ${e.message}") }
        }
        null
    }

    override suspend fun search(query: String): List<Track> =
        searchInternal(query, filter = null, mutateVolatile = false)

    suspend fun search(query: String, filter: String?): List<Track> =
        searchInternal(query, filter, mutateVolatile = true)

    suspend fun searchPaged(
        query: String,
        filter: String? = null,
        continuation: String? = null
    ): InnerTubePagedResult = searchPagedInternal(
        query = query,
        filter = filter,
        continuation = continuation,
        mutateVolatile = continuation == null
    )

    suspend fun searchForSuggestions(query: String): List<Track> =
        searchInternal(query, filter = null, mutateVolatile = false)

    private suspend fun searchInternal(
        query: String,
        filter: String?,
        mutateVolatile: Boolean
    ): List<Track> = searchPagedInternal(
        query = query,
        filter = filter,
        continuation = null,
        mutateVolatile = mutateVolatile
    ).tracks

    private suspend fun searchPagedInternal(
        query: String,
        filter: String?,
        continuation: String?,
        mutateVolatile: Boolean
    ): InnerTubePagedResult = withContext(Dispatchers.IO) {
        if (mutateVolatile) {
            lastTopResult = null
            lastDidYouMean = null
            lastShowingResultsFor = null
            lastChips = emptyList()
        }

        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty() && continuation.isNullOrBlank()) {
            return@withContext InnerTubePagedResult(emptyList(), emptyMap())
        }

        val normFilter = filter?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "all"
        val cacheKey = "${cleanQuery.lowercase()}|$normFilter|IN|en"
        val now = nowMsProvider()
        if (continuation.isNullOrBlank()) {
            val cached = synchronized(cache) { cache[cacheKey] }
            if (cached != null) {
                if (now - cached.at <= CACHE_TTL_MS) {
                    if (mutateVolatile) {
                        lastDidYouMean = cached.didYouMean
                        lastShowingResultsFor = cached.showingResultsFor
                        lastTopResult = cached.topResult
                        lastChips = cached.chips
                    }
                    runCatching { Log.d(TAG, "search cache hit filter=$normFilter resultCount=${cached.tracks.size} dym=${cached.didYouMean?.correctedQuery}") }
                    return@withContext InnerTubePagedResult(cached.tracks, cached.continuations)
                }
                synchronized(cache) { cache.remove(cacheKey) }
            }
        }

        val requestBody = if (!continuation.isNullOrBlank()) {
            val escapedCont = continuation.replace("\"", "\\\"").replace("\n", " ")
            """
                {
                    "context": {
                        "client": {
                            "clientName": "WEB_REMIX",
                            "clientVersion": "$CLIENT_VERSION",
                            "hl": "en",
                            "gl": "IN"
                        }
                    },
                    "continuation": "$escapedCont"
                }
            """.trimIndent()
        } else {
            val escapedQuery = cleanQuery.replace("\"", "\\\"").replace("\n", " ")
            val params = InnerTubeXParser.buildSearchParams(filter)
            val paramsLine = if (params != null) ",\n                \"params\": \"$params\"" else ""
            """
                {
                    "context": {
                        "client": {
                            "clientName": "WEB_REMIX",
                            "clientVersion": "$CLIENT_VERSION",
                            "hl": "en",
                            "gl": "IN"
                        }
                    },
                    "query": "$escapedQuery"$paramsLine
                }
            """.trimIndent()
        }

        val root = postInnerTube("search", requestBody)
            ?: return@withContext InnerTubePagedResult(emptyList(), emptyMap())
        val tracks = mutableListOf<Track>()
        var parsedTopResult: CardShelfHeader? = null
        var parsedDidYouMean: DidYouMean? = null
        var parsedShowingResultsFor: ShowingResultsFor? = null
        var parsedChips: List<Chip> = emptyList()
        var nextContinuation: String? = null

        fun extractShelfContinuation(shelfObj: JsonObject?): String? {
            if (shelfObj == null) return null
            val fromContinuations = shelfObj["continuations"]?.jsonArray
                ?.firstOrNull()?.jsonObject
                ?.get("nextContinuationData")?.jsonObject
                ?.get("continuation")?.jsonPrimitive?.contentOrNull
            if (!fromContinuations.isNullOrBlank()) return fromContinuations
            val contents = shelfObj["contents"]?.jsonArray ?: return null
            for (el in contents) {
                val token = el.jsonObject["continuationItemRenderer"]?.jsonObject
                    ?.get("continuationEndpoint")?.jsonObject
                    ?.get("continuationCommand")?.jsonObject
                    ?.get("token")?.jsonPrimitive?.contentOrNull
                if (!token.isNullOrBlank()) return token
            }
            return null
        }

        fun parseShelfItems(shelfContents: JsonArray) {
            for (item in shelfContents) {
                val itemObj = item.jsonObject
                val renderer = itemObj["musicResponsiveListItemRenderer"]?.jsonObject
                if (renderer != null) {
                    val track = parseMusicResponsiveListItem(renderer)
                    if (track != null) outTracksAdd(tracks, track)
                    continue
                }
                if (itemObj.containsKey("musicTwoRowItemRenderer")) {
                    InnerTubeXParser.parseTwoRowItem(itemObj)?.let { twoRow ->
                        tracks.add(twoRow.toTrack())
                    }
                }
            }
        }

        try {
            val shelfCont = root["continuationContents"]?.jsonObject
                ?.get("musicShelfContinuation")?.jsonObject
            if (shelfCont != null) {
                nextContinuation = extractShelfContinuation(shelfCont)
                shelfCont["contents"]?.jsonArray?.let { parseShelfItems(it) }
            }

            val sectionList = root["contents"]?.jsonObject
                ?.get("tabbedSearchResultsRenderer")?.jsonObject
                ?.get("tabs")?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("tabRenderer")?.jsonObject
                ?.get("content")?.jsonObject
                ?.get("sectionListRenderer")?.jsonObject

            if (sectionList != null) {
                sectionList["header"]?.jsonObject?.let { headerObj ->
                    if (headerObj.containsKey("chipCloudRenderer")) {
                        parsedChips = InnerTubeXParser.parseChipCloud(headerObj)
                    }
                }
                val tabbed = sectionList["contents"]?.jsonArray
                if (tabbed != null) {
                    for (section in tabbed) {
                        val secObj = section.jsonObject
                        secObj["itemSectionRenderer"]?.jsonObject?.get("contents")?.jsonArray?.forEach { itemEl ->
                            val itemObj = itemEl.jsonObject
                            if (itemObj.containsKey("didYouMeanRenderer") && parsedDidYouMean == null) {
                                parsedDidYouMean = InnerTubeXParser.parseDidYouMean(itemObj)
                            }
                            if (itemObj.containsKey("showingResultsForRenderer") && parsedShowingResultsFor == null) {
                                parsedShowingResultsFor = InnerTubeXParser.parseShowingResultsFor(itemObj)
                            }
                        }
                        if (secObj.containsKey("musicCardShelfRenderer") && parsedTopResult == null) {
                            parsedTopResult = InnerTubeXParser.parseCardShelfHeader(secObj)
                        }
                        val musicShelf = secObj["musicShelfRenderer"]?.jsonObject
                        if (musicShelf != null && nextContinuation == null) {
                            nextContinuation = extractShelfContinuation(musicShelf)
                        }
                        val shelfContents = musicShelf?.get("contents")?.jsonArray
                            ?: secObj["musicCardShelfRenderer"]?.jsonObject?.get("contents")?.jsonArray
                            ?: continue
                        parseShelfItems(shelfContents)
                    }
                }
            }
        } catch (e: Exception) {
            runCatching { Log.w(TAG, "Error parsing search results for '$query': ${e.message}") }
        }

        if (mutateVolatile) {
            lastTopResult = parsedTopResult
            lastDidYouMean = parsedDidYouMean
            lastShowingResultsFor = parsedShowingResultsFor
            lastChips = parsedChips
        }

        val filtered = tracks.filter { !ContentQualityFilter.shouldReject(it, query) }
        val result = TrackDeduplicator.deduplicate(filtered)
        val continuationsMap = if (!nextContinuation.isNullOrBlank()) {
            mapOf(normFilter to nextContinuation)
        } else {
            emptyMap()
        }
        if (continuation.isNullOrBlank() && mutateVolatile && (result.isNotEmpty() || parsedDidYouMean != null)) {
            synchronized(cache) {
                cache[cacheKey] = CachedSearch(
                    tracks = result,
                    didYouMean = parsedDidYouMean,
                    showingResultsFor = parsedShowingResultsFor,
                    topResult = parsedTopResult,
                    chips = parsedChips,
                    continuations = continuationsMap,
                    at = nowMsProvider()
                )
            }
        }
        runCatching {
            Log.d(TAG, "search filter=$normFilter resultCount=${result.size} cont=${nextContinuation != null} top=${parsedTopResult?.title} dym=${parsedDidYouMean?.correctedQuery}")
        }
        InnerTubePagedResult(result, continuationsMap)
    }

    private fun outTracksAdd(outTracks: MutableList<Track>, track: Track) {
        outTracks.add(track)
    }

    private fun TwoRowItem.toTrack(): Track {
        return Track(
            id = browseId ?: id,
            title = title,
            artist = subtitle ?: "",
            artworkUrl = upgradeYoutubeArtworkUrl(thumbnailUrl),
            provider = ProviderId.YOUTUBE_MUSIC,
            albumId = if (pageType == "album") browseId else null,
            artistChannelId = if (pageType == "artist") browseId else null,
            type = pageType
        )
    }

    private fun parseMusicResponsiveListItem(renderer: JsonObject): Track? {
        val flexColumns = renderer["flexColumns"]?.jsonArray ?: return null
        if (flexColumns.isEmpty()) return null

        // Column 0: Title and Video ID
        val col0Runs = flexColumns.getOrNull(0)?.jsonObject
            ?.get("musicResponsiveListItemFlexColumnRenderer")?.jsonObject
            ?.get("text")?.jsonObject?.get("runs")?.jsonArray
        val title = col0Runs?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull ?: "Unknown"

        val navEndpoint = col0Runs?.firstOrNull()?.jsonObject?.get("navigationEndpoint")?.jsonObject
        val videoId = navEndpoint?.get("watchEndpoint")?.jsonObject?.get("videoId")?.jsonPrimitive?.contentOrNull
            ?: renderer["playlistItemData"]?.jsonObject?.get("videoId")?.jsonPrimitive?.contentOrNull
            ?: return null

        // Column 1: Artist, Album, Duration
        val col1Runs = flexColumns.getOrNull(1)?.jsonObject
            ?.get("musicResponsiveListItemFlexColumnRenderer")?.jsonObject
            ?.get("text")?.jsonObject?.get("runs")?.jsonArray

        var artist = "Unknown Artist"
        var album: String? = null
        var durationMs = 0L

        if (col1Runs != null && col1Runs.isNotEmpty()) {
            val textParts = col1Runs.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }
                .filter { it != " • " && it != "•" }

            if (textParts.isNotEmpty()) {
                artist = textParts[0]
            }
            if (textParts.size > 1) {
                // Check if last part is duration like "3:45"
                val lastPart = textParts.last()
                val parsedDuration = parseDuration(lastPart)
                if (parsedDuration > 0) {
                    durationMs = parsedDuration
                    if (textParts.size > 2) {
                        album = textParts[1]
                    }
                } else {
                    album = lastPart
                }
            }
        }

        // Thumbnail
        val thumbnails = renderer["thumbnail"]?.jsonObject
            ?.get("musicThumbnailRenderer")?.jsonObject
            ?.get("thumbnail")?.jsonObject?.get("thumbnails")?.jsonArray
        val rawUrl = thumbnails?.lastOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
        val artworkUrl = upgradeYoutubeArtworkUrl(rawUrl)

        return Track(
            id = videoId,
            title = title,
            artist = artist,
            album = album ?: "",
            artworkUrl = artworkUrl,
            durationMs = durationMs,
            provider = ProviderId.YOUTUBE_MUSIC,
            youtubeVideoId = videoId,
            isOfficial = true
        )
    }

    private fun parseDuration(text: String): Long {
        val parts = text.split(":")
        return when (parts.size) {
            2 -> {
                val mins = parts[0].toLongOrNull() ?: 0L
                val secs = parts[1].toLongOrNull() ?: 0L
                (mins * 60 + secs) * 1000L
            }
            3 -> {
                val hrs = parts[0].toLongOrNull() ?: 0L
                val mins = parts[1].toLongOrNull() ?: 0L
                val secs = parts[2].toLongOrNull() ?: 0L
                (hrs * 3600 + mins * 60 + secs) * 1000L
            }
            else -> 0L
        }
    }

    suspend fun streamUrl(videoId: String): String? = withContext(Dispatchers.IO) {
        val requestBody = buildAndroidPlayerContext(videoId)
        val root = postInnerTube("player", requestBody) ?: return@withContext null

        try {
            val streamingData = root["streamingData"]?.jsonObject ?: return@withContext null
            val adaptiveFormats = streamingData["adaptiveFormats"]?.jsonArray
                ?: streamingData["formats"]?.jsonArray
                ?: return@withContext null

            // Prioritize audio/mp4 (M4A) or audio/webm
            var bestUrl: String? = null
            var bestBitrate = 0L

            for (fmt in adaptiveFormats) {
                val obj = fmt.jsonObject
                val mimeType = obj["mimeType"]?.jsonPrimitive?.contentOrNull ?: ""
                val url = obj["url"]?.jsonPrimitive?.contentOrNull
                val bitrate = obj["bitrate"]?.jsonPrimitive?.longOrNull ?: 0L

                if (!url.isNullOrBlank() && mimeType.startsWith("audio/")) {
                    if (bestUrl == null || (mimeType.contains("audio/mp4") && bitrate >= bestBitrate)) {
                        bestUrl = url
                        bestBitrate = bitrate
                    }
                }
            }
            bestUrl
        } catch (e: Exception) {
            Log.w(TAG, "Error resolving stream for videoId $videoId: ${e.message}")
            null
        }
    }

    override suspend fun getPlaybackSource(track: Track): PlaybackSource? {
        return getPlaybackSource(track, "auto")
    }

    suspend fun getPlaybackSource(track: Track, quality: String): PlaybackSource? {
        val videoId = track.youtubeVideoId ?: track.id
        if (videoId.isBlank()) return null
        val resolved = streamUrl(videoId) ?: return null
        return PlaybackSource(
            streamUrl = resolved,
            format = "M4A",
            provider = ProviderId.YOUTUBE_MUSIC
        )
    }

    suspend fun getTrack(trackId: String): Track? = withContext(Dispatchers.IO) {
        val results = search(trackId)
        results.firstOrNull { it.id == trackId || it.youtubeVideoId == trackId }
            ?: results.firstOrNull()
    }

    suspend fun getHomeSections(): List<Track> = withContext(Dispatchers.IO) {
        val requestBody = """
            {
                "context": {
                    "client": {
                        "clientName": "WEB_REMIX",
                        "clientVersion": "$CLIENT_VERSION",
                        "hl": "en",
                        "gl": "IN"
                    }
                },
                "browseId": "FEmusic_home"
            }
        """.trimIndent()

        val root = postInnerTube("browse", requestBody) ?: return@withContext emptyList()
        val tracks = mutableListOf<Track>()

        try {
            val tabs = root["contents"]?.jsonObject
                ?.get("singleColumnBrowseResultsRenderer")?.jsonObject
                ?.get("tabs")?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("tabRenderer")?.jsonObject
                ?.get("content")?.jsonObject
                ?.get("sectionListRenderer")?.jsonObject
                ?.get("contents")?.jsonArray ?: return@withContext emptyList()

            for (section in tabs) {
                val items = section.jsonObject["musicCarouselShelfRenderer"]?.jsonObject?.get("contents")?.jsonArray
                    ?: section.jsonObject["musicShelfRenderer"]?.jsonObject?.get("contents")?.jsonArray
                    ?: continue

                for (item in items) {
                    val itemObj = item.jsonObject
                    val renderer = itemObj["musicResponsiveListItemRenderer"]?.jsonObject
                    if (renderer != null) {
                        val track = parseMusicResponsiveListItem(renderer)
                        if (track != null) {
                            tracks.add(track)
                        }
                        continue
                    }
                    if (itemObj.containsKey("musicTwoRowItemRenderer")) {
                        InnerTubeXParser.parseTwoRowItem(itemObj)?.let { twoRow ->
                            tracks.add(twoRow.toTrack())
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error parsing home sections: ${e.message}")
        }

        val filtered = tracks.filter { !ContentQualityFilter.shouldReject(it) }
        TrackDeduplicator.deduplicate(filtered)
    }

    suspend fun getMoodsAndGenres(): MoodGenreCatalog = withContext(Dispatchers.IO) {
        val now = nowMsProvider()
        MoodGenreCache.get(now)?.let { cached ->
            Log.d(TAG, "moods moods=${cached.moods.size} genres=${cached.genres.size} hit=true")
            return@withContext cached
        }

        val requestBody = """
            {
                "context": {
                    "client": {
                        "clientName": "WEB_REMIX",
                        "clientVersion": "$CLIENT_VERSION",
                        "hl": "en",
                        "gl": "IN"
                    }
                },
                "browseId": "FEmusic_moods_and_genres"
            }
        """.trimIndent()

        val root = try {
            postInnerTube("browse", requestBody)
        } catch (e: Exception) {
            Log.w(TAG, "Failed fetching moods_and_genres: ${e.message}")
            null
        }
        if (root == null) {
            return@withContext MoodGenreCache.getStale() ?: MoodGenreCatalog(emptyList(), emptyList(), now)
        }

        val moods = mutableListOf<MoodGenreItem>()
        val genres = mutableListOf<MoodGenreItem>()
        try {
            val sections = root["contents"]?.jsonObject
                ?.get("singleColumnBrowseResultsRenderer")?.jsonObject
                ?.get("tabs")?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("tabRenderer")?.jsonObject
                ?.get("content")?.jsonObject
                ?.get("sectionListRenderer")?.jsonObject
                ?.get("contents")?.jsonArray

            if (sections == null) {
                Log.d(TAG, "moods shape=${root.keys}")
                return@withContext MoodGenreCatalog(emptyList(), emptyList(), now)
            }

            val moodKeywords = listOf("workout", "chill", "focus", "party", "sleep", "energy", "feel good", "romance")
            for (section in sections) {
                val secObj = section.jsonObject
                val items = secObj["musicCarouselShelfRenderer"]?.jsonObject?.get("contents")?.jsonArray
                    ?: secObj["gridRenderer"]?.jsonObject?.get("items")?.jsonArray
                    ?: continue

                for (item in items) {
                    val nav = item.jsonObject["musicNavigationButtonRenderer"]?.jsonObject ?: continue
                    val label = nav["buttonText"]?.jsonObject
                        ?.get("runs")?.jsonArray?.firstOrNull()?.jsonObject
                        ?.get("text")?.jsonPrimitive?.contentOrNull?.trim()
                        ?: continue
                    val params = nav["clickCommand"]?.jsonObject
                        ?.get("browseEndpoint")?.jsonObject
                        ?.get("params")?.jsonPrimitive?.contentOrNull
                        ?: nav["navigationEndpoint"]?.jsonObject
                            ?.get("browseEndpoint")?.jsonObject
                            ?.get("params")?.jsonPrimitive?.contentOrNull
                        ?: nav["clickTrackingParams"]?.jsonPrimitive?.contentOrNull
                        ?: continue

                    val lower = label.lowercase()
                    val kind = if (moodKeywords.any { lower.contains(it) }) Kind.MOOD else Kind.GENRE
                    val entry = MoodGenreItem(label = label, params = params, kind = kind)
                    if (kind == Kind.MOOD) moods.add(entry) else genres.add(entry)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error parsing moods_and_genres: ${e.message}")
        }

        if (moods.isEmpty() && genres.isEmpty()) {
            Log.d(TAG, "moods shape=${root.keys}")
            return@withContext MoodGenreCache.getStale() ?: MoodGenreCatalog(emptyList(), emptyList(), now)
        }

        val catalog = MoodGenreCatalog(
            moods = moods.distinctBy { it.params },
            genres = genres.distinctBy { it.params },
            fetchedAt = now
        )
        MoodGenreCache.put(catalog)
        Log.d(TAG, "moods moods=${catalog.moods.size} genres=${catalog.genres.size} hit=false")
        catalog
    }

    suspend fun getAlbum(albumId: String): List<Track> = withContext(Dispatchers.IO) {
        val browseId = if (albumId.startsWith("MPREb_")) albumId else "MPREb_$albumId"
        val requestBody = """
            {
                "context": {
                    "client": {
                        "clientName": "WEB_REMIX",
                        "clientVersion": "$CLIENT_VERSION",
                        "hl": "en",
                        "gl": "IN"
                    }
                },
                "browseId": "$browseId"
            }
        """.trimIndent()

        val root = postInnerTube("browse", requestBody) ?: return@withContext emptyList()
        val tracks = mutableListOf<Track>()

        try {
            val contents = root["contents"]?.jsonObject
                ?.get("twoColumnBrowseResultsRenderer")?.jsonObject
                ?.get("secondaryContents")?.jsonObject
                ?.get("sectionListRenderer")?.jsonObject
                ?.get("contents")?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("musicShelfRenderer")?.jsonObject
                ?.get("contents")?.jsonArray ?: return@withContext emptyList()

            for (item in contents) {
                val renderer = item.jsonObject["musicResponsiveListItemRenderer"]?.jsonObject ?: continue
                val track = parseMusicResponsiveListItem(renderer)
                if (track != null) tracks.add(track)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error parsing album $albumId: ${e.message}")
        }
        tracks
    }

    suspend fun getArtist(artistId: String): List<Track> = withContext(Dispatchers.IO) {
        val browseId = if (artistId.startsWith("UC")) artistId else "UC$artistId"
        val requestBody = """
            {
                "context": {
                    "client": {
                        "clientName": "WEB_REMIX",
                        "clientVersion": "$CLIENT_VERSION",
                        "hl": "en",
                        "gl": "IN"
                    }
                },
                "browseId": "$browseId"
            }
        """.trimIndent()

        val root = postInnerTube("browse", requestBody) ?: return@withContext emptyList()
        val tracks = mutableListOf<Track>()

        try {
            val tabs = root["contents"]?.jsonObject
                ?.get("singleColumnBrowseResultsRenderer")?.jsonObject
                ?.get("tabs")?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("tabRenderer")?.jsonObject
                ?.get("content")?.jsonObject
                ?.get("sectionListRenderer")?.jsonObject
                ?.get("contents")?.jsonArray ?: return@withContext emptyList()

            for (section in tabs) {
                val shelfContents = section.jsonObject["musicShelfRenderer"]?.jsonObject?.get("contents")?.jsonArray
                    ?: section.jsonObject["musicCarouselShelfRenderer"]?.jsonObject?.get("contents")?.jsonArray
                    ?: continue

                for (item in shelfContents) {
                    val itemObj = item.jsonObject
                    val renderer = itemObj["musicResponsiveListItemRenderer"]?.jsonObject
                    if (renderer != null) {
                        val track = parseMusicResponsiveListItem(renderer)
                        if (track != null) tracks.add(track)
                        continue
                    }
                    if (itemObj.containsKey("musicTwoRowItemRenderer")) {
                        InnerTubeXParser.parseTwoRowItem(itemObj)?.let { twoRow ->
                            tracks.add(twoRow.toTrack())
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error parsing artist $artistId: ${e.message}")
        }
        tracks.filter { !ContentQualityFilter.shouldReject(it) }
    }

    suspend fun getPlaylist(playlistId: String): List<Track> = withContext(Dispatchers.IO) {
        val browseId = if (playlistId.startsWith("VL")) playlistId else "VL$playlistId"
        val requestBody = """
            {
                "context": {
                    "client": {
                        "clientName": "WEB_REMIX",
                        "clientVersion": "$CLIENT_VERSION",
                        "hl": "en",
                        "gl": "IN"
                    }
                },
                "browseId": "$browseId"
            }
        """.trimIndent()

        val root = postInnerTube("browse", requestBody) ?: return@withContext emptyList()
        val tracks = mutableListOf<Track>()

        try {
            val contents = root["contents"]?.jsonObject
                ?.get("twoColumnBrowseResultsRenderer")?.jsonObject
                ?.get("secondaryContents")?.jsonObject
                ?.get("sectionListRenderer")?.jsonObject
                ?.get("contents")?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("musicPlaylistShelfRenderer")?.jsonObject
                ?.get("contents")?.jsonArray ?: return@withContext emptyList()

            for (item in contents) {
                val renderer = item.jsonObject["musicResponsiveListItemRenderer"]?.jsonObject ?: continue
                val track = parseMusicResponsiveListItem(renderer)
                if (track != null) tracks.add(track)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error parsing playlist $playlistId: ${e.message}")
        }
        tracks
    }

    suspend fun getSearchSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        val escaped = query.replace("\"", "\\\"").replace("\n", " ").trim()
        if (escaped.isBlank()) return@withContext emptyList()
        val requestBody = """
            {
                "context": {
                    "client": {
                        "clientName": "WEB_REMIX",
                        "clientVersion": "$CLIENT_VERSION",
                        "hl": "en",
                        "gl": "IN"
                    }
                },
                "input": "$escaped"
            }
        """.trimIndent()

        val root = postInnerTube("music/get_search_suggestions", requestBody) ?: return@withContext emptyList()
        val suggestions = mutableListOf<String>()
        try {
            val contents = root["contents"]?.jsonArray ?: return@withContext emptyList()
            for (section in contents) {
                val items = section.jsonObject["searchSuggestionsSectionRenderer"]
                    ?.jsonObject?.get("contents")?.jsonArray ?: continue
                for (item in items) {
                    val runs = item.jsonObject["searchSuggestionRenderer"]
                        ?.jsonObject?.get("suggestion")
                        ?.jsonObject?.get("runs")?.jsonArray
                    val text = runs?.joinToString("") {
                        it.jsonObject["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    }?.trim()
                    if (!text.isNullOrBlank()) {
                        suggestions.add(text)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error parsing search suggestions for '$query': ${e.message}")
        }
        suggestions.distinct()
    }

    suspend fun getRadioPlaylist(videoId: String): List<Track> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isBlank()) return@withContext emptyList()
        val requestBody = """
            {
                "context": {
                    "client": {
                        "clientName": "WEB_REMIX",
                        "clientVersion": "$CLIENT_VERSION",
                        "hl": "en",
                        "gl": "IN"
                    }
                },
                "playlistId": "RDAMVM$cleanId"
            }
        """.trimIndent()

        val root = postInnerTube("next", requestBody) ?: return@withContext emptyList()
        val tracks = mutableListOf<Track>()
        try {
            val contents = root["contents"]?.jsonObject
                ?.get("singleColumnMusicWatchNextResultsRenderer")?.jsonObject
                ?.get("tabbedRenderer")?.jsonObject
                ?.get("watchNextTabbedResultsRenderer")?.jsonObject
                ?.get("tabs")?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("tabRenderer")?.jsonObject
                ?.get("content")?.jsonObject
                ?.get("musicQueueRenderer")?.jsonObject
                ?.get("content")?.jsonObject
                ?.get("playlistPanelRenderer")?.jsonObject
                ?.get("contents")?.jsonArray ?: return@withContext emptyList()

            for (item in contents) {
                val renderer = item.jsonObject["playlistPanelVideoRenderer"]?.jsonObject ?: continue
                val vid = renderer["videoId"]?.jsonPrimitive?.contentOrNull ?: continue
                val title = renderer["title"]?.jsonObject?.get("runs")?.jsonArray
                    ?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull ?: continue
                val artist = renderer["longBylineText"]?.jsonObject?.get("runs")?.jsonArray
                    ?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull ?: "Unknown Artist"
                val rawThumb = renderer["thumbnail"]?.jsonObject?.get("thumbnails")?.jsonArray
                    ?.lastOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
                val thumb = upgradeYoutubeArtworkUrl(rawThumb)
                val videoType = renderer["navigationEndpoint"]?.jsonObject
                    ?.get("watchEndpoint")?.jsonObject
                    ?.get("watchEndpointMusicSupportedConfigs")?.jsonObject
                    ?.get("watchEndpointMusicConfig")?.jsonObject
                    ?.get("musicVideoType")?.jsonPrimitive?.contentOrNull
                val normalizedType = when {
                    videoType?.contains("ATV") == true -> "ATV"
                    videoType?.contains("OMV") == true -> "OMV"
                    videoType?.contains("UGC") == true -> "UGC"
                    else -> null
                }
                tracks.add(
                    Track(
                        id = vid,
                        title = title,
                        artist = artist,
                        album = "",
                        artworkUrl = thumb,
                        durationMs = 0L,
                        provider = ProviderId.YOUTUBE_MUSIC,
                        youtubeVideoId = vid,
                        videoType = normalizedType,
                        isOfficial = normalizedType == "ATV" || normalizedType == "OMV"
                    )
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error parsing RDAMVM radio for '$videoId': ${e.message}")
        }
        tracks.filter { !ContentQualityFilter.shouldReject(it) }
    }

    private fun upgradeYoutubeArtworkUrl(rawUrl: String?): String? {
        return rawUrl
            ?.replace(Regex("=w\\d+-h\\d+"), "=w1200-h1200")
            ?.replace("hqdefault.jpg", "maxresdefault.jpg")
            ?.replace("mqdefault.jpg", "maxresdefault.jpg")
            ?.replace("sddefault.jpg", "maxresdefault.jpg")
    }
}
