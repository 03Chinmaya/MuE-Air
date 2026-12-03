package com.mue.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mue.core.database.FollowedArtistDao
import com.mue.core.database.FollowedArtistEntity
import com.mue.core.database.ImportedPlaylistDao
import com.mue.core.database.ImportedPlaylistEntity
import com.mue.core.database.SongDao
import com.mue.core.database.toDomain
import com.mue.core.datastore.CachedHomeSection
import com.mue.core.datastore.HomeCacheRepository
import com.mue.core.datastore.QuickPicksRepository
import com.mue.core.datastore.SettingsDataStore
import com.mue.core.model.ProviderId
import com.mue.core.model.Track
import com.mue.core.player.PlayerController
import com.mue.core.providers.ContentQualityFilter
import com.mue.core.providers.InnerTubeXProvider
import com.mue.core.providers.JioSaavnProvider
import com.mue.core.providers.ServerYouTubeProvider
import com.mue.core.providers.TrackDeduplicator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import android.os.SystemClock
import android.util.Log
import com.mue.core.network.NetworkMonitor
import java.io.IOException
import java.util.Calendar
import javax.inject.Inject

sealed class SkeletonState {
    object Visible : SkeletonState()
    data class Content(val tracks: List<Track>) : SkeletonState()
}

data class HomeSection(
    val id: String,
    val title: String,
    val items: List<Track>,
    val type: String, // "QUICK_PICKS", "CAROUSEL", "IMPORTED_PLAYLISTS"
    val skeletonState: SkeletonState = SkeletonState.Content(items)
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val songDao: SongDao,
    private val playerController: PlayerController,
    private val settingsDataStore: SettingsDataStore,
    private val innerTubeXProvider: InnerTubeXProvider,
    private val serverYouTubeProvider: ServerYouTubeProvider,
    private val jioSaavnProvider: JioSaavnProvider,
    private val importedPlaylistDao: ImportedPlaylistDao,
    private val followedArtistDao: FollowedArtistDao,
    private val homeRecommendationEngine: HomeRecommendationEngine,
    private val sectionOrchestrator: HomeSectionOrchestrator,
    private val networkMonitor: NetworkMonitor,
    private val quickPicksRepository: QuickPicksRepository,
    private val homeCacheRepository: HomeCacheRepository
) : ViewModel() {
    companion object {
        private const val TAG = "HomeViewModel"
        private const val HOME_TTL_MS = 15 * 60 * 1000L
    }

    private val _isLoading = MutableStateFlow(true)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _dynamicSections = MutableStateFlow<List<HomeSection>>(emptyList())
    val dynamicSections: StateFlow<List<HomeSection>> = _dynamicSections.asStateFlow()

    val sectionOrder: StateFlow<List<String>> = _dynamicSections
        .map { sections -> sections.map { it.id } }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _isNewUser = MutableStateFlow(true)
    val isNewUser: StateFlow<Boolean> = _isNewUser.asStateFlow()

    private val _sectionStates = MutableStateFlow<Map<String, SkeletonState>>(
        mapOf(
            "quick_picks" to SkeletonState.Visible,
            "imported_playlists" to SkeletonState.Visible,
            "albums_singles" to SkeletonState.Visible,
            "new_releases" to SkeletonState.Visible,
            "trending_feed" to SkeletonState.Visible,
            "community_playlists" to SkeletonState.Visible
        )
    )
    val sectionStates: StateFlow<Map<String, SkeletonState>> = _sectionStates.asStateFlow()

    private val _newReleases = MutableStateFlow<List<Track>>(emptyList())
    val newReleases: StateFlow<List<Track>> = _newReleases.asStateFlow()

    private val _communityPlaylists = MutableStateFlow<List<Track>>(emptyList())
    val communityPlaylists: StateFlow<List<Track>> = _communityPlaylists.asStateFlow()

    private val _trendingIndia = MutableStateFlow<List<Track>>(emptyList())
    val trendingFeed: StateFlow<List<Track>> = _trendingIndia.asStateFlow()

    private val _albumsAndSingles = MutableStateFlow<List<Track>>(emptyList())
    val albumsSingles: StateFlow<List<Track>> = _albumsAndSingles.asStateFlow()

    val importedPlaylists: StateFlow<List<ImportedPlaylistEntity>> = importedPlaylistDao.getAll()
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val followedArtists: StateFlow<List<FollowedArtistEntity>> = followedArtistDao.getAll()
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _localQuickPicks = MutableStateFlow<List<Track>>(emptyList())
    private val _quickPicks = MutableStateFlow<List<Track>>(emptyList())
    val quickPicks: StateFlow<List<Track>> = _quickPicks.asStateFlow()

    private val _cachedOrder = MutableStateFlow<List<String>>(emptyList())
    @Volatile
    private var prefetchedFirst3For: String? = null

    val recentSongs: StateFlow<List<Track>> = songDao.getRecentSongs()
        .map { entities -> entities.map { it.toDomain() } }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun observeSection(sectionId: String) = _dynamicSections
        .map { sections -> sections.firstOrNull { it.id == sectionId } }
        .distinctUntilChanged()

    init {
        recalculateSections()
        viewModelScope.launch(Dispatchers.IO) {
            quickPicksRepository.observe().collect { cached ->
                if (cached.isNotEmpty()) {
                    _localQuickPicks.value = cached
                    _quickPicks.value = cached
                    _sectionStates.update { it + ("quick_picks" to SkeletonState.Content(cached)) }
                    recalculateSections()
                    maybePrefetchQuickPicks(cached)
                }
            }
        }
        viewModelScope.launch {
            quickPicks.collect { tracks ->
                _sectionStates.update { it + ("quick_picks" to SkeletonState.Content(tracks)) }
                recalculateSections()
                if (tracks.isNotEmpty()) {
                    maybePrefetchQuickPicks(tracks)
                }
            }
        }
        viewModelScope.launch {
            importedPlaylists.collect {
                recalculateSections()
            }
        }
        bootstrapHome()
    }

    private fun bootstrapHome() {
        viewModelScope.launch(Dispatchers.IO) {
            homeCacheRepository.purgeOlderThan48h()
            val cached = homeCacheRepository.cachedSections.firstOrNull().orEmpty()
            if (cached.isNotEmpty()) {
                hydrateFromCache(cached)
            }
            val lastFetched = homeCacheRepository.lastFetchedAt()
            val dailyHour = settingsDataStore.homeDailyRefreshHourFlow.firstOrNull() ?: 4
            val shouldRefresh = isDailyRefreshDue(lastFetched, dailyHour, System.currentTimeMillis())
            if (cached.isEmpty() || shouldRefresh) {
                Log.d(TAG, "HomeVM: dailyRefresh=true cachedCount=${cached.size}")
                initializeHome(showSkeletons = cached.isEmpty(), isPullRefresh = false)
            } else {
                Log.d(TAG, "HomeVM: dailyRefresh=false cachedCount=${cached.size}")
                _isLoading.value = false
                refreshLocalSectionsOnly()
            }
        }
    }

    private fun hydrateFromCache(cached: List<CachedHomeSection>) {
        val sorted = cached.sortedBy { it.position }
        _cachedOrder.value = sorted.map { it.id }
        val newStates = _sectionStates.value.toMutableMap()
        sorted.forEach { sec ->
            when (sec.id) {
                "new_releases" -> _newReleases.value = sec.items
                "community_playlists" -> _communityPlaylists.value = sec.items
                "trending_feed" -> _trendingIndia.value = sec.items
                "albums_singles" -> _albumsAndSingles.value = sec.items
            }
            newStates[sec.id] = SkeletonState.Content(sec.items)
        }
        // Ensure non-cached empty remote slots do not show skeletons during cached paint
        listOf("albums_singles", "new_releases", "trending_feed", "community_playlists").forEach { id ->
            if (sorted.none { it.id == id }) {
                newStates[id] = SkeletonState.Content(emptyList())
            }
        }
        _sectionStates.value = newStates
        _isLoading.value = false
        recalculateSections()
    }

    private fun isDailyRefreshDue(lastFetchedAt: Long?, dailyRefreshHour: Int, nowMs: Long): Boolean {
        if (lastFetchedAt == null || lastFetchedAt <= 0L) return true
        if (nowMs - lastFetchedAt >= 24L * 3600L * 1000L) return true
        val calNow = Calendar.getInstance().apply { timeInMillis = nowMs }
        val calLast = Calendar.getInstance().apply { timeInMillis = lastFetchedAt }
        val todayKey = calNow.get(Calendar.YEAR) * 1000 + calNow.get(Calendar.DAY_OF_YEAR)
        val lastKey = calLast.get(Calendar.YEAR) * 1000 + calLast.get(Calendar.DAY_OF_YEAR)
        val currentHour = calNow.get(Calendar.HOUR_OF_DAY)
        return currentHour >= dailyRefreshHour && lastKey < todayKey
    }

    private suspend fun refreshLocalSectionsOnly() {
        val cachedLru = quickPicksRepository.observe().firstOrNull().orEmpty()
        val currentQuick = if (cachedLru.isNotEmpty()) {
            cachedLru
        } else {
            val topPlayed = songDao.getTop21MostPlayed().firstOrNull()?.map { it.toDomain() } ?: emptyList()
            homeRecommendationEngine.generateQuickPicks(topPlayed).also { generated ->
                if (generated.isNotEmpty()) {
                    quickPicksRepository.mergeServerPicks(generated, "home")
                }
            }
        }
        _localQuickPicks.value = currentQuick
        _quickPicks.value = currentQuick
        val currentPlaylists = importedPlaylistDao.getAll().firstOrNull()?.map { pl ->
            Track(
                id = pl.id,
                title = pl.name,
                artist = "${pl.trackCount} tracks",
                album = pl.source,
                artworkUrl = pl.artworkUrl,
                durationMs = 0L,
                provider = ProviderId.YOUTUBE_MUSIC
            )
        }.orEmpty()
        _sectionStates.update { current ->
            current + ("quick_picks" to SkeletonState.Content(currentQuick)) +
                ("imported_playlists" to SkeletonState.Content(currentPlaylists))
        }
        recalculateSections()
        if (_quickPicks.value.isEmpty()) {
            backfillQuickPicks()
        }
        if (_quickPicks.value.isNotEmpty()) {
            maybePrefetchQuickPicks(_quickPicks.value)
        }
    }

    private fun maybePrefetchQuickPicks(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        if (!networkMonitor.isWifi() || !networkMonitor.isValidated()) return
        if (playerController.state.value.isPlaying) return
        val top3 = tracks.take(3)
        val key = top3.joinToString("|") { it.id }
        if (key.isBlank() || prefetchedFirst3For == key) return
        prefetchedFirst3For = key
        top3.forEach { playerController.prefetch(it) }
        Log.d(TAG, "HomeVM: prefetch n=${top3.size} wifi=true")
    }

    private fun recalculateSections() {
        viewModelScope.launch(Dispatchers.IO) {
            val calculated = sectionOrchestrator.calculateSections(
                quickPicks = quickPicks.value,
                importedPlaylists = importedPlaylists.value,
                newReleases = _newReleases.value,
                communityPlaylists = _communityPlaylists.value,
                trendingIndia = _trendingIndia.value,
                albumsAndSingles = _albumsAndSingles.value,
                sectionStates = _sectionStates.value,
                cachedOrder = _cachedOrder.value
            )
            _dynamicSections.update { current ->
                if (current.isEmpty()) {
                    calculated
                } else {
                    calculated.map { newSec ->
                        val existing = current.firstOrNull { it.id == newSec.id }
                        if (existing != null && newSec.items.isEmpty() && existing.items.isNotEmpty()) {
                            existing.copy(skeletonState = newSec.skeletonState)
                        } else {
                            newSec
                        }
                    }
                }
            }
        }
    }

    fun retry() {
        Log.d(TAG, "HomeVM: pullRefresh=true")
        initializeHome(showSkeletons = _dynamicSections.value.isEmpty(), isPullRefresh = true)
    }

    private fun initializeHome(showSkeletons: Boolean = true, isPullRefresh: Boolean = false) {
        viewModelScope.launch {
            val homeStartMs = SystemClock.elapsedRealtime()
            _isLoading.value = isPullRefresh || showSkeletons
            _error.value = null

            // Only show skeletons for sections that are empty AND currently loading
            if (showSkeletons) {
                _sectionStates.update { current ->
                    val updated = current.toMutableMap()
                    if (_quickPicks.value.isEmpty()) updated["quick_picks"] = SkeletonState.Visible
                    if (importedPlaylists.value.isEmpty()) updated["imported_playlists"] = SkeletonState.Visible
                    if (_albumsAndSingles.value.isEmpty()) updated["albums_singles"] = SkeletonState.Visible
                    if (_newReleases.value.isEmpty()) updated["new_releases"] = SkeletonState.Visible
                    if (_trendingIndia.value.isEmpty()) updated["trending_feed"] = SkeletonState.Visible
                    if (_communityPlaylists.value.isEmpty()) updated["community_playlists"] = SkeletonState.Visible
                    updated
                }
                recalculateSections()
            }

            // -----------------------------------------------------------------
            // Coroutine A (Local Room Data)
            // Fetches SongDao top tracks & Imported playlists immediately.
            // Emits to _dynamicSections in <20-30ms with zero network dependency.
            // -----------------------------------------------------------------
            val localJob = launch(Dispatchers.IO) {
                delay(25L)
                val cachedLru = quickPicksRepository.observe().firstOrNull().orEmpty()
                val currentQuick = if (cachedLru.isNotEmpty()) {
                    cachedLru
                } else {
                    val topPlayed = songDao.getTop21MostPlayed().firstOrNull()?.map { it.toDomain() } ?: emptyList()
                    homeRecommendationEngine.generateQuickPicks(topPlayed).also { generated ->
                        if (generated.isNotEmpty()) {
                            quickPicksRepository.mergeServerPicks(generated, "home")
                        }
                    }
                }
                _localQuickPicks.value = currentQuick
                _quickPicks.value = currentQuick
                val currentPlaylists = importedPlaylistDao.getAll().firstOrNull()?.map { pl ->
                    Track(
                        id = pl.id,
                        title = pl.name,
                        artist = "${pl.trackCount} tracks",
                        album = pl.source,
                        artworkUrl = pl.artworkUrl,
                        durationMs = 0L,
                        provider = ProviderId.YOUTUBE_MUSIC
                    )
                } ?: importedPlaylists.value.map { pl ->
                    Track(
                        id = pl.id,
                        title = pl.name,
                        artist = "${pl.trackCount} tracks",
                        album = pl.source,
                        artworkUrl = pl.artworkUrl,
                        durationMs = 0L,
                        provider = ProviderId.YOUTUBE_MUSIC
                    )
                }
                _sectionStates.update { current ->
                    current + ("quick_picks" to SkeletonState.Content(currentQuick)) +
                              ("imported_playlists" to SkeletonState.Content(currentPlaylists))
                }
                recalculateSections()
            }

            // -----------------------------------------------------------------
            // Coroutine B (Remote YTM & Providers)
            // Fetches New Releases, Trending, Community Playlists, Albums.
            // Emits each section progressively as soon as its response resolves.
            // -----------------------------------------------------------------
            launch(Dispatchers.IO) {
                if (!networkMonitor.isOnline()) {
                    localJob.join()
                    _sectionStates.update { current ->
                        current +
                            ("new_releases" to SkeletonState.Content(_newReleases.value)) +
                            ("community_playlists" to SkeletonState.Content(_communityPlaylists.value)) +
                            ("albums_singles" to SkeletonState.Content(_albumsAndSingles.value)) +
                            ("trending_feed" to SkeletonState.Content(_trendingIndia.value))
                    }
                    backfillQuickPicks()
                    recalculateSections()
                    val localSectionsEmpty = _localQuickPicks.value.isEmpty() &&
                        importedPlaylists.value.isEmpty() &&
                        _newReleases.value.isEmpty() &&
                        _trendingIndia.value.isEmpty() &&
                        _communityPlaylists.value.isEmpty() &&
                        _albumsAndSingles.value.isEmpty()
                    _error.value = if (localSectionsEmpty) {
                        "Couldn't load Home. Check your connection."
                    } else {
                        "Some sections couldn't load."
                    }
                    _isLoading.value = false
                    Log.d(TAG, "offline-or-error elapsed=${SystemClock.elapsedRealtime() - homeStartMs}ms")
                    return@launch
                }

                var remoteFailures = 0
                val cal = Calendar.getInstance()
                val monthNames = arrayOf(
                    "January", "February", "March", "April", "May", "June",
                    "July", "August", "September", "October", "November", "December"
                )
                val currentYear = cal.get(Calendar.YEAR)
                val currentMonthYear = "${monthNames[cal.get(Calendar.MONTH).coerceIn(0, 11)]} $currentYear"
                val topArtists = homeRecommendationEngine.getTopArtists(limit = 3)

                fun blendDateAndPersonal(
                    dateAnchored: List<Track>,
                    personalized: List<Track>,
                    maxItems: Int = 20
                ): List<Track> {
                    if (personalized.isEmpty() || dateAnchored.isEmpty()) {
                        return (dateAnchored.ifEmpty { personalized }).distinctBy { it.id }.take(maxItems)
                    }
                    val targetTotal = minOf(maxItems, (dateAnchored.size + personalized.size))
                    val dateTarget = kotlin.math.round(targetTotal * 0.85).toInt().coerceAtLeast(1)
                    val personalTarget = (targetTotal - dateTarget).coerceAtLeast(1)
                    val dateSlice = dateAnchored.take(dateTarget)
                    val seenIds = dateSlice.map { it.id }.toHashSet()
                    val personalSlice = personalized.filter { it.id !in seenIds }.take(personalTarget)
                    return (dateSlice + personalSlice + dateAnchored.drop(dateTarget))
                        .distinctBy { it.id }
                        .take(maxItems)
                }

                val j2 = launch {
                    val start = System.currentTimeMillis()
                    try {
                        val serverRel = runCatching { serverYouTubeProvider.getNewReleases("IN") }.getOrDefault(emptyList())
                        val rawNewRel = if (serverRel.isNotEmpty()) {
                            serverRel
                        } else {
                            innerTubeXProvider.getHomeSections()
                        }
                        var dateAnchored = rawNewRel.filter { ContentQualityFilter.isAllowedForIndiaRegionFeed(it) }
                        if (dateAnchored.size < 8) {
                            val jioFall = jioSaavnProvider.search("latest hindi punjabi new releases $currentMonthYear")
                                .filter { ContentQualityFilter.isAllowedForIndiaRegionFeed(it) }
                            if (jioFall.isNotEmpty()) {
                                dateAnchored = (dateAnchored + jioFall).distinctBy { it.id }.take(20)
                            }
                        }
                        val personalPool = if (topArtists.isNotEmpty()) {
                            runCatching {
                                jioSaavnProvider.search("${topArtists.first()} latest songs $currentYear")
                            }.getOrDefault(emptyList())
                                .filter { ContentQualityFilter.isAllowedForIndiaRegionFeed(it) }
                        } else {
                            emptyList()
                        }
                        val blended = blendDateAndPersonal(dateAnchored, personalPool, maxItems = 20)
                        val newRel = if (topArtists.isNotEmpty()) {
                            homeRecommendationEngine.rankCandidates(blended)
                        } else {
                            blended
                        }
                        val elapsed = System.currentTimeMillis() - start
                        if (elapsed < 25L) delay(25L - elapsed)
                        if (newRel.isEmpty()) throw IOException("Empty New Releases")
                        _newReleases.value = newRel
                        _sectionStates.update { it + ("new_releases" to SkeletonState.Content(newRel)) }
                    } catch (e: Exception) {
                        Log.w(TAG, "HomeViewModel: Failed to fetch new_releases", e)
                        remoteFailures++
                        _newReleases.value = emptyList()
                        _sectionStates.update { it + ("new_releases" to SkeletonState.Content(emptyList())) }
                    } finally {
                        recalculateSections()
                    }
                }

                val j3 = launch {
                    val start = System.currentTimeMillis()
                    try {
                        val rawPlaylists = runCatching { serverYouTubeProvider.getCommunityPlaylists("IN") }
                            .getOrElse { innerTubeXProvider.search("hindi punjabi hits", filter = "playlists") }
                        var playlists = rawPlaylists.filter { ContentQualityFilter.isIndianOrRegional(it) }
                        if (playlists.isEmpty()) {
                            playlists = jioSaavnProvider.search("hindi punjabi hits")
                                .filter { ContentQualityFilter.isIndianOrRegional(it) }
                        }
                        val elapsed = System.currentTimeMillis() - start
                        if (elapsed < 25L) delay(25L - elapsed)
                        if (playlists.isEmpty()) throw IOException("Empty Community Playlists")
                        _communityPlaylists.value = playlists
                        _sectionStates.update { it + ("community_playlists" to SkeletonState.Content(playlists)) }
                    } catch (e: Exception) {
                        Log.w(TAG, "HomeViewModel: Failed to fetch community_playlists", e)
                        remoteFailures++
                        _communityPlaylists.value = emptyList()
                        _sectionStates.update { it + ("community_playlists" to SkeletonState.Content(emptyList())) }
                    } finally {
                        recalculateSections()
                    }
                }

                val j4 = launch {
                    val start = System.currentTimeMillis()
                    try {
                        val rawAlbums = runCatching { serverYouTubeProvider.getAlbumsAndSingles("IN") }
                            .getOrDefault(emptyList())
                        var dateAlbums = rawAlbums.filter { ContentQualityFilter.isAllowedForIndiaRegionFeed(it) }
                        if (dateAlbums.size < 8) {
                            val itxAlbums = runCatching {
                                innerTubeXProvider.search("latest hindi punjabi albums singles ep $currentMonthYear", filter = "albums")
                            }.getOrDefault(emptyList()).filter { ContentQualityFilter.isAllowedForIndiaRegionFeed(it) }
                            dateAlbums = (dateAlbums + itxAlbums).distinctBy { it.id }
                        }
                        if (dateAlbums.size < 8) {
                            val jioAlbums = runCatching {
                                jioSaavnProvider.search("latest hindi punjabi albums $currentMonthYear")
                            }.getOrDefault(emptyList()).filter { ContentQualityFilter.isAllowedForIndiaRegionFeed(it) }
                            dateAlbums = (dateAlbums + jioAlbums).distinctBy { it.id }
                        }
                        val personalAlbums = if (topArtists.isNotEmpty()) {
                            runCatching {
                                innerTubeXProvider.search("${topArtists.first()} albums $currentYear", filter = "albums")
                            }.getOrDefault(emptyList())
                                .filter { ContentQualityFilter.isAllowedForIndiaRegionFeed(it) }
                        } else {
                            emptyList()
                        }
                        val blendedAlbums = blendDateAndPersonal(dateAlbums, personalAlbums, maxItems = 20)
                        val albums = if (topArtists.isNotEmpty()) {
                            homeRecommendationEngine.rankCandidates(blendedAlbums).take(20)
                        } else {
                            blendedAlbums.take(20)
                        }
                        val elapsed = System.currentTimeMillis() - start
                        if (elapsed < 25L) delay(25L - elapsed)
                        if (albums.isEmpty()) throw IOException("Empty Albums")
                        _albumsAndSingles.value = albums
                        _sectionStates.update { it + ("albums_singles" to SkeletonState.Content(albums)) }
                    } catch (e: Exception) {
                        Log.w(TAG, "HomeViewModel: Failed to fetch albums_singles", e)
                        remoteFailures++
                        _albumsAndSingles.value = emptyList()
                        _sectionStates.update { it + ("albums_singles" to SkeletonState.Content(emptyList())) }
                    } finally {
                        recalculateSections()
                    }
                }

                val j5 = launch {
                    val start = System.currentTimeMillis()
                    try {
                        val serverTrending = runCatching { serverYouTubeProvider.getTrending("IN") }.getOrDefault(emptyList())
                        val rawTrending = if (serverTrending.isNotEmpty()) {
                            serverTrending
                        } else {
                            innerTubeXProvider.search("top 50 india trending songs $currentMonthYear", filter = "songs")
                                .ifEmpty { innerTubeXProvider.getHomeSections() }
                        }
                        var filteredTrending = rawTrending.filter { ContentQualityFilter.isAllowedForIndiaRegionFeed(it) }
                        if (filteredTrending.size < 8) {
                            val jioTrending = jioSaavnProvider.search("top trending songs hindi punjabi $currentMonthYear")
                                .filter { ContentQualityFilter.isAllowedForIndiaRegionFeed(it) }
                            if (jioTrending.isNotEmpty()) {
                                filteredTrending = (filteredTrending + jioTrending).distinctBy { it.id }.take(25)
                            }
                        }
                        val elapsed = System.currentTimeMillis() - start
                        if (elapsed < 25L) delay(25L - elapsed)
                        if (filteredTrending.isEmpty()) throw IOException("Empty Trending")
                        // Preserve live India chart order when serverTrending succeeded
                        val orderedTrending = if (serverTrending.isNotEmpty()) {
                            filteredTrending.take(25)
                        } else {
                            homeRecommendationEngine.rankCandidates(filteredTrending)
                        }
                        _trendingIndia.value = orderedTrending
                        _sectionStates.update { it + ("trending_feed" to SkeletonState.Content(orderedTrending)) }
                    } catch (e: Exception) {
                        Log.w(TAG, "HomeViewModel: Failed to fetch trending_feed", e)
                        remoteFailures++
                        _trendingIndia.value = emptyList()
                        _sectionStates.update { it + ("trending_feed" to SkeletonState.Content(emptyList())) }
                    } finally {
                        recalculateSections()
                    }
                }

                joinAll(j2, j3, j4, j5)
                backfillQuickPicks()
                // Clear cachedOrder during live refresh so orchestrator computes fresh dynamic order, then persist it
                _cachedOrder.value = emptyList()
                val resolvedSections = sectionOrchestrator.calculateSections(
                    quickPicks = _quickPicks.value,
                    importedPlaylists = importedPlaylists.value,
                    newReleases = _newReleases.value,
                    communityPlaylists = _communityPlaylists.value,
                    trendingIndia = _trendingIndia.value,
                    albumsAndSingles = _albumsAndSingles.value,
                    sectionStates = _sectionStates.value,
                    cachedOrder = emptyList()
                )
                val nowMs = System.currentTimeMillis()
                val toCache = resolvedSections.mapIndexedNotNull { idx, sec ->
                    if (sec.items.isEmpty()) null else CachedHomeSection(
                        id = sec.id,
                        title = sec.title,
                        items = sec.items,
                        type = sec.type,
                        position = idx,
                        fetchedAt = nowMs,
                        expiresAt = nowMs
                    )
                }
                if (toCache.isNotEmpty()) {
                    homeCacheRepository.writeSections(toCache, nowMs = nowMs)
                    _cachedOrder.value = resolvedSections.map { it.id }
                }
                recalculateSections()
                _isLoading.value = false
                val localSectionsEmpty = _localQuickPicks.value.isEmpty() &&
                    importedPlaylists.value.isEmpty() &&
                    _newReleases.value.isEmpty() &&
                    _trendingIndia.value.isEmpty() &&
                    _communityPlaylists.value.isEmpty() &&
                    _albumsAndSingles.value.isEmpty()
                if (remoteFailures > 0) {
                    _error.value = if (localSectionsEmpty) {
                        "Couldn't load Home. Check your connection."
                    } else {
                        "Some sections couldn't load."
                    }
                    Log.d(TAG, "offline-or-error elapsed=${SystemClock.elapsedRealtime() - homeStartMs}ms")
                } else {
                    _error.value = null
                }
            }

            val now = System.currentTimeMillis()
            val firstInstall = runCatching { settingsDataStore.firstInstallTimeFlow.firstOrNull() }.getOrNull()
            if (firstInstall == null || firstInstall <= 0L) {
                runCatching { settingsDataStore.setFirstInstallTime(now) }
                _isNewUser.value = true
            } else {
                _isNewUser.value = (now - firstInstall) < (48 * 3600 * 1000L)
            }

            runCatching { settingsDataStore.setLastHomeRefreshTime(now) }
        }
    }

    private suspend fun backfillQuickPicks() {
        val unlocked = homeRecommendationEngine.isQuickPicksUnlocked()
        if (_quickPicks.value.size < 21) {
            val backfillPool = (_trendingIndia.value.ifEmpty { _newReleases.value })
                .filter { ContentQualityFilter.isIndianOrRegional(it) }
            val backfilled = QuickPicksBackfiller.backfill(
                current = _quickPicks.value,
                candidates = backfillPool,
                targetSize = 21,
                trendingFallback = _trendingIndia.value
            )
            if (backfilled.size != _quickPicks.value.size) {
                if (unlocked) {
                    quickPicksRepository.mergeServerPicks(backfilled, "home")
                    val updated = quickPicksRepository.observe().firstOrNull().orEmpty().ifEmpty { backfilled }
                    _quickPicks.value = updated
                    _sectionStates.update { it + ("quick_picks" to SkeletonState.Content(updated)) }
                } else {
                    _quickPicks.value = backfilled
                    _sectionStates.update { it + ("quick_picks" to SkeletonState.Content(backfilled)) }
                }
            }
        }
        if (_quickPicks.value.isEmpty() && _trendingIndia.value.isNotEmpty()) {
            val fallback = _trendingIndia.value.take(10)
            _quickPicks.value = fallback
            _sectionStates.update { it + ("quick_picks" to SkeletonState.Content(fallback)) }
        }
    }

    fun playTrack(track: Track, queue: List<Track> = emptyList(), source: String = "Quick Picks") {
        if (source == "Quick Picks") {
            viewModelScope.launch(Dispatchers.IO) {
                quickPicksRepository.onTap(track)
            }
        }
        playerController.setPlayingFrom(source)
        if (queue.isNotEmpty()) {
            val idx = queue.indexOf(track).coerceAtLeast(0)
            playerController.playQueue(queue, idx, source)
        } else {
            playerController.playTrack(track)
        }
    }

    fun playQueue(tracks: List<Track>, startIndex: Int = 0, source: String = "Quick Picks") {
        playerController.setPlayingFrom(source)
        playerController.playQueue(tracks, startIndex, source)
    }

    fun addToUserQueue(track: Track) {
        playerController.addToUserQueue(track)
    }

    fun playNextInUserQueue(track: Track) {
        playerController.playNextInUserQueue(track)
    }
}
