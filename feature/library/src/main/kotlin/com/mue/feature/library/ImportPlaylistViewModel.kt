package com.mue.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mue.core.database.ImportedPlaylistDao
import com.mue.core.database.ImportedPlaylistEntity
import com.mue.core.database.ImportedPlaylistTrackDao
import com.mue.core.database.ImportedPlaylistTrackEntity
import com.mue.core.network.ImportError
import com.mue.core.network.LoginRequiredException
import com.mue.core.network.PlaylistApiClient
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class CollectionTarget(
    val id: String,
    val title: String,
    val art: String?,
    val isImported: Boolean = true
)

@HiltViewModel
class ImportPlaylistViewModel @Inject constructor(
    private val playlistApiClient: PlaylistApiClient,
    private val importedPlaylistDao: ImportedPlaylistDao,
    private val importedPlaylistTrackDao: ImportedPlaylistTrackDao
) : ViewModel() {

    private val _urlInput = MutableStateFlow("")
    val urlInput: StateFlow<String> = _urlInput.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _loginRequired = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val loginRequired: SharedFlow<Unit> = _loginRequired.asSharedFlow()

    private val _navigateTo = MutableSharedFlow<CollectionTarget>(extraBufferCapacity = 1)
    val navigateTo: SharedFlow<CollectionTarget> = _navigateTo.asSharedFlow()

    val importedPlaylists: StateFlow<List<UnifiedPlaylist>> = importedPlaylistDao.getAll()
        .map { list ->
            list.map { ip ->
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
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun onUrlChange(newUrl: String) {
        _urlInput.value = newUrl
        if (_error.value != null) _error.value = null
    }

    fun clearError() {
        _error.value = null
    }

    private fun validateLocally(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return "Please paste a playlist URL"
        if (trimmed.length > 2048) return "That doesn't look like a YouTube Music or Spotify playlist URL"
        val bareIdRegex = Regex("^[A-Za-z0-9_-]{10,}$")
        if (bareIdRegex.matches(trimmed) || trimmed.startsWith("spotify:playlist:", ignoreCase = true)) {
            return null
        }
        val isHttp = trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        if (!isHttp) {
            return "That doesn't look like a YouTube Music or Spotify playlist URL"
        }
        val allowedHosts = setOf(
            "music.youtube.com",
            "www.youtube.com",
            "youtube.com",
            "youtu.be",
            "open.spotify.com",
            "spotify.link"
        )
        val host = runCatching { java.net.URI(trimmed).host?.lowercase() }.getOrNull()
        if (host == null || host !in allowedHosts) {
            return "That doesn't look like a YouTube Music or Spotify playlist URL"
        }
        return null
    }

    fun onSubmit(url: String = _urlInput.value) {
        val trimmed = url.trim()
        val localError = validateLocally(trimmed)
        if (localError != null) {
            _error.value = localError
            return
        }
        if (_isLoading.value) return

        viewModelScope.launch {
            _isLoading.value = true
            _error.value = null

            playlistApiClient.importPlaylist(trimmed)
                .onSuccess { res ->
                    val playlistId = UUID.randomUUID().toString()
                    val source = if (trimmed.contains("spotify", ignoreCase = true)) "spotify" else "youtube"
                    val artwork = res.thumbnail ?: res.tracks.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl

                    importedPlaylistDao.insert(
                        ImportedPlaylistEntity(
                            id = playlistId,
                            name = res.title,
                            artworkUrl = artwork,
                            trackCount = res.tracks.size,
                            source = source
                        )
                    )
                    val trackEntities = res.tracks.mapIndexed { idx, t ->
                        ImportedPlaylistTrackEntity(
                            id = "${playlistId}_$idx",
                            importedPlaylistId = playlistId,
                            position = idx,
                            provider = source,
                            providerTrackId = t.videoId.ifBlank { "${playlistId}_trk_$idx" },
                            title = t.title,
                            artists = t.artists,
                            durationMs = t.durationMs,
                            artworkUrl = t.artworkUrl
                        )
                    }
                    importedPlaylistTrackDao.insertAll(trackEntities)

                    _urlInput.value = ""
                    _isLoading.value = false
                    _navigateTo.emit(
                        CollectionTarget(
                            id = playlistId,
                            title = res.title,
                            art = artwork,
                            isImported = true
                        )
                    )
                }
                .onFailure { err ->
                    _isLoading.value = false
                    when (err) {
                        is LoginRequiredException -> _loginRequired.emit(Unit)
                        is ImportError.InvalidUrl -> _error.value = err.message ?: "That doesn't look like a YouTube Music or Spotify playlist URL"
                        is ImportError.SpotifyCookieRequired -> _error.value = "This Spotify playlist needs a login cookie"
                        is ImportError.SpotifyAuthFailed -> _error.value = "Spotify login expired. Re-paste your cookie."
                        is ImportError.SidecarError -> _error.value = "Import service is waking up. Try again."
                        is ImportError.Network -> _error.value = "No connection. Check your network."
                        is ImportError.Unauthorized -> _loginRequired.emit(Unit)
                        else -> _error.value = "Couldn't import this playlist."
                    }
                }
        }
    }
}
