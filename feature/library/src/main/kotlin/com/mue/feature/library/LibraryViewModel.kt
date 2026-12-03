package com.mue.feature.library

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.mue.core.database.AudioCacheDao
import com.mue.core.database.AudioCacheEntity
import com.mue.core.database.DownloadDao
import com.mue.core.database.DownloadEntity
import com.mue.core.database.FollowedArtistDao
import com.mue.core.database.FollowedArtistEntity
import com.mue.core.database.ImportedPlaylistDao
import com.mue.core.database.ImportedPlaylistTrackDao
import com.mue.core.database.LibraryDao
import com.mue.core.database.LikedSongEntity
import com.mue.core.database.PlaybackHistoryEntity
import com.mue.core.database.PlaylistEntity
import com.mue.core.database.SongDao
import com.mue.core.database.toTrack
import com.mue.core.datastore.SettingsDataStore
import com.mue.core.model.ProviderId
import com.mue.core.model.Track
import com.mue.core.network.PlaylistApiClient
import com.mue.core.player.PlayerController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class UnifiedPlaylist(
    val id: String,
    val name: String,
    val artworkUrl: String? = null,
    val trackCount: Int = 0,
    val source: String = "local",
    val updatedAt: Long = System.currentTimeMillis(),
    val isImported: Boolean = false
)

data class LibraryHeroStats(
    val historyCount: Int = 0,
    val historyArtworks: List<String> = emptyList(),
    val likedCount: Int = 0,
    val likedArtworks: List<String> = emptyList(),
    val downloadsCount: Int = 0,
    val downloadedArtworks: List<String> = emptyList(),
    val cachedCount: Int = 0,
    val cachedArtworks: List<String> = emptyList()
)

data class SavedAlbum(
    val title: String,
    val artist: String,
    val artworkUrl: String? = null,
    val trackCount: Int = 0,
    val tracks: List<Track> = emptyList()
)

data class CachedTrackUi(
    val track: Track,
    val fileSize: Long
)

@HiltViewModel
class LibraryViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val libraryDao: LibraryDao,
    private val importedPlaylistDao: ImportedPlaylistDao,
    private val importedPlaylistTrackDao: ImportedPlaylistTrackDao,
    private val downloadDao: DownloadDao,
    private val audioCacheDao: AudioCacheDao,
    private val songDao: SongDao,
    private val followedArtistDao: FollowedArtistDao,
    private val playerController: PlayerController,
    private val playlistApiClient: PlaylistApiClient,
    private val settingsDataStore: SettingsDataStore
) : ViewModel() {

    val librarySortOrder: StateFlow<String> = settingsDataStore.librarySortOrderFlow
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "Recently Added")

    fun setLibrarySortOrder(order: String) {
        viewModelScope.launch(Dispatchers.IO) { settingsDataStore.setLibrarySortOrder(order) }
    }

    val libraryViewMode: StateFlow<String> = settingsDataStore.libraryViewModeFlow
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "grid")

    fun setLibraryViewMode(mode: String) {
        viewModelScope.launch(Dispatchers.IO) { settingsDataStore.setLibraryViewMode(mode) }
    }

    val likedCount: StateFlow<Int> = libraryDao.getLikedSongsCount()
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val downloadsCount: StateFlow<Int> = downloadDao.getDownloadsCount()
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val historyCount: StateFlow<Int> = libraryDao.getRecentHistoryCount()
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val likedSongs: StateFlow<List<LikedSongEntity>> = libraryDao.getLikedSongs()
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloadedSongs: StateFlow<List<DownloadEntity>> = downloadDao.getCompletedDownloads()
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playlists: StateFlow<List<PlaylistEntity>> = libraryDao.getPlaylists()
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentHistory: StateFlow<List<PlaybackHistoryEntity>> = libraryDao.getRecentHistory()
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val likedArtworks: StateFlow<List<String>> = likedSongs
        .map { it.take(3).mapNotNull { s -> s.artworkUrl } }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val historyArtworks: StateFlow<List<String>> = recentHistory
        .map { it.take(3).mapNotNull { h -> h.artworkUrl } }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloadedArtworks: StateFlow<List<String>> = downloadedSongs
        .map { it.take(4).mapNotNull { d -> d.artworkUrl } }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val cachedSongsCount: StateFlow<Int> = audioCacheDao.observeCount()
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val cachedSongsList: StateFlow<List<AudioCacheEntity>> = audioCacheDao.observeAllSortedByLru()
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val cachedSongsArtwork: StateFlow<List<String>> = cachedSongsList
        .map { entries ->
            entries.take(4).mapNotNull { entry ->
                songDao.getSongById(entry.songId)?.artworkUrl
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val cachedTracks: StateFlow<List<CachedTrackUi>> = cachedSongsList
        .map { entries ->
            entries.mapNotNull { entry ->
                songDao.getSongById(entry.songId)?.let { song ->
                    CachedTrackUi(
                        track = Track(
                            id = song.id,
                            title = song.title,
                            artist = song.artist,
                            album = song.album ?: "",
                            artworkUrl = song.artworkUrl,
                            durationMs = song.durationMs,
                            provider = try { ProviderId.valueOf(song.provider) } catch (_: Exception) { ProviderId.JIOSAAVN },
                            youtubeVideoId = song.youtubeVideoId,
                            language = song.language
                        ),
                        fileSize = entry.fileSize
                    )
                }
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val heroStats: StateFlow<LibraryHeroStats> = combine(
        combine(historyCount, historyArtworks, likedCount, likedArtworks) { hc, ha, lc, la ->
            LibraryHeroStats(historyCount = hc, historyArtworks = ha, likedCount = lc, likedArtworks = la)
        },
        combine(downloadsCount, downloadedArtworks, cachedSongsCount, cachedSongsArtwork) { dc, da, cc, ca ->
            LibraryHeroStats(downloadsCount = dc, downloadedArtworks = da, cachedCount = cc, cachedArtworks = ca)
        }
    ) { left, right ->
        left.copy(
            downloadsCount = right.downloadsCount,
            downloadedArtworks = right.downloadedArtworks,
            cachedCount = right.cachedCount,
            cachedArtworks = right.cachedArtworks
        )
    }.flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LibraryHeroStats())

    private val _localFiles = MutableStateFlow<List<Track>>(emptyList())
    val localFiles: StateFlow<List<Track>> = _localFiles.asStateFlow()

    val localFilesArtworks: StateFlow<List<String>> = localFiles
        .map { files -> files.take(1).mapNotNull { it.artworkUrl } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Combined Unified Playlists (Local + Imported) with actual track count
    val unifiedPlaylists: StateFlow<List<UnifiedPlaylist>> = combine(
        libraryDao.getPlaylists(),
        importedPlaylistDao.getAll(),
        libraryDao.getAllPlaylistTracks()
    ) { userPls, importedPls, allTracks ->
        val userMapped = userPls.map { p ->
            val count = allTracks.count { it.playlistId == p.id }
            UnifiedPlaylist(
                id = p.id,
                name = p.name,
                artworkUrl = p.artworkUrl,
                trackCount = count,
                source = "local",
                updatedAt = p.updatedAt,
                isImported = false
            )
        }
        val importedMapped = importedPls.map { ip ->
            UnifiedPlaylist(
                id = ip.id,
                name = ip.name,
                artworkUrl = ip.artworkUrl,
                trackCount = ip.trackCount,
                source = ip.source,
                updatedAt = ip.importedAt,
                isImported = true
            )
        }
        (userMapped + importedMapped).sortedByDescending { it.updatedAt }
    }.flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playlistArtworks: StateFlow<List<String>> = unifiedPlaylists
        .map { it.take(3).mapNotNull { p -> p.artworkUrl } }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playlistsCount: StateFlow<Int> = unifiedPlaylists
        .map { it.size }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val followedArtists: StateFlow<List<FollowedArtistEntity>> = followedArtistDao.getAll()
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val savedAlbums: StateFlow<List<SavedAlbum>> = likedSongs
        .map { songs ->
            songs.filter { !it.album.isNullOrBlank() }
                .groupBy { it.album!!.trim() }
                .map { (albumName, entries) ->
                    SavedAlbum(
                        title = albumName,
                        artist = entries.first().artist,
                        artworkUrl = entries.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl,
                        trackCount = entries.size,
                        tracks = entries.map { it.toTrack() }
                    )
                }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    init {
        val initStartMs = SystemClock.uptimeMillis()
        viewModelScope.launch(Dispatchers.IO) {
            val localDeferred = async { loadLocalFilesInternal() }
            val remoteDeferred = async {
                try {
                    val res = playlistApiClient.getUnifiedPlaylists()
                    if (res.isFailure) {
                        _error.value = "Couldn't sync library. Pull to retry."
                    }
                } catch (_: Exception) {
                    _error.value = "Couldn't sync library. Pull to retry."
                }
            }
            awaitAll(localDeferred, remoteDeferred)
            Log.d("LibraryViewModel", "init parallel load finished in ${SystemClock.uptimeMillis() - initStartMs}ms")
        }
    }

    private suspend fun loadLocalFilesInternal() {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        if (ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED) {
            _localFiles.value = emptyList()
            return
        }
        _localFiles.value = queryDeviceAudio(context)
    }

    fun refreshLocalFiles() {
        viewModelScope.launch(Dispatchers.IO) {
            loadLocalFilesInternal()
        }
    }

    fun playTrack(track: Track, queue: List<Track> = listOf(track), source: String = "Library") {
        viewModelScope.launch {
            playerController.setPlayingFrom(source)
            playerController.setQueue(queue)
            playerController.playTrack(track)
        }
    }

    fun playQueue(queue: List<Track>, shuffle: Boolean = false, source: String = "Library") {
        if (queue.isEmpty()) return
        viewModelScope.launch {
            val targetQueue = if (shuffle) queue.shuffled() else queue
            playerController.setPlayingFrom(source)
            playerController.setQueue(targetQueue)
            playerController.playTrack(targetQueue.first())
        }
    }

    fun createPlaylist(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val entity = PlaylistEntity(
                id = UUID.randomUUID().toString(),
                name = name.trim(),
                artworkUrl = null,
                createdAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis()
            )
            libraryDao.insertPlaylist(entity)
        }
    }

    fun refresh() {
        viewModelScope.launch {
            runCatching { libraryDao.getRecentHistory(1) }
        }
    }

    fun playPlaylist(id: String, isImported: Boolean) {
        viewModelScope.launch {
            val playlistName = unifiedPlaylists.value.find { it.id == id }?.name ?: "Playlist"
            playerController.setPlayingFrom(playlistName)
            if (isImported) {
                val tracks = importedPlaylistTrackDao.getTracksForPlaylist(id).firstOrNull() ?: emptyList()
                if (tracks.isNotEmpty()) {
                    val domainTracks = tracks.map { it.toTrack() }
                    playerController.setQueue(domainTracks)
                    playerController.playTrack(domainTracks.first())
                }
            } else {
                val tracks = libraryDao.getPlaylistTracks(id).firstOrNull() ?: emptyList()
                if (tracks.isNotEmpty()) {
                    val domainTracks = tracks.map { pt ->
                        Track(
                            id = pt.providerTrackId,
                            title = pt.title,
                            artist = pt.artist,
                            album = pt.album ?: "",
                            artworkUrl = pt.artworkUrl,
                            durationMs = pt.durationMs,
                            provider = try { ProviderId.valueOf(pt.provider) } catch (_: Exception) { ProviderId.JIOSAAVN }
                        )
                    }
                    playerController.setQueue(domainTracks)
                    playerController.playTrack(domainTracks.first())
                }
            }
        }
    }
}
