package com.mue.feature.search

import android.content.Context
import android.os.SystemClock
import android.util.LruCache
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mue.core.datastore.SearchHistoryItem
import com.mue.core.datastore.SearchHistoryRepository
import com.mue.core.datastore.SecureStore
import com.mue.core.datastore.SettingsDataStore
import com.mue.core.model.PlaybackState
import com.mue.core.model.ProviderId
import com.mue.core.model.Track
import com.mue.core.network.ArtistApiClient
import com.mue.core.network.NetworkMonitor
import com.mue.core.network.YtmArtistSearchItemDto
import com.mue.core.player.PlayerController
import com.mue.core.player.TrackLinkResolver
import com.mue.core.providers.InnerTubeXProvider
import com.mue.core.providers.LanguageDetector
import com.mue.core.providers.LanguageFilter
import com.mue.core.providers.MoodGenreCatalog
import com.mue.core.providers.MoodGenreItem
import com.mue.core.providers.SearchCoordinator
import com.mue.core.providers.SearchIntentKind
import com.mue.core.providers.SearchRelevanceScorer
import com.mue.core.providers.SearchSuggestionEngine
import com.mue.core.providers.Suggestions
import com.mue.core.providers.ServerYouTubeProvider
import com.mue.core.providers.YtmAlbumDto
import com.mue.core.providers.YtmPlaylistDto
import com.mue.core.providers.YtmSearchResponse
import com.mue.core.providers.YtmTopResultDto
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject

enum class SearchCategory(val label: String) {
    ALL("All"),
    SONGS("Songs"),
    VIDEOS("Videos"),
    ALBUMS("Albums"),
    ARTISTS("Artists"),
    PLAYLISTS("Playlists");

    companion object {
        val defaultOrder: List<SearchCategory> = entries.toList()
    }
}

sealed interface TopResult {
    data class TrackResult(val track: Track) : TopResult
    data class ArtistResult(val artist: YtmArtistSearchItemDto) : TopResult
    data class AlbumResult(val album: YtmAlbumDto) : TopResult
}

data class SearchAllResults(
    val topResult: TopResult? = null,
    val songs: List<Track> = emptyList(),
    val videos: List<Track> = emptyList(),
    val albums: List<YtmAlbumDto> = emptyList(),
    val artists: List<YtmArtistSearchItemDto> = emptyList(),
    val playlists: List<YtmPlaylistDto> = emptyList(),
    val continuations: Map<String, String?>? = null,
)

data class DidYouMeanState(
    val corrected: String,
    val original: String?,
    val fromShowingResultsFor: Boolean = false
)

data class CategoryPage(
    val items: List<Any> = emptyList(),
    val continuation: String? = null,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val winnerProvider: String? = null,
    val errorPage: Boolean = false
)

data class SearchUiState(
    val topResult: TopResult? = null,
    val songs: List<Track> = emptyList(),
    val videos: List<Track> = emptyList(),
    val albums: List<Track> = emptyList(),
    val artists: List<YtmArtistSearchItemDto> = emptyList(),
    val playlists: List<Track> = emptyList(),
    val pages: Map<SearchCategory, CategoryPage> = emptyMap()
)

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
data class SearchNavEvent(val kind: Kind, val id: String) {
    enum class Kind { ALBUM, ARTIST, PLAYLIST }
}

@HiltViewModel
class SearchViewModel @Inject constructor(
    private val searchCoordinator: SearchCoordinator,
    private val searchSuggestionEngine: SearchSuggestionEngine,
    private val innerTubeXProvider: InnerTubeXProvider,
    private val serverYouTubeProvider: ServerYouTubeProvider,
    private val playerController: PlayerController,
    private val trackLinkResolver: TrackLinkResolver,
    private val searchHistoryRepository: SearchHistoryRepository,
    private val artistApiClient: ArtistApiClient,
    private val secureStore: SecureStore,
    private val settingsDataStore: SettingsDataStore,
    private val networkMonitor: NetworkMonitor,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _selectedCategory = MutableStateFlow(SearchCategory.ALL)
    val selectedCategory: StateFlow<SearchCategory> = _selectedCategory.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _isQueryPending = MutableStateFlow(false)
    val isQueryPending: StateFlow<Boolean> = _isQueryPending.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _navEvents = MutableStateFlow<SearchNavEvent?>(null)
    val navEvents: StateFlow<SearchNavEvent?> = _navEvents.asStateFlow()

    fun consumeNavEvent() {
        _navEvents.value = null
    }

    fun clearError() {
        _error.value = null
    }

    val playerState: StateFlow<PlaybackState> = playerController.state

    val recentSearches: StateFlow<List<SearchHistoryItem>> = searchHistoryRepository
        .getRecentSearches()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private data class SearchRequest(
        val query: String,
        val forceRefresh: Boolean = false
    )

    private data class SearchBundle(
        val allResults: SearchAllResults,
        val uiState: SearchUiState,
        val resolvedArtistId: String?,
        val cachedAtMs: Long
    )

    private val searchCache = LruCache<String, SearchBundle>(100)
    private val SEARCH_CACHE_TTL_MS = 5 * 60 * 1000L

    private fun searchCacheKey(query: String, filter: String = "all"): String =
        "${query.trim().lowercase()}|${filter.lowercase()}"

    private val _allResults = MutableStateFlow(SearchAllResults())
    val allResults: StateFlow<SearchAllResults> = _allResults.asStateFlow()

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    private val _songsResults = MutableStateFlow<List<Track>>(emptyList())
    val songsResults: StateFlow<List<Track>> = _songsResults.asStateFlow()

    private val _videosResults = MutableStateFlow<List<Track>>(emptyList())
    val videosResults: StateFlow<List<Track>> = _videosResults.asStateFlow()

    private val _albumsResults = MutableStateFlow<List<Track>>(emptyList())
    val albumsResults: StateFlow<List<Track>> = _albumsResults.asStateFlow()

    private val _playlistsResults = MutableStateFlow<List<Track>>(emptyList())
    val playlistsResults: StateFlow<List<Track>> = _playlistsResults.asStateFlow()

    private val _searchResults = MutableStateFlow<List<Track>>(emptyList())
    val searchResults: StateFlow<List<Track>> = _searchResults.asStateFlow()

    val rawResults: StateFlow<List<Track>> = _searchResults.asStateFlow()

    private val _artistResults = MutableStateFlow<List<YtmArtistSearchItemDto>>(emptyList())
    val artistResults: StateFlow<List<YtmArtistSearchItemDto>> = _artistResults.asStateFlow()

    private val _resolvedArtistId = MutableStateFlow<String?>(null)
    val resolvedArtistId: StateFlow<String?> = _resolvedArtistId.asStateFlow()

    private val _suggestions = MutableStateFlow(Suggestions())
    val suggestions: StateFlow<Suggestions> = _suggestions.asStateFlow()

    private val _isSuggestionsLoading = MutableStateFlow(false)
    val isSuggestionsLoading: StateFlow<Boolean> = _isSuggestionsLoading.asStateFlow()

    private val _didYouMean = MutableStateFlow<DidYouMeanState?>(null)
    val didYouMean: StateFlow<DidYouMeanState?> = _didYouMean.asStateFlow()

    private val _searchIntent = MutableStateFlow<SearchIntent>(SearchIntent.GENERIC)
    val searchIntent: StateFlow<SearchIntent> = _searchIntent.asStateFlow()

    private val _showVideos = MutableStateFlow(false)
    val showVideos: StateFlow<Boolean> = _showVideos.asStateFlow()

    private fun baseCategories(showVideos: Boolean): List<SearchCategory> =
        if (showVideos) SearchCategory.defaultOrder
        else SearchCategory.defaultOrder.filter { it != SearchCategory.VIDEOS }

    private val _orderedCategories = MutableStateFlow(baseCategories(false))
    val orderedCategories: StateFlow<List<SearchCategory>> = _orderedCategories.asStateFlow()

    private val _blockedCount = MutableStateFlow(0)
    val blockedCount: StateFlow<Int> = _blockedCount.asStateFlow()

    private val _softWarn = MutableStateFlow<String?>(null)
    val softWarn: StateFlow<String?> = _softWarn.asStateFlow()

    private val _languageFilter = MutableStateFlow<LanguageFilter>(LanguageFilter.None)
    val languageFilter: StateFlow<LanguageFilter> = _languageFilter.asStateFlow()

    private val _moodGenreFilter = MutableStateFlow<MoodGenreItem?>(null)
    val moodGenreFilter: StateFlow<MoodGenreItem?> = _moodGenreFilter.asStateFlow()

    private val _moodGenreCatalog = MutableStateFlow<MoodGenreCatalog?>(null)
    val moodGenreCatalog: StateFlow<MoodGenreCatalog?> = _moodGenreCatalog.asStateFlow()

    fun refreshMoodGenreCatalog() {
        viewModelScope.launch {
            val catalog = innerTubeXProvider.getMoodsAndGenres()
            _moodGenreCatalog.value = catalog
            val storedParams = settingsDataStore.searchMoodGenreFilterFlow.first()
            if (storedParams.isNotBlank()) {
                val match = (catalog.moods + catalog.genres).firstOrNull { it.params == storedParams }
                if (match != null && _moodGenreFilter.value != match) {
                    _moodGenreFilter.value = match
                }
            }
        }
    }

    fun setMoodGenreFilter(item: MoodGenreItem?) {
        _moodGenreFilter.value = item
        viewModelScope.launch {
            settingsDataStore.setSearchMoodGenreFilter(item?.params ?: "")
        }
        val currentQ = _query.value.trim()
        if (currentQ.length >= 2 && extractYoutubeVideoId(currentQ) == null) {
            searchTrigger.trySend(SearchRequest(query = currentQ, forceRefresh = true))
        }
    }

    fun setLanguageFilter(filter: LanguageFilter) {
        _languageFilter.value = filter
        viewModelScope.launch {
            settingsDataStore.setSearchLanguageFilter(filter.toStorageKey())
        }
        val currentQ = _query.value.trim()
        if (currentQ.length >= 2 && extractYoutubeVideoId(currentQ) == null) {
            searchTrigger.trySend(SearchRequest(query = currentQ, forceRefresh = true))
        }
    }

    fun dismissSoftWarn() {
        _softWarn.value = null
    }

    val autoCorrectEnabled: StateFlow<Boolean> = settingsDataStore.searchAutoCorrectFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    fun applyCorrection() {
        val state = _didYouMean.value ?: return
        _didYouMean.value = null
        suppressedSuggestionQuery = state.corrected
        onQueryChange(state.corrected)
        submitSearch()
    }

    fun dismissDidYouMean() {
        _didYouMean.value = null
    }

    @Volatile
    private var suppressedSuggestionQuery: String? = null

    fun onSuggestionDismiss() {
        _suggestions.value = Suggestions()
    }

    private val searchTrigger = Channel<SearchRequest>(Channel.CONFLATED)
    @Volatile
    private var lastSubmittedQuery: String? = null
    @Volatile
    private var inFlightQuery: String? = null

    init {
        refreshMoodGenreCatalog()
        viewModelScope.launch {
            settingsDataStore.searchShowVideosFlow.collect { enabled ->
                _showVideos.value = enabled
                if (!enabled && _selectedCategory.value == SearchCategory.VIDEOS) {
                    _selectedCategory.value = SearchCategory.ALL
                    applyCategoryFromUiState(SearchCategory.ALL, _uiState.value)
                }
                val updatedOrder = SearchIntent.reorderCategories(baseCategories(enabled), _searchIntent.value)
                _orderedCategories.value = updatedOrder
                android.util.Log.d(
                    "SearchVM",
                    "showVideos=$enabled categories=${updatedOrder.joinToString(",") { it.label }}"
                )
            }
        }
        viewModelScope.launch {
            settingsDataStore.searchMoodGenreFilterFlow.collect { params ->
                if (params.isBlank()) {
                    _moodGenreFilter.value = null
                } else {
                    val cat = _moodGenreCatalog.value
                    val match = cat?.let { (it.moods + it.genres).firstOrNull { item -> item.params == params } }
                    if (match != null) {
                        _moodGenreFilter.value = match
                    }
                }
            }
        }
        viewModelScope.launch {
            settingsDataStore.searchLanguageFilterFlow.collect { raw ->
                val mapped = LanguageFilter.fromStorageKey(raw)
                if (_languageFilter.value != mapped) {
                    _languageFilter.value = mapped
                    val currentQ = _query.value.trim()
                    if (currentQ.length >= 2 && extractYoutubeVideoId(currentQ) == null) {
                        searchTrigger.trySend(SearchRequest(query = currentQ, forceRefresh = true))
                    }
                }
            }
        }

        val debouncedQuery = _query
            .debounce { q -> if (q.isBlank()) 0L else 300L }
            .distinctUntilChanged()

        viewModelScope.launch {
            _query
                .debounce { q -> if (q.isBlank()) 0L else 250L }
                .distinctUntilChanged()
                .collectLatest { rawQ ->
                    val q = rawQ.trim()
                    if (q.length < 2 || extractYoutubeVideoId(q) != null || q == suppressedSuggestionQuery) {
                        _suggestions.value = Suggestions()
                        _isSuggestionsLoading.value = false
                        return@collectLatest
                    }

                    // 1. Emit local suggestions + typo correction IMMEDIATELY
                    val localTracks = recentSearches.value
                        .mapNotNull { it.track }
                        .filter { it.title.contains(q, ignoreCase = true) || it.artist.contains(q, ignoreCase = true) }
                        .distinctBy { it.id.lowercase() }
                        .take(5)
                    val allLocalQueries = recentSearches.value
                        .filter { it.track == null }
                        .map { it.title }
                    val immediate = searchSuggestionEngine.localSuggestions(
                        query = q,
                        localCandidates = allLocalQueries,
                        localTracks = localTracks
                    )
                    _suggestions.value = immediate
                    android.util.Log.d(
                        "SearchViewModel",
                        "suggest local=${immediate.queries.size} queries, ${immediate.tracks.size} tracks"
                    )

                    // 2. Fetch remote suggestions in parallel ONCE (skip when offline)
                    if (!networkMonitor.isOnline()) {
                        _isSuggestionsLoading.value = false
                        return@collectLatest
                    }
                    _isSuggestionsLoading.value = true
                    val t0 = SystemClock.elapsedRealtime()
                    val remote = runCatching {
                        searchSuggestionEngine.getSuggestions(q, localCandidates = allLocalQueries)
                    }.getOrDefault(Suggestions())
                    val elapsedMs = SystemClock.elapsedRealtime() - t0
                    _isSuggestionsLoading.value = false
                    android.util.Log.d("SearchViewModel", "suggest remote elapsed=${elapsedMs}ms")

                    val mergedQueries = if (remote.queries.isNotEmpty()) {
                        remote.queries.take(5)
                    } else {
                        immediate.queries.take(5)
                    }
                    val mergedTracks = (localTracks.take(2) + remote.tracks)
                        .distinctBy { "${it.provider.name}:${it.id.lowercase()}" }
                        .take(5)
                    _suggestions.value = Suggestions(queries = mergedQueries, tracks = mergedTracks)
                }
        }

        viewModelScope.launch {
            debouncedQuery.collectLatest { rawQ ->
                val q = rawQ.trim()
                if (q.length < 2 || extractYoutubeVideoId(q) != null) {
                    lastSubmittedQuery = null
                    searchTrigger.trySend(SearchRequest(query = q, forceRefresh = false))
                    return@collectLatest
                }
                // Explicit IME submit already dispatched this query immediately; skip duplicate debounce trigger.
                if (q == lastSubmittedQuery) {
                    return@collectLatest
                }
                lastSubmittedQuery = null
                searchTrigger.trySend(SearchRequest(query = q, forceRefresh = false))
            }
        }

        viewModelScope.launch {
            searchTrigger.receiveAsFlow().collectLatest { request ->
                val q = request.query.trim()
                if (q.length < 2 || extractYoutubeVideoId(q) != null) {
                    lastSubmittedQuery = null
                    _didYouMean.value = null
                    _blockedCount.value = 0
                    _softWarn.value = null
                    _searchIntent.value = SearchIntent.GENERIC
                    _orderedCategories.value = baseCategories(_showVideos.value)
                    _isLoading.value = false
                    _resolvedArtistId.value = null
                    _allResults.value = SearchAllResults()
                    _uiState.value = SearchUiState()
                    _songsResults.value = emptyList()
                    _videosResults.value = emptyList()
                    _albumsResults.value = emptyList()
                    _playlistsResults.value = emptyList()
                    _searchResults.value = emptyList()
                    _artistResults.value = emptyList()
                    return@collectLatest
                }
                executeSearch(q, forceRefresh = request.forceRefresh)
            }
        }

        viewModelScope.launch {
            rawResults.collect { tracks ->
                val top3 = tracks.take(3)
                if (top3.isNotEmpty()) {
                    val imageLoader = SingletonImageLoader.get(context)
                    top3.forEach { track ->
                        val url = track.artworkUrl
                        if (!url.isNullOrBlank()) {
                            imageLoader.enqueue(
                                ImageRequest.Builder(context)
                                    .data(url)
                                    .size(96, 96)
                                    .crossfade(false)
                                    .allowHardware(true)
                                    .build()
                            )
                        }
                    }
                }
            }
        }
    }

    private fun applyCachedSearch(q: String): Boolean {
        val key = searchCacheKey(q, "all")
        val bundle = searchCache.get(key) ?: return false
        if (SystemClock.elapsedRealtime() - bundle.cachedAtMs > SEARCH_CACHE_TTL_MS) {
            searchCache.remove(key)
            return false
        }

        _allResults.value = bundle.allResults
        _uiState.value = bundle.uiState
        _songsResults.value = bundle.uiState.songs
        _videosResults.value = bundle.uiState.videos
        _albumsResults.value = bundle.uiState.albums
        _playlistsResults.value = bundle.uiState.playlists
        _resolvedArtistId.value = bundle.resolvedArtistId
        applyCategoryFromUiState(_selectedCategory.value, bundle.uiState)
        _isLoading.value = false
        _error.value = null
        return true
    }

    private fun reconcileTopResult(fullSearch: YtmSearchResponse?, songsRow1: Track?): TopResult? {
        val intent = _searchIntent.value
        val cardHeader = searchCoordinator.getLastTopResult()
        if (fullSearch?.topResult == null && cardHeader != null) {
            when {
                intent == SearchIntent.ARTIST || cardHeader.kind == "artist" -> {
                    val artistDto = _artistResults.value.firstOrNull()
                    if (artistDto != null) return TopResult.ArtistResult(artistDto)
                }
                intent == SearchIntent.ALBUM || cardHeader.kind == "album" -> {
                    val albumDto = YtmAlbumDto(
                        id = cardHeader.browseId,
                        title = cardHeader.title,
                        subtitle = cardHeader.subtitle,
                        artworkUrl = cardHeader.thumbnailUrl
                    )
                    return TopResult.AlbumResult(albumDto)
                }
                cardHeader.videoId != null -> {
                    val cardTrack = Track(
                        id = cardHeader.videoId!!,
                        title = cardHeader.title,
                        artist = cardHeader.subtitle ?: "Unknown Artist",
                        artworkUrl = cardHeader.thumbnailUrl,
                        provider = ProviderId.YOUTUBE_MUSIC,
                        youtubeVideoId = cardHeader.videoId
                    )
                    return TopResult.TrackResult(cardTrack)
                }
            }
        }
        val rawTop = resolveTopResult(fullSearch?.topResult, songsRow1)
        return if (rawTop is TopResult.TrackResult && songsRow1 != null) {
            val tr = rawTop.track
            val trCleanTitle = tr.title.lowercase().substringBefore("(").trim()
            val row1CleanTitle = songsRow1.title.lowercase().substringBefore("(").trim()
            val artistOverlap = songsRow1.artist.contains(tr.artist, ignoreCase = true) ||
                tr.artist.contains(songsRow1.artist, ignoreCase = true) ||
                songsRow1.artist.split(",").any { part ->
                    val cleanPart = part.trim()
                    cleanPart.isNotEmpty() && tr.artist.contains(cleanPart, ignoreCase = true)
                }
            if (tr.id == songsRow1.id ||
                tr.title.equals(songsRow1.title, ignoreCase = true) ||
                (trCleanTitle.isNotBlank() && trCleanTitle == row1CleanTitle && artistOverlap)
            ) {
                TopResult.TrackResult(songsRow1)
            } else {
                rawTop
            }
        } else {
            rawTop
        }
    }

    private suspend fun executeSearch(q: String, forceRefresh: Boolean = false) {
        val cleanQ = q.trim()
        val startMs = SystemClock.elapsedRealtime()
        val blockEnabled = settingsDataStore.searchBlockLowRelevanceFlow.first()
        val activeLangFilter = _languageFilter.value
        val activeMoodGenre = _moodGenreFilter.value
        if (!forceRefresh && blockEnabled && activeLangFilter == LanguageFilter.None && activeMoodGenre == null && applyCachedSearch(cleanQ)) {
            _isQueryPending.value = false
            val doneMs = SystemClock.elapsedRealtime()
            val elapsed = doneMs - startMs
            android.util.Log.d("SearchViewModel", "Search: songs ready q=$cleanQ t=$doneMs elapsed=${elapsed}ms")
            android.util.Log.d("SearchViewModel", "Search: all ready q=$cleanQ elapsed=${elapsed}ms")
            return
        }

        if (!networkMonitor.isOnline()) {
            inFlightQuery = null
            _isLoading.value = false
            _isQueryPending.value = false
            _error.value = "Couldn't load results. Check your connection."
            android.util.Log.d(
                "SearchViewModel",
                "offline-or-error elapsed=${SystemClock.elapsedRealtime() - startMs}ms"
            )
            return
        }

        inFlightQuery = cleanQ
        _didYouMean.value = null
        _blockedCount.value = 0
        _softWarn.value = null
        _isLoading.value = true
        _error.value = null

        try {
            // Route through SearchCoordinator (InnerTubeX primary, hedged Server fallback)
            coroutineScope {
                val artistsDeferred = async { artistApiClient.searchArtists(cleanQ) }

                val stateMutex = Mutex()
                var fullSearch: YtmSearchResponse? = null
                var resolvedSongs: List<Track> = emptyList()
                var resolvedVideos: List<Track> = emptyList()
                var resolvedAlbums: List<YtmAlbumDto> = emptyList()
                var resolvedAlbumTracks: List<Track> = emptyList()
                var resolvedArtists: List<YtmArtistSearchItemDto> = emptyList()
                var resolvedPlaylists: List<YtmPlaylistDto> = emptyList()
                var resolvedPlaylistTracks: List<Track> = emptyList()
                var resolvedTop: TopResult? = null
                var coordinatorNonEmpty = false
                var resolvedWinnerProvider: String? = null
                var resolvedContinuations: Map<String, String?> = emptyMap()

                fun publishSnapshotLocked(stopSpinner: Boolean = false) {
                    val all = SearchAllResults(
                        topResult = resolvedTop,
                        songs = resolvedSongs,
                        videos = resolvedVideos,
                        albums = resolvedAlbums,
                        artists = resolvedArtists,
                        playlists = resolvedPlaylists,
                        continuations = resolvedContinuations.ifEmpty { fullSearch?.continuations }
                    )
                    val songsToken = resolvedContinuations["songs"]
                        ?: resolvedContinuations["all"]
                        ?: fullSearch?.continuations?.get("songs")
                        ?: fullSearch?.continuation
                    val videosToken = resolvedContinuations["videos"] ?: fullSearch?.continuations?.get("videos")
                    val albumsToken = resolvedContinuations["albums"] ?: fullSearch?.continuations?.get("albums")
                    val playlistsToken = resolvedContinuations["playlists"] ?: fullSearch?.continuations?.get("playlists")
                    val winner = resolvedWinnerProvider ?: if (fullSearch != null) "server-youtubei" else null
                    val existingPages = _uiState.value.pages
                    val updatedPages = existingPages.toMutableMap().apply {
                        put(
                            SearchCategory.SONGS,
                            CategoryPage(
                                items = resolvedSongs,
                                continuation = songsToken,
                                isLoadingMore = false,
                                hasMore = !songsToken.isNullOrBlank(),
                                winnerProvider = winner
                            )
                        )
                        if (resolvedVideos.isNotEmpty()) {
                            put(
                                SearchCategory.VIDEOS,
                                CategoryPage(
                                    items = resolvedVideos,
                                    continuation = videosToken,
                                    isLoadingMore = false,
                                    hasMore = !videosToken.isNullOrBlank(),
                                    winnerProvider = winner
                                )
                            )
                        }
                        if (resolvedAlbumTracks.isNotEmpty()) {
                            put(
                                SearchCategory.ALBUMS,
                                CategoryPage(
                                    items = resolvedAlbumTracks,
                                    continuation = albumsToken,
                                    isLoadingMore = false,
                                    hasMore = !albumsToken.isNullOrBlank(),
                                    winnerProvider = winner
                                )
                            )
                        }
                        if (resolvedPlaylistTracks.isNotEmpty()) {
                            put(
                                SearchCategory.PLAYLISTS,
                                CategoryPage(
                                    items = resolvedPlaylistTracks,
                                    continuation = playlistsToken,
                                    isLoadingMore = false,
                                    hasMore = !playlistsToken.isNullOrBlank(),
                                    winnerProvider = winner
                                )
                            )
                        }
                        put(
                            SearchCategory.ARTISTS,
                            CategoryPage(
                                items = resolvedArtists,
                                continuation = null,
                                isLoadingMore = false,
                                hasMore = false,
                                winnerProvider = null
                            )
                        )
                    }
                    val newUi = SearchUiState(
                        topResult = resolvedTop,
                        songs = resolvedSongs,
                        videos = resolvedVideos,
                        albums = resolvedAlbumTracks,
                        artists = resolvedArtists,
                        playlists = resolvedPlaylistTracks,
                        pages = updatedPages
                    )
                    _songsResults.value = resolvedSongs
                    _videosResults.value = resolvedVideos
                    _albumsResults.value = resolvedAlbumTracks
                    _playlistsResults.value = resolvedPlaylistTracks
                    _resolvedArtistId.value = (resolvedTop as? TopResult.ArtistResult)?.artist?.id
                    _allResults.value = all
                    _uiState.value = newUi
                    applyCategoryFromUiState(_selectedCategory.value, newUi)
                    if (stopSpinner) {
                        _isLoading.value = false
                        _isQueryPending.value = false
                    }
                }

                val artistJob = launch {
                    val list = artistsDeferred.await().getOrDefault(emptyList())
                    if (list.isNotEmpty()) {
                        stateMutex.withLock {
                            resolvedArtists = list
                            publishSnapshotLocked(stopSpinner = _selectedCategory.value == SearchCategory.ARTISTS)
                        }
                    }
                }

                searchCoordinator.searchPaged(cleanQ, filter = null).collect { paged ->
                    val tracks = paged.items
                    if (tracks.isNotEmpty()) {
                        coordinatorNonEmpty = true
                        android.util.Log.d("SearchVM", "source=coordinator filter=all n=${tracks.size} winner=${paged.winnerProvider}")
                        val songsReadyMs = SystemClock.elapsedRealtime()
                        android.util.Log.d(
                            "SearchViewModel",
                            "Search: songs ready q=$cleanQ t=$songsReadyMs elapsed=${songsReadyMs - startMs}ms"
                        )
                        stateMutex.withLock {
                            resolvedSongs = tracks
                            if (paged.winnerProvider != "local" && paged.winnerProvider != "none") {
                                resolvedWinnerProvider = paged.winnerProvider
                            }
                            if (paged.continuations.isNotEmpty()) {
                                resolvedContinuations = paged.continuations
                            }
                            resolvedTop = reconcileTopResult(fullSearch, resolvedSongs.firstOrNull())
                            publishSnapshotLocked(stopSpinner = true)
                        }
                    }
                }

                val dym = searchCoordinator.getLastDidYouMean()
                val srf = searchCoordinator.getLastShowingResultsFor()
                val chips = searchCoordinator.getLastChips()
                val intent = SearchIntent.inferIntent(cleanQ, chips)
                val ordered = SearchIntent.reorderCategories(baseCategories(_showVideos.value), intent)
                _searchIntent.value = intent
                _orderedCategories.value = ordered
                android.util.Log.d(
                    "SearchVM",
                    "intent=${intent::class.simpleName} chips=${chips.size} order=${ordered.joinToString(",") { it.label }}"
                )
                _didYouMean.value = when {
                    dym != null && !dym.correctedQuery.equals(cleanQ, ignoreCase = true) ->
                        DidYouMeanState(
                            corrected = dym.correctedQuery,
                            original = dym.originalQuery ?: cleanQ,
                            fromShowingResultsFor = false
                        )
                    srf != null && !srf.correctedQuery.equals(cleanQ, ignoreCase = true) ->
                        DidYouMeanState(
                            corrected = srf.correctedQuery,
                            original = srf.originalQuery ?: cleanQ,
                            fromShowingResultsFor = true
                        )
                    else -> null
                }
                android.util.Log.d(
                    "SearchVM",
                    "didYouMean corrected=${_didYouMean.value?.corrected} showingResultsFor=${_didYouMean.value?.fromShowingResultsFor}"
                )

                // Gate searchFull: skip if coordinator returned non-empty; else fallback
                val fullRes = if (!coordinatorNonEmpty) {
                    runCatching { serverYouTubeProvider.searchFull(cleanQ) }.also { res ->
                        val n = res.getOrNull()?.tracks?.size ?: 0
                        android.util.Log.d("SearchVM", "source=full-fallback n=$n")
                    }
                } else {
                    Result.success(null)
                }

                fullSearch = fullRes.getOrNull()
                stateMutex.withLock {
                    if (fullSearch != null) {
                        if (resolvedSongs.isEmpty()) {
                            resolvedSongs = fullSearch.tracks.map { it.toTrack() }
                        }
                        if (_showVideos.value && resolvedVideos.isEmpty()) {
                            resolvedVideos = fullSearch.videos.map { it.toTrack() }
                        } else if (!_showVideos.value) {
                            resolvedVideos = emptyList()
                        }
                        resolvedAlbums = fullSearch.albums
                        if (resolvedAlbumTracks.isEmpty()) {
                            resolvedAlbumTracks = resolvedAlbums.map { it.toTrack() }
                        }
                        if (resolvedArtists.isEmpty()) {
                            resolvedArtists = fullSearch.artists
                        }
                        resolvedPlaylists = fullSearch.playlists
                        if (resolvedPlaylistTracks.isEmpty()) {
                            resolvedPlaylistTracks = resolvedPlaylists.map { it.toTrack() }
                        }
                    }
                    resolvedTop = reconcileTopResult(fullSearch, resolvedSongs.firstOrNull())

                    if (blockEnabled) {
                        val intentKind = intent.toKind()
                        val dymPresent = dym != null || srf != null
                        var blockedTotal = 0
                        var warnedTotal = 0
                        var firstAllowSong: Track? = null

                        fun filterTrackList(list: List<Track>): List<Track> {
                            val kept = ArrayList<Track>(list.size)
                            for (item in list) {
                                when (SearchRelevanceScorer.shouldBlock(item, cleanQ, intentKind, dymPresent)) {
                                    is SearchRelevanceScorer.Decision.Allow -> {
                                        if (firstAllowSong == null) firstAllowSong = item
                                        kept.add(item)
                                    }
                                    is SearchRelevanceScorer.Decision.Warn -> {
                                        warnedTotal++
                                        kept.add(item)
                                    }
                                    is SearchRelevanceScorer.Decision.Block -> {
                                        blockedTotal++
                                    }
                                }
                            }
                            return kept
                        }

                        resolvedSongs = filterTrackList(resolvedSongs)
                        resolvedVideos = filterTrackList(resolvedVideos)

                        if (resolvedAlbumTracks.isNotEmpty()) {
                            val keptAlbums = ArrayList<YtmAlbumDto>(resolvedAlbums.size)
                            val keptAlbumTracks = ArrayList<Track>(resolvedAlbumTracks.size)
                            resolvedAlbumTracks.forEachIndexed { idx, track ->
                                when (SearchRelevanceScorer.shouldBlock(track, cleanQ, intentKind, dymPresent)) {
                                    is SearchRelevanceScorer.Decision.Allow -> {
                                        keptAlbumTracks.add(track)
                                        resolvedAlbums.getOrNull(idx)?.let { keptAlbums.add(it) }
                                    }
                                    is SearchRelevanceScorer.Decision.Warn -> {
                                        warnedTotal++
                                        keptAlbumTracks.add(track)
                                        resolvedAlbums.getOrNull(idx)?.let { keptAlbums.add(it) }
                                    }
                                    is SearchRelevanceScorer.Decision.Block -> {
                                        blockedTotal++
                                    }
                                }
                            }
                            resolvedAlbums = keptAlbums
                            resolvedAlbumTracks = keptAlbumTracks
                        }

                        if (resolvedArtists.isNotEmpty()) {
                            val keptArtists = ArrayList<YtmArtistSearchItemDto>(resolvedArtists.size)
                            for (dto in resolvedArtists) {
                                val proxy = Track(
                                    id = dto.id,
                                    title = dto.name,
                                    artist = dto.name,
                                    type = "artist",
                                    artistChannelId = dto.id
                                )
                                when (SearchRelevanceScorer.shouldBlock(proxy, cleanQ, intentKind, dymPresent)) {
                                    is SearchRelevanceScorer.Decision.Allow -> keptArtists.add(dto)
                                    is SearchRelevanceScorer.Decision.Warn -> {
                                        warnedTotal++
                                        keptArtists.add(dto)
                                    }
                                    is SearchRelevanceScorer.Decision.Block -> blockedTotal++
                                }
                            }
                            resolvedArtists = keptArtists
                        }

                        if (resolvedPlaylistTracks.isNotEmpty()) {
                            val keptPlaylists = ArrayList<YtmPlaylistDto>(resolvedPlaylists.size)
                            val keptPlaylistTracks = ArrayList<Track>(resolvedPlaylistTracks.size)
                            resolvedPlaylistTracks.forEachIndexed { idx, track ->
                                when (SearchRelevanceScorer.shouldBlock(track, cleanQ, intentKind, dymPresent)) {
                                    is SearchRelevanceScorer.Decision.Allow -> {
                                        keptPlaylistTracks.add(track)
                                        resolvedPlaylists.getOrNull(idx)?.let { keptPlaylists.add(it) }
                                    }
                                    is SearchRelevanceScorer.Decision.Warn -> {
                                        warnedTotal++
                                        keptPlaylistTracks.add(track)
                                        resolvedPlaylists.getOrNull(idx)?.let { keptPlaylists.add(it) }
                                    }
                                    is SearchRelevanceScorer.Decision.Block -> {
                                        blockedTotal++
                                    }
                                }
                            }
                            resolvedPlaylists = keptPlaylists
                            resolvedPlaylistTracks = keptPlaylistTracks
                        }

                        val currentTop = resolvedTop
                        if (currentTop != null) {
                            val topTrack = when (currentTop) {
                                is TopResult.TrackResult -> currentTop.track
                                is TopResult.ArtistResult -> Track(
                                    id = currentTop.artist.id,
                                    title = currentTop.artist.name,
                                    artist = currentTop.artist.name,
                                    type = "artist",
                                    artistChannelId = currentTop.artist.id
                                )
                                is TopResult.AlbumResult -> currentTop.album.toTrack()
                            }
                            if (SearchRelevanceScorer.shouldBlock(topTrack, cleanQ, intentKind, dymPresent)
                                is SearchRelevanceScorer.Decision.Block
                            ) {
                                resolvedTop = firstAllowSong?.let { TopResult.TrackResult(it) }
                            }
                        }

                        val hasRemaining = resolvedTop != null ||
                            resolvedSongs.isNotEmpty() ||
                            resolvedVideos.isNotEmpty() ||
                            resolvedAlbumTracks.isNotEmpty() ||
                            resolvedArtists.isNotEmpty() ||
                            resolvedPlaylistTracks.isNotEmpty()

                        _blockedCount.value = blockedTotal
                        _softWarn.value = if (warnedTotal > 0 && hasRemaining) {
                            "Some results may be off-topic"
                        } else {
                            null
                        }
                        android.util.Log.d(
                            "SearchVM",
                            "gate blocked=$blockedTotal warned=$warnedTotal didYouMean=$dymPresent"
                        )
                    } else {
                        _blockedCount.value = 0
                        _softWarn.value = null
                    }

                    if (activeLangFilter != LanguageFilter.None) {
                        var langKept = 0
                        var langDropped = 0

                        fun filterByLang(list: List<Track>): List<Track> {
                            val out = ArrayList<Track>(list.size)
                            for (t in list) {
                                if (LanguageDetector.matchesFilter(LanguageDetector.detect(t), activeLangFilter)) {
                                    langKept++
                                    out.add(t)
                                } else {
                                    langDropped++
                                }
                            }
                            return out
                        }

                        resolvedSongs = filterByLang(resolvedSongs)
                        resolvedVideos = filterByLang(resolvedVideos)

                        if (resolvedAlbumTracks.isNotEmpty()) {
                            val keptA = ArrayList<YtmAlbumDto>(resolvedAlbums.size)
                            val keptAT = ArrayList<Track>(resolvedAlbumTracks.size)
                            resolvedAlbumTracks.forEachIndexed { idx, t ->
                                if (LanguageDetector.matchesFilter(LanguageDetector.detect(t), activeLangFilter)) {
                                    langKept++
                                    keptAT.add(t)
                                    resolvedAlbums.getOrNull(idx)?.let { keptA.add(it) }
                                } else {
                                    langDropped++
                                }
                            }
                            resolvedAlbums = keptA
                            resolvedAlbumTracks = keptAT
                        }

                        if (resolvedArtists.isNotEmpty()) {
                            val keptAr = ArrayList<YtmArtistSearchItemDto>(resolvedArtists.size)
                            for (dto in resolvedArtists) {
                                val proxy = Track(
                                    id = dto.id,
                                    title = dto.name,
                                    artist = dto.name,
                                    type = "artist",
                                    artistChannelId = dto.id
                                )
                                if (LanguageDetector.matchesFilter(LanguageDetector.detect(proxy), activeLangFilter)) {
                                    langKept++
                                    keptAr.add(dto)
                                } else {
                                    langDropped++
                                }
                            }
                            resolvedArtists = keptAr
                        }

                        if (resolvedPlaylistTracks.isNotEmpty()) {
                            val keptP = ArrayList<YtmPlaylistDto>(resolvedPlaylists.size)
                            val keptPT = ArrayList<Track>(resolvedPlaylistTracks.size)
                            resolvedPlaylistTracks.forEachIndexed { idx, t ->
                                if (LanguageDetector.matchesFilter(LanguageDetector.detect(t), activeLangFilter)) {
                                    langKept++
                                    keptPT.add(t)
                                    resolvedPlaylists.getOrNull(idx)?.let { keptP.add(it) }
                                } else {
                                    langDropped++
                                }
                            }
                            resolvedPlaylists = keptP
                            resolvedPlaylistTracks = keptPT
                        }

                        val topAfterGate = resolvedTop
                        if (topAfterGate != null) {
                            val topTrack = when (topAfterGate) {
                                is TopResult.TrackResult -> topAfterGate.track
                                is TopResult.ArtistResult -> Track(
                                    id = topAfterGate.artist.id,
                                    title = topAfterGate.artist.name,
                                    artist = topAfterGate.artist.name,
                                    type = "artist",
                                    artistChannelId = topAfterGate.artist.id
                                )
                                is TopResult.AlbumResult -> topAfterGate.album.toTrack()
                            }
                            if (!LanguageDetector.matchesFilter(LanguageDetector.detect(topTrack), activeLangFilter)) {
                                resolvedTop = resolvedSongs.firstOrNull()?.let { TopResult.TrackResult(it) }
                            }
                        }

                        val langName = when (activeLangFilter) {
                            LanguageFilter.None -> "NONE"
                            LanguageFilter.Any -> "ANY"
                            is LanguageFilter.Specific -> activeLangFilter.tag.name
                        }
                        android.util.Log.d("SearchVM", "langFilter=$langName kept=$langKept dropped=$langDropped")
                    }

                    if (activeMoodGenre != null) {
                        val terms = moodGenreTerms(activeMoodGenre.label)
                        var boostedCount = 0

                        fun boostTracks(list: List<Track>): List<Track> {
                            if (list.isEmpty()) return list
                            val matched = mutableListOf<Track>()
                            val rest = mutableListOf<Track>()
                            for (t in list) {
                                if (matchesMoodGenre(t, terms)) {
                                    boostedCount++
                                    matched.add(t)
                                } else {
                                    rest.add(t)
                                }
                            }
                            return matched + rest
                        }

                        resolvedSongs = boostTracks(resolvedSongs)
                        resolvedVideos = boostTracks(resolvedVideos)
                        if (resolvedAlbumTracks.isNotEmpty()) {
                            val pairs = resolvedAlbumTracks.mapIndexed { idx, t -> t to resolvedAlbums.getOrNull(idx) }
                            val (m, r) = pairs.partition { (t, _) -> matchesMoodGenre(t, terms) }
                            boostedCount += m.size
                            val reordered = m + r
                            resolvedAlbumTracks = reordered.map { it.first }
                            resolvedAlbums = reordered.mapNotNull { it.second }
                        }
                        if (resolvedPlaylistTracks.isNotEmpty()) {
                            val pairs = resolvedPlaylistTracks.mapIndexed { idx, t -> t to resolvedPlaylists.getOrNull(idx) }
                            val (m, r) = pairs.partition { (t, _) -> matchesMoodGenre(t, terms) }
                            boostedCount += m.size
                            val reordered = m + r
                            resolvedPlaylistTracks = reordered.map { it.first }
                            resolvedPlaylists = reordered.mapNotNull { it.second }
                        }
                        android.util.Log.d("SearchVM", "moodGenre=${activeMoodGenre.label} boosted=$boostedCount")
                    }

                    publishSnapshotLocked(stopSpinner = true)
                }

                artistJob.join()
                android.util.Log.d(
                    "SearchViewModel",
                    "Search: all ready q=$cleanQ elapsed=${SystemClock.elapsedRealtime() - startMs}ms"
                )

                val artistsRes = artistsDeferred.await()
                val failedCount = listOf(fullRes, artistsRes).count { it.isFailure }

                stateMutex.withLock {
                    val hasAnyResults = resolvedSongs.isNotEmpty() ||
                        resolvedVideos.isNotEmpty() ||
                        resolvedAlbumTracks.isNotEmpty() ||
                        resolvedArtists.isNotEmpty() ||
                        resolvedPlaylistTracks.isNotEmpty()

                    _error.value = when {
                        failedCount > 0 && hasAnyResults -> "Some results couldn't load."
                        failedCount > 0 && !hasAnyResults -> "Couldn't load results. Check your connection."
                        else -> null
                    }
                    if (failedCount > 0) {
                        android.util.Log.d(
                            "SearchViewModel",
                            "offline-or-error elapsed=${SystemClock.elapsedRealtime() - startMs}ms"
                        )
                    }

                    if (hasAnyResults && failedCount == 0) {
                        searchCache.put(
                            searchCacheKey(cleanQ, "all"),
                            SearchBundle(
                                allResults = _allResults.value,
                                uiState = _uiState.value,
                                resolvedArtistId = _resolvedArtistId.value,
                                cachedAtMs = SystemClock.elapsedRealtime()
                            )
                        )
                    }
                }
            }
        } finally {
            if (inFlightQuery == cleanQ) {
                inFlightQuery = null
            }
            _isLoading.value = false
            _isQueryPending.value = false
        }
    }

    private fun moodGenreTerms(label: String): Set<String> {
        val lower = label.trim().lowercase()
        val buckets = mapOf(
            "chill" to setOf("chill", "relaxing", "calm", "lofi", "ambient"),
            "workout" to setOf("workout", "gym", "energetic", "fitness", "cardio"),
            "romance" to setOf("romance", "romantic", "love"),
            "party" to setOf("party", "dance", "club", "dj"),
            "focus" to setOf("focus", "study", "instrumental", "concentration"),
            "sleep" to setOf("sleep", "bedtime", "lullaby"),
            "sad" to setOf("sad", "heartbreak", "melancholy"),
            "feel good" to setOf("feel good", "happy", "upbeat"),
            "bollywood" to setOf("bollywood", "hindi", "desi"),
            "pop" to setOf("pop", "indie")
        )
        val matchedBucket = buckets.entries.firstOrNull { (k, _) -> lower.contains(k) }?.value.orEmpty()
        return matchedBucket + lower
    }

    private fun matchesMoodGenre(track: Track, terms: Set<String>): Boolean {
        val haystack = listOfNotNull(track.mood, track.genre, track.title, track.album)
            .joinToString(" ")
            .lowercase()
        return terms.any { term -> haystack.contains(term) }
    }

    private fun SearchIntent.toKind(): SearchIntentKind = when (this) {
        SearchIntent.SONG -> SearchIntentKind.SONG
        SearchIntent.ALBUM -> SearchIntentKind.ALBUM
        SearchIntent.ARTIST -> SearchIntentKind.ARTIST
        SearchIntent.PLAYLIST -> SearchIntentKind.PLAYLIST
        SearchIntent.VIDEO -> SearchIntentKind.VIDEO
        SearchIntent.GENERIC -> SearchIntentKind.GENERIC
    }

    private fun resolveTopResult(topResultDto: YtmTopResultDto?, fallbackTrack: Track?): TopResult? {
        if (topResultDto != null) {
            val parsed = serverYouTubeProvider.parseTopResult(topResultDto)
            when (parsed) {
                is Track -> return TopResult.TrackResult(parsed)
                is YtmArtistSearchItemDto -> return TopResult.ArtistResult(parsed)
                is YtmAlbumDto -> return TopResult.AlbumResult(parsed)
            }
        }
        return fallbackTrack?.let { TopResult.TrackResult(it) }
    }

    fun extractYoutubeVideoId(text: String): String? {
        val trimmed = text.trim()
        val watchRegex = Regex(
            """(?:https?://)?(?:music\.|www\.)?youtube\.com/(?:watch\?(?:[^&]+&)*v=|v/|embed/)([a-zA-Z0-9_-]{11})""",
            RegexOption.IGNORE_CASE
        )
        val watchMatch = watchRegex.find(trimmed)
        if (watchMatch != null) {
            return watchMatch.groupValues[1]
        }

        val youtuBeRegex = Regex(
            """(?:https?://)?youtu\.be/([a-zA-Z0-9_-]{11})""",
            RegexOption.IGNORE_CASE
        )
        val youtuBeMatch = youtuBeRegex.find(trimmed)
        if (youtuBeMatch != null) {
            return youtuBeMatch.groupValues[1]
        }

        return null
    }

    fun onQueryChange(newQuery: String) {
        val trimmed = newQuery.trim()
        val previousTrimmed = _query.value.trim()
        _query.value = newQuery

        if (trimmed != suppressedSuggestionQuery) {
            suppressedSuggestionQuery = null
        }

        if (trimmed != previousTrimmed) {
            lastSubmittedQuery = null
            _isQueryPending.value = trimmed.length >= 2
            _uiState.value = _uiState.value.copy(pages = emptyMap())
        }

        // Auto-reset category to ALL when search term changes significantly
        if (trimmed != previousTrimmed && trimmed.isNotEmpty() && previousTrimmed.isNotEmpty()) {
            _selectedCategory.value = SearchCategory.ALL
        }

        val videoId = extractYoutubeVideoId(newQuery)
        if (videoId != null) {
            val track = Track(
                id = videoId,
                title = "YouTube Video",
                artist = "YouTube Music",
                album = "YouTube",
                artworkUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
                durationMs = 0L,
                provider = ProviderId.YOUTUBE_MUSIC,
                youtubeVideoId = videoId
            )
            playerController.setPlayingFrom("Search")
            playerController.playTrack(track)
            viewModelScope.launch {
                searchHistoryRepository.addTrackPlay(track)
            }
        }
    }

    fun submitSearch() {
        val q = _query.value.trim()
        if (q.length < 2 || extractYoutubeVideoId(q) != null) return

        val submitMs = SystemClock.elapsedRealtime()
        android.util.Log.d("SearchViewModel", "Search: submit q=$q t=$submitMs")
        suppressedSuggestionQuery = q
        _suggestions.value = Suggestions()
        lastSubmittedQuery = q
        if (applyCachedSearch(q)) {
            _isQueryPending.value = false
            val doneMs = SystemClock.elapsedRealtime()
            val elapsed = doneMs - submitMs
            android.util.Log.d("SearchViewModel", "Search: songs ready q=$q t=$doneMs elapsed=${elapsed}ms")
            android.util.Log.d("SearchViewModel", "Search: all ready q=$q elapsed=${elapsed}ms")
        } else if (inFlightQuery != q) {
            _isLoading.value = true
            _error.value = null
            searchTrigger.trySend(SearchRequest(query = q, forceRefresh = false))
        }
        val topResult = _allResults.value.topResult
        if (topResult is TopResult.ArtistResult) {
            _resolvedArtistId.value = topResult.artist.id
        }
        viewModelScope.launch {
            searchHistoryRepository.addSearch(
                query = q,
                type = "query",
                artworkUrl = null,
                title = q,
                subtitle = "Search",
                id = q.lowercase()
            )
        }
    }

    fun onQuerySuggestionTap(text: String) {
        val clean = text.trim()
            .removePrefix(SearchSuggestionEngine.DID_YOU_MEAN_PREFIX)
            .trim()
        if (clean.isEmpty()) return
        suppressedSuggestionQuery = clean
        onQueryChange(clean)
        submitSearch()
        _suggestions.value = Suggestions()
    }

    fun onTrackSuggestionTap(track: Track) {
        suppressedSuggestionQuery = _query.value.trim()
        playTrack(track)
        _suggestions.value = Suggestions()
    }

    fun retry() {
        val q = _query.value.trim()
        if (q.length >= 2) {
            lastSubmittedQuery = q
            searchCache.remove(searchCacheKey(q, "all"))
            SearchCategory.entries.forEach { searchCache.remove(searchCacheKey(q, it.name)) }
            _isLoading.value = true
            _error.value = null
            searchTrigger.trySend(SearchRequest(query = q, forceRefresh = true))
        }
    }

    private fun applyCategoryFromUiState(category: SearchCategory, state: SearchUiState) {
        when (category) {
            SearchCategory.ALL -> {
                _searchResults.value = state.songs
                _artistResults.value = state.artists
            }
            SearchCategory.SONGS -> _searchResults.value = state.songs
            SearchCategory.VIDEOS -> _searchResults.value = if (_showVideos.value) state.videos else emptyList()
            SearchCategory.ALBUMS -> _searchResults.value = state.albums
            SearchCategory.ARTISTS -> _artistResults.value = state.artists
            SearchCategory.PLAYLISTS -> _searchResults.value = state.playlists
        }
    }

    fun onCategorySelect(category: SearchCategory) {
        if (category == SearchCategory.VIDEOS && !_showVideos.value) return
        _didYouMean.value = null
        _selectedCategory.value = category
        applyCategoryFromUiState(category, _uiState.value)

        if (category == SearchCategory.ARTISTS) {
            android.util.Log.d("SearchViewModel", "artists.hasMore=false (server lacks continuation)")
            val artistPage = CategoryPage(
                items = _uiState.value.artists,
                continuation = null,
                isLoadingMore = false,
                hasMore = false,
                winnerProvider = null
            )
            _uiState.value = _uiState.value.copy(pages = _uiState.value.pages + (SearchCategory.ARTISTS to artistPage))
            return
        }

        val q = _query.value.trim()
        if (q.length < 2 || category == SearchCategory.ALL) return
        val filter = category.name.lowercase()
        val existingPage = _uiState.value.pages[category]
        val alreadyPopulated = when (category) {
            SearchCategory.VIDEOS -> _uiState.value.videos.isNotEmpty() && existingPage != null
            SearchCategory.ALBUMS -> _uiState.value.albums.isNotEmpty() && existingPage != null
            SearchCategory.PLAYLISTS -> _uiState.value.playlists.isNotEmpty() && existingPage != null
            SearchCategory.SONGS -> false
            else -> true
        }
        if (alreadyPopulated) return

        viewModelScope.launch {
            searchCoordinator.searchPaged(q, filter = filter).collect { paged ->
                val tracks = paged.items
                if (tracks.isNotEmpty() && _query.value.trim() == q) {
                    val token = paged.continuations[filter] ?: paged.continuations["all"]
                    val page = CategoryPage(
                        items = tracks,
                        continuation = token,
                        isLoadingMore = false,
                        hasMore = !token.isNullOrBlank(),
                        winnerProvider = paged.winnerProvider.takeIf { it != "local" && it != "none" }
                    )
                    android.util.Log.d("SearchVM", "source=coordinator filter=$filter n=${tracks.size} winner=${paged.winnerProvider} hasMore=${page.hasMore}")
                    val updated = when (category) {
                        SearchCategory.SONGS -> _uiState.value.copy(songs = tracks, pages = _uiState.value.pages + (category to page))
                        SearchCategory.VIDEOS -> _uiState.value.copy(videos = tracks, pages = _uiState.value.pages + (category to page))
                        SearchCategory.ALBUMS -> _uiState.value.copy(albums = tracks, pages = _uiState.value.pages + (category to page))
                        SearchCategory.PLAYLISTS -> _uiState.value.copy(playlists = tracks, pages = _uiState.value.pages + (category to page))
                        else -> _uiState.value
                    }
                    _uiState.value = updated
                    if (_selectedCategory.value == category) {
                        applyCategoryFromUiState(category, updated)
                    }
                }
            }
        }
    }

    fun loadMore(category: SearchCategory) {
        if (category == SearchCategory.ALL || category == SearchCategory.ARTISTS) return
        val currentUi = _uiState.value
        val page = currentUi.pages[category] ?: return
        if (page.isLoadingMore || !page.hasMore) return
        val token = page.continuation?.takeIf { it.isNotBlank() } ?: return
        val winner = page.winnerProvider?.takeIf { it.isNotBlank() } ?: return
        val q = _query.value.trim()
        if (q.length < 2) return

        val loadingPage = page.copy(isLoadingMore = true, errorPage = false)
        _uiState.value = currentUi.copy(pages = currentUi.pages + (category to loadingPage))
        android.util.Log.d("SearchViewModel", "loadMore category=${category.name.lowercase()} winner=$winner token=${token.take(12)}")

        viewModelScope.launch {
            try {
                val filter = category.name.lowercase()
                val next = searchCoordinator.loadMore(
                    query = q,
                    category = filter,
                    winnerProvider = winner,
                    token = token
                )
                if (_query.value.trim() != q) return@launch

                val latestUi = _uiState.value
                val existingList = when (category) {
                    SearchCategory.SONGS -> latestUi.songs
                    SearchCategory.VIDEOS -> latestUi.videos
                    SearchCategory.ALBUMS -> latestUi.albums
                    SearchCategory.PLAYLISTS -> latestUi.playlists
                    else -> emptyList()
                }
                val seen = existingList.map { "${it.id}_${it.provider.name}" }.toHashSet()
                val appended = next.items.filter { seen.add("${it.id}_${it.provider.name}") }
                val merged = existingList + appended
                val nextToken = next.continuations[filter] ?: next.continuations["all"]
                val newPage = CategoryPage(
                    items = merged,
                    continuation = nextToken,
                    isLoadingMore = false,
                    hasMore = !nextToken.isNullOrBlank() && next.items.isNotEmpty(),
                    winnerProvider = winner,
                    errorPage = false
                )
                val updated = when (category) {
                    SearchCategory.SONGS -> latestUi.copy(songs = merged, pages = latestUi.pages + (category to newPage))
                    SearchCategory.VIDEOS -> latestUi.copy(videos = merged, pages = latestUi.pages + (category to newPage))
                    SearchCategory.ALBUMS -> latestUi.copy(albums = merged, pages = latestUi.pages + (category to newPage))
                    SearchCategory.PLAYLISTS -> latestUi.copy(playlists = merged, pages = latestUi.pages + (category to newPage))
                    else -> latestUi
                }
                _uiState.value = updated
                if (_selectedCategory.value == category) {
                    applyCategoryFromUiState(category, updated)
                }
            } catch (_: Exception) {
                if (_query.value.trim() != q) return@launch
                val latestUi = _uiState.value
                val latestPage = latestUi.pages[category] ?: return@launch
                _uiState.value = latestUi.copy(
                    pages = latestUi.pages + (category to latestPage.copy(isLoadingMore = false, errorPage = true))
                )
            }
        }
    }

    fun playTrack(track: Track) {
        playerController.setPlayingFrom("Search")
        playerController.playTrack(track)
        viewModelScope.launch {
            searchHistoryRepository.addTrackPlay(track)
        }
    }

    fun playHistoryItem(item: SearchHistoryItem) {
        val track = item.track ?: Track(
            id = item.id,
            title = item.title,
            artist = item.subtitle,
            album = "",
            artworkUrl = item.artworkUrl,
            durationMs = 0L,
            provider = com.mue.core.model.ProviderId.YOUTUBE_MUSIC,
            youtubeVideoId = item.id
        )
        playTrack(track)
    }

    fun onHistoryItemClick(item: SearchHistoryItem) {
        when (item.type.lowercase()) {
            "track" -> playHistoryItem(item)
            "album" -> {
                runCatching { android.util.Log.d("SearchNavEvent", "history click ALBUM id=${item.id}") }
                _navEvents.value = SearchNavEvent(SearchNavEvent.Kind.ALBUM, item.id)
            }
            "artist" -> {
                runCatching { android.util.Log.d("SearchNavEvent", "history click ARTIST id=${item.id}") }
                _navEvents.value = SearchNavEvent(SearchNavEvent.Kind.ARTIST, item.id)
            }
            "playlist" -> {
                runCatching { android.util.Log.d("SearchNavEvent", "history click PLAYLIST id=${item.id}") }
                _navEvents.value = SearchNavEvent(SearchNavEvent.Kind.PLAYLIST, item.id)
            }
            else -> {
                onQueryChange(item.title)
                submitSearch()
            }
        }
    }

    fun recordEntityClick(
        type: String,
        id: String,
        title: String,
        subtitle: String? = null,
        artworkUrl: String? = null
    ) {
        if (id.isBlank()) return
        viewModelScope.launch {
            searchHistoryRepository.addSearch(
                query = title.ifBlank { id },
                type = type,
                artworkUrl = artworkUrl,
                title = title.ifBlank { id },
                subtitle = subtitle,
                id = id
            )
        }
    }

    fun removeSearch(query: String) {
        viewModelScope.launch {
            searchHistoryRepository.removeSearch(query)
        }
    }

    fun removeHistoryItem(item: SearchHistoryItem) {
        viewModelScope.launch {
            searchHistoryRepository.removeItem(item.type, item.id)
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            searchHistoryRepository.clearHistory()
        }
    }

    suspend fun getShareUrl(track: Track): String {
        val videoId = trackLinkResolver.resolveYtmVideoId(track)
            ?: track.youtubeVideoId
            ?: track.id
        return "https://music.youtube.com/watch?v=$videoId"
    }

    fun addToQueue(track: Track) {
        playerController.addToUserQueue(track)
    }

    fun playNextInUserQueue(track: Track) {
        playerController.playNextInUserQueue(track)
    }
}
