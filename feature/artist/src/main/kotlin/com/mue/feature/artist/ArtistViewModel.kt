package com.mue.feature.artist

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mue.core.model.PlaybackState
import com.mue.core.model.Track
import com.mue.core.providers.ContentQualityFilter
import com.mue.core.providers.InnerTubeXProvider
import com.mue.core.network.ArtistAlbumDto
import com.mue.core.network.ArtistApiClient
import com.mue.core.network.ArtistDetailDto
import com.mue.core.network.ArtistPlaylistDto
import com.mue.core.network.ArtistTrackDto
import com.mue.core.network.ArtistVideoDto
import com.mue.core.network.YtmArtistSearchItemDto
import com.mue.core.player.PlayerController
import com.mue.core.artist.ArtistService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.math.log10
import kotlin.math.min

sealed interface ArtistUiState {
    data object Loading : ArtistUiState
    data class Success(
        val artist: ArtistDetailDto,
        val isFollowing: Boolean,
        val isContentLoading: Boolean = false
    ) : ArtistUiState
    data class Error(val message: String) : ArtistUiState
}

internal data class ArtistPickResult(
    val artist: YtmArtistSearchItemDto,
    val score: Int,
    val subscriberCount: Long
)

internal object ArtistResolutionHelper {
    private val COVER_KARAOKE_KEYWORDS = listOf("cover", "karaoke", "tribute", "remix")
    private val SUB_REGEX = Regex("""([0-9]+(?:\.[0-9]+)?)\s*([kmb]|lakh|crore)?""", RegexOption.IGNORE_CASE)

    fun normalizeName(raw: String): String =
        raw.trim().lowercase().replace(Regex("\\s+"), " ")

    fun parseSubscriberCount(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val cleaned = raw.replace(",", "").trim()
        val match = SUB_REGEX.find(cleaned) ?: return 0L
        val num = match.groupValues[1].toDoubleOrNull() ?: return 0L
        val mult = when (match.groupValues[2].lowercase()) {
            "k" -> 1_000.0
            "m" -> 1_000_000.0
            "b" -> 1_000_000_000.0
            "lakh" -> 100_000.0
            "crore" -> 10_000_000.0
            else -> 1.0
        }
        return (num * mult).toLong().coerceAtLeast(0L)
    }

    private fun looksIndian(input: String): Boolean {
        val norm = normalizeName(input)
        return ContentQualityFilter.INDIAN_ARTISTS_REGEX.containsMatchIn(input) ||
            ContentQualityFilter.INDIC_SCRIPT_REGEX.containsMatchIn(input) ||
            ContentQualityFilter.INDIAN_KEYWORDS_REGEX.containsMatchIn(input) ||
            ContentQualityFilter.INDIAN_LANGUAGES.any { norm.contains(it) }
    }

    fun scoreAndPickArtist(
        candidates: List<YtmArtistSearchItemDto>,
        input: String
    ): ArtistPickResult? {
        if (candidates.isEmpty()) return null
        val normInput = normalizeName(input)
        val inputIsIndian = looksIndian(input)

        val scored = candidates.map { candidate ->
            val rawName = candidate.name.trim()
            val normCand = normalizeName(rawName)
            var score = 0

            if (normCand == normInput) {
                score += 100
            } else if (normInput.isNotEmpty() && (normCand.contains(normInput) || normInput.contains(normCand))) {
                score += 50
            }

            val isOfficialOrTopic = rawName.endsWith("Official", ignoreCase = true) ||
                rawName.endsWith("- Topic", ignoreCase = true)
            if (isOfficialOrTopic) {
                val base = normCand
                    .removeSuffix("official")
                    .removeSuffix("- topic")
                    .trim()
                if (normInput.isNotEmpty() && (base == normInput || base.contains(normInput) || normInput.contains(base))) {
                    score += 30
                }
            }

            val subs = parseSubscriberCount(candidate.subscribers)
            if (subs > 0L) {
                score += min(40, (log10(subs.toDouble()) * 5.0).toInt().coerceAtLeast(0))
            }

            if (candidate.type?.lowercase() in setOf("artist", "channel")) {
                score += 20
            }

            if (inputIsIndian && ContentQualityFilter.NON_INDIAN_ARTISTS_REGEX.containsMatchIn(rawName)) {
                score -= 80
            }

            if (COVER_KARAOKE_KEYWORDS.any { kw -> normCand.contains(kw) && !normInput.contains(kw) }) {
                score -= 50
            }

            ArtistPickResult(candidate, score, subs)
        }

        val best = scored.maxWithOrNull(
            compareBy<ArtistPickResult> { it.score }.thenBy { it.subscriberCount }
        ) ?: return null

        return if (scored.all { it.score <= 0 }) {
            val first = candidates.first()
            ArtistPickResult(first, 0, parseSubscriberCount(first.subscribers))
        } else {
            best
        }
    }

    fun dedupeKey(title: String?, artist: String?): String {
        val normTitle = (title ?: "").lowercase().replace(Regex("[^a-z0-9]"), "")
        val normArtist = (artist ?: "").lowercase().replace(Regex("[^a-z0-9]"), "")
        return "$normTitle|$normArtist"
    }

    fun filterAndSortTracks(tracks: List<ArtistTrackDto>): List<ArtistTrackDto> {
        val valid = tracks.filter { t -> !(t.title.isNullOrBlank() && t.videoId.isNullOrBlank()) }
        val strict = valid.filter { t ->
            val title = t.title ?: ""
            val artist = t.artist ?: ""
            val album = t.album ?: ""
            val isAi = ContentQualityFilter.isAI(title, artist, album) ||
                ContentQualityFilter.isCounterfeit(title, artist, album)
            val isUgc = t.videoType.equals("UGC", ignoreCase = true)
            !isAi && !isUgc
        }
        val selected = if (strict.size >= 3) {
            strict
        } else {
            val relaxed = valid.filter { t ->
                val title = t.title
                val artist = t.artist ?: ""
                val album = t.album ?: ""
                val isAi = ContentQualityFilter.isAI(title, artist, album) ||
                    ContentQualityFilter.isCounterfeit(title, artist, album)
                val asTrack = t.toTrackOrNull() ?: return@filter false
                !isAi && !title.isNullOrBlank() && title != "Unknown Track" && !ContentQualityFilter.isBlacklisted(asTrack)
            }
            if (relaxed.size > strict.size) relaxed else strict
        }
        return selected.sortedBy { t ->
            when (t.videoType) {
                "ATV" -> 0
                "OMV" -> 1
                else -> 2
            }
        }
    }

    fun partitionAlbums(
        albums: List<ArtistAlbumDto>
    ): Pair<List<ArtistAlbumDto>, List<ArtistAlbumDto>> {
        val fullAlbums = albums.filter {
            val t = it.type?.lowercase()
            t == null || t == "album"
        }
        val singlesEps = albums.filter {
            it.type?.lowercase() in setOf("single", "ep")
        }
        return fullAlbums to singlesEps
    }

    fun mergeFallbackTracks(
        primary: List<ArtistTrackDto>,
        fallback: List<Track>
    ): List<ArtistTrackDto> {
        if (fallback.isEmpty()) return primary
        val seenIds = primary.mapNotNull { it.videoId ?: it.id }.toMutableSet()
        val seenKeys = primary.map { dedupeKey(it.title, it.artist) }.toMutableSet()
        val merged = primary.toMutableList()
        for (track in fallback) {
            if (track.title.isBlank() || track.title == "Unknown Track") continue
            if (ContentQualityFilter.isAI(track) || ContentQualityFilter.isCounterfeit(track) || ContentQualityFilter.isBlacklisted(track)) continue
            val tid = track.youtubeVideoId ?: track.id
            val key = dedupeKey(track.title, track.artist)
            if (tid in seenIds || key in seenKeys) continue
            seenIds.add(tid)
            seenKeys.add(key)
            merged.add(
                ArtistTrackDto(
                    id = track.id,
                    videoId = track.youtubeVideoId ?: track.id,
                    title = track.title,
                    artist = track.artist,
                    album = track.album?.ifBlank { null },
                    artworkUrl = track.artworkUrl,
                    durationMs = track.durationMs,
                    videoType = track.videoType,
                    artistChannelId = track.artistChannelId,
                    albumId = track.albumId
                )
            )
        }
        return merged.sortedBy { t ->
            when (t.videoType) {
                "ATV" -> 0
                "OMV" -> 1
                else -> 2
            }
        }
    }
}

@HiltViewModel
class ArtistViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val artistService: ArtistService,
    private val artistApiClient: ArtistApiClient,
    private val playerController: PlayerController,
    private val innerTubeXProvider: InnerTubeXProvider
) : ViewModel() {

    val artistId: String = savedStateHandle.get<String>("artistId") ?: ""
    private val initialName: String? = savedStateHandle.get<String>("name")?.takeIf { it.isNotBlank() }
    private val initialSubs: String? = savedStateHandle.get<String>("subs")?.takeIf { it.isNotBlank() }
    private val initialArt: String? = savedStateHandle.get<String>("art")?.takeIf { it.isNotBlank() }

    private val _artistDetail = MutableStateFlow<ArtistDetailDto?>(
        if (!initialName.isNullOrBlank()) {
            ArtistDetailDto(
                id = artistId,
                name = initialName,
                artworkUrl = initialArt,
                subscriberCount = initialSubs
            )
        } else null
    )
    private val _isLoading = MutableStateFlow(true)
    private val _error = MutableStateFlow<String?>(null)
    private val _videos = MutableStateFlow<List<ArtistVideoDto>>(emptyList())
    val videos: StateFlow<List<ArtistVideoDto>> = _videos.asStateFlow()
    private val _playlists = MutableStateFlow<List<ArtistPlaylistDto>>(emptyList())
    val playlists: StateFlow<List<ArtistPlaylistDto>> = _playlists.asStateFlow()

    private fun filterAndSortTracks(tracks: List<ArtistTrackDto>): List<ArtistTrackDto> =
        ArtistResolutionHelper.filterAndSortTracks(tracks)

    private suspend fun mergeFallbackTracksIfNeeded(
        detail: ArtistDetailDto,
        resolvedId: String
    ): ArtistDetailDto {
        val cleaned = filterAndSortTracks(detail.topTracks)
        val merged = if (cleaned.size < 3) {
            val fallback = withContext(Dispatchers.IO) {
                runCatching { innerTubeXProvider.getArtist(resolvedId) }.getOrDefault(emptyList())
            }
            ArtistResolutionHelper.mergeFallbackTracks(cleaned, fallback)
        } else {
            cleaned
        }
        return detail.copy(
            artworkUrl = detail.artworkUrl ?: initialArt,
            subscriberCount = detail.subscriberCount ?: initialSubs,
            topTracks = merged
        )
    }

    val playerState: StateFlow<PlaybackState> = playerController.state

    val uiState: StateFlow<ArtistUiState> = combine(
        _artistDetail,
        _isLoading,
        _error,
        artistService.isFollowing(artistId)
    ) { detail: ArtistDetailDto?, loading: Boolean, error: String?, isFollowing: Boolean ->
        when {
            error != null && (detail == null || detail.topTracks.isEmpty()) -> ArtistUiState.Error(error)
            detail != null -> ArtistUiState.Success(
                artist = detail,
                isFollowing = isFollowing,
                isContentLoading = loading
            )
            loading -> ArtistUiState.Loading
            error != null -> ArtistUiState.Error(error)
            else -> ArtistUiState.Loading
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ArtistUiState.Loading)

    init {
        loadArtist()
    }

    fun loadArtist() {
        if (artistId.isBlank()) {
            _error.value = "Invalid artist identifier"
            _isLoading.value = false
            return
        }
        _playlists.value = emptyList()
        viewModelScope.launch {
            _isLoading.value = true
            _error.value = null
            var resolvedId = artistId
            if (!resolvedId.startsWith("UC")) {
                val directTest = artistService.getArtistDetails(resolvedId)
                if (directTest.isSuccess) {
                    val data = directTest.getOrNull()
                    if (data != null) {
                        val merged = mergeFallbackTracksIfNeeded(data, resolvedId)
                        _artistDetail.value = merged
                        val (fullAlbums, singlesEps) = ArtistResolutionHelper.partitionAlbums(merged.albums)
                        loadPlaylists(resolvedId, fullAlbums.size, singlesEps.size)
                    }
                    _isLoading.value = false
                    loadVideos(resolvedId)
                    return@launch
                }
                val searchList = artistApiClient.searchArtists(resolvedId).getOrNull().orEmpty()
                val pick = ArtistResolutionHelper.scoreAndPickArtist(searchList, resolvedId)
                if (pick != null) {
                    resolvedId = pick.artist.id
                    runCatching {
                        Log.d(
                            "ArtistResolver",
                            "picked ${pick.artist.id} name=${pick.artist.name} score=${pick.score} subs=${pick.artist.subscribers}"
                        )
                    }
                }
            }
            artistService.getArtistDetails(resolvedId)
                .onSuccess { data ->
                    val merged = mergeFallbackTracksIfNeeded(data, resolvedId)
                    _artistDetail.value = merged
                    _isLoading.value = false
                    loadVideos(resolvedId)
                    val (fullAlbums, singlesEps) = ArtistResolutionHelper.partitionAlbums(merged.albums)
                    loadPlaylists(resolvedId, fullAlbums.size, singlesEps.size)
                }
                .onFailure { err ->
                    _error.value = err.message ?: "Failed to load artist details"
                    _isLoading.value = false
                }
        }
    }

    private fun loadPlaylists(id: String, albumsCount: Int, singlesCount: Int) {
        viewModelScope.launch {
            artistService.getArtistPlaylists(id)
                .onSuccess { list ->
                    _playlists.value = list
                }
                .onFailure {
                    _playlists.value = emptyList()
                }
            runCatching {
                Log.d(
                    "ArtistViewModel",
                    "content albums=$albumsCount singles=$singlesCount playlists=${_playlists.value.size}"
                )
            }
        }
    }

    private fun loadVideos(id: String) {
        viewModelScope.launch {
            artistService.getArtistVideos(id).onSuccess { vids ->
                _videos.value = vids.filter { v ->
                    val title = v.title ?: v.name ?: ""
                    !ContentQualityFilter.isAI(title) && !ContentQualityFilter.isCounterfeit(title) && !v.videoType.equals("UGC", ignoreCase = true)
                }
                runCatching { Log.d("ArtistViewModel", "videos loaded size=${_videos.value.size} id=$id") }
            }
        }
    }

    fun toggleFollow() {
        val detail = _artistDetail.value ?: return
        viewModelScope.launch {
            artistService.toggleFollow(
                artistId = detail.id,
                artistName = detail.name,
                thumbnailUrl = detail.artworkUrl
            )
        }
    }

    fun playTrack(track: Track) {
        val artistName = _artistDetail.value?.name ?: "Artist Profile"
        playerController.setPlayingFrom(artistName)
        val tracks = _artistDetail.value?.topTracks?.mapNotNull { it.toTrackOrNull() } ?: listOf(track)
        val index = tracks.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        playerController.playQueue(tracks, index, artistName)
    }

    fun playAll() {
        val artistName = _artistDetail.value?.name ?: "Artist Profile"
        playerController.setPlayingFrom(artistName)
        val tracks = _artistDetail.value?.topTracks?.mapNotNull { it.toTrackOrNull() } ?: return
        if (tracks.isNotEmpty()) {
            playerController.playQueue(tracks, 0, artistName)
        }
    }

    fun shuffle() {
        val artistName = _artistDetail.value?.name ?: "Artist Profile"
        playerController.setPlayingFrom(artistName)
        val tracks = _artistDetail.value?.topTracks?.mapNotNull { it.toTrackOrNull() }?.shuffled() ?: return
        if (tracks.isNotEmpty()) {
            playerController.playQueue(tracks, 0, artistName)
        }
    }

    fun addToUserQueue(track: Track) {
        playerController.addToUserQueue(track)
    }

    fun playNextInUserQueue(track: Track) {
        playerController.playNextInUserQueue(track)
    }
}

