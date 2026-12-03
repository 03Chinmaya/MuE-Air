package com.mue.core.player

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import org.json.JSONArray
import org.json.JSONObject
import com.mue.core.common.storage.AudioCacheManager
import com.mue.core.database.LibraryDao
import com.mue.core.database.LikedSongEntity
import com.mue.core.database.PlaybackHistoryEntity
import com.mue.core.database.SongDao
import com.mue.core.database.SongEntity
import com.mue.core.datastore.SettingsDataStore
import com.mue.core.model.MAX_QUEUE_SIZE
import com.mue.core.model.PlaybackState
import com.mue.core.model.PlaybackRepeatMode
import com.mue.core.model.ProviderId
import com.mue.core.model.QueueTier
import com.mue.core.model.TieredQueue
import com.mue.core.model.TieredQueueSnapshot
import com.mue.core.model.Track
import com.mue.core.model.toSnapshot
import com.mue.core.providers.JioSaavnProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@OptIn(UnstableApi::class)
@Singleton
class PlayerController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val audioCacheManager: AudioCacheManager,
    private val downloadManager: DownloadManager,
    private val cacheDataSourceFactory: CacheDataSource.Factory,
    private val songDao: SongDao,
    private val jioSaavnProvider: JioSaavnProvider,
    private val libraryDao: LibraryDao,
    private val settingsDataStore: SettingsDataStore,
    private val queueRecommendationEngine: QueueRecommendationEngine,
    private val streamUrlResolver: StreamUrlResolver,
    private val trackMatcher: TrackMatcher,
    private val cachePolicyRegistry: CachePolicyRegistry
) {
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    // Low-latency configuration: 500ms initial buffer for fast startup, 2500ms min buffer
    private val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(2500, 15000, 500, 1000)
        .build()

    val exoPlayer: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(cacheDataSourceFactory))
        .setLoadControl(loadControl)
        .setWakeMode(C.WAKE_MODE_LOCAL)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .setUsage(C.USAGE_MEDIA)
                .build(),
            false // handleAudioFocus = false so manual AudioFocusRequest controls Duck vs Pause behavior
        )
        .setHandleAudioBecomingNoisy(true)
        .build()

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val _isBuffering = MutableStateFlow(false)
    val isBuffering: StateFlow<Boolean> = _isBuffering.asStateFlow()

    private val _playbackError = MutableStateFlow<String?>(null)
    val playbackError: StateFlow<String?> = _playbackError.asStateFlow()

    private val _queuePrefetching = MutableStateFlow(false)
    val queuePrefetching: StateFlow<Boolean> = _queuePrefetching.asStateFlow()

    private val resolvedVideoIds = ConcurrentHashMap<String, String>()

    fun clearPlaybackError() {
        _playbackError.value = null
    }

    fun replayCurrent() {
        val current = _state.value.currentTrack ?: return
        _playbackError.value = null
        playTrack(current, preserveTieredQueue = true, initialPositionMs = _state.value.positionMs)
    }

    private val _tieredQueue = MutableStateFlow(TieredQueue())
    val tieredQueue: StateFlow<TieredQueue> = _tieredQueue.asStateFlow()

    private val _queue = MutableStateFlow<List<Track>>(emptyList())
    val queue: StateFlow<List<Track>> = _queue.asStateFlow()
    val flatQueue: StateFlow<List<Track>> = queue

    private fun syncFlatQueueFromTiered() {
        val flat = _tieredQueue.value.toFlatList()
        _queue.value = flat
        _state.value = _state.value.copy(queue = flat)
    }

    private fun syncTieredPosition(track: Track) {
        val tq = _tieredQueue.value
        val userIndex = tq.user.items.indexOfFirst { it.id == track.id }
        val contextIndex = tq.context.items.indexOfFirst { it.id == track.id }
        val autoIndex = tq.autoplay.items.indexOfFirst { it.id == track.id }
        val newTier = when {
            userIndex >= 0 -> TieredQueue.Tier.USER
            contextIndex >= 0 -> TieredQueue.Tier.CONTEXT
            autoIndex >= 0 -> TieredQueue.Tier.AUTOPLAY
            else -> return
        }
        val newIndex = when (newTier) {
            TieredQueue.Tier.USER -> userIndex
            TieredQueue.Tier.CONTEXT -> contextIndex
            TieredQueue.Tier.AUTOPLAY -> autoIndex
        }
        if (tq.currentTier == newTier && tq.currentIndex == newIndex) return
        _tieredQueue.value = tq.copy(currentTier = newTier, currentIndex = newIndex)
        schedulePersist()
    }

    fun playNextInUserQueue(track: Track) {
        val tq = _tieredQueue.value
        val updatedUser = listOf(track) + tq.user.items.filter { it.id != track.id }
        _tieredQueue.value = tq.copy(user = QueueTier.User(updatedUser))
        syncFlatQueueFromTiered()
        schedulePersist()
    }

    fun addToUserQueue(track: Track) {
        val tq = _tieredQueue.value
        val updatedUser = tq.user.items.filter { it.id != track.id } + track
        _tieredQueue.value = tq.copy(user = QueueTier.User(updatedUser))
        syncFlatQueueFromTiered()
        schedulePersist()
    }

    fun removeUserQueueItem(index: Int): Track? {
        val tq = _tieredQueue.value
        val items = tq.user.items.toMutableList()
        if (index !in items.indices) return null
        val removed = items.removeAt(index)
        _tieredQueue.value = tq.copy(user = QueueTier.User(items))
        syncFlatQueueFromTiered()
        schedulePersist()
        return removed
    }

    fun restoreUserQueueItem(track: Track, index: Int) {
        val tq = _tieredQueue.value
        val items = tq.user.items.toMutableList()
        val safeIdx = index.coerceIn(0, items.size)
        items.add(safeIdx, track)
        _tieredQueue.value = tq.copy(user = QueueTier.User(items))
        syncFlatQueueFromTiered()
        schedulePersist()
    }

    fun jumpToTierItem(tier: TieredQueue.Tier, index: Int) {
        val tq = _tieredQueue.value
        when (tier) {
            TieredQueue.Tier.CONTEXT -> {
                val track = tq.context.items.getOrNull(index) ?: return
                _tieredQueue.value = tq.copy(currentTier = TieredQueue.Tier.CONTEXT, currentIndex = index)
                syncFlatQueueFromTiered()
                schedulePersist()
                playTrack(track, preserveTieredQueue = true)
            }
            TieredQueue.Tier.USER -> {
                val track = tq.user.items.getOrNull(index) ?: return
                val remainingUser = tq.user.items.drop(index + 1)
                _tieredQueue.value = tq.copy(
                    user = QueueTier.User(remainingUser),
                    currentTier = TieredQueue.Tier.USER,
                    currentIndex = 0
                )
                syncFlatQueueFromTiered()
                schedulePersist()
                playTrack(track, preserveTieredQueue = true)
            }
            TieredQueue.Tier.AUTOPLAY -> {
                val track = tq.autoplay.items.getOrNull(index) ?: return
                _tieredQueue.value = tq.copy(
                    currentTier = TieredQueue.Tier.AUTOPLAY,
                    currentIndex = index
                )
                syncFlatQueueFromTiered()
                schedulePersist()
                playTrack(track, preserveTieredQueue = true)
            }
        }
    }

    fun clearQueue() {
        topUpRetryAttempt = 0
        _topUpRetryExhausted.value = false
        topUpRetryJob?.cancel()
        _tieredQueue.value = TieredQueue()
        _queue.value = emptyList()
        exoPlayer.clearMediaItems()
        _state.value = _state.value.copy(
            currentTrack = null,
            queue = emptyList(),
            isPlaying = false
        )
        schedulePersist(0L)
    }

    fun moveUserQueueItem(from: Int, to: Int) {
        val currentTq = _tieredQueue.value
        val updatedTq = QueueMutationHelper.moveUserQueueItem(currentTq, from, to) ?: return
        if (updatedTq == currentTq) return
        _tieredQueue.value = updatedTq
        syncFlatQueueFromTiered()
        schedulePersist()
    }

    private val shuffleStrategy = QueueShuffleStrategy()

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private var preferredAudioDevice: AudioDeviceInfo? = null

    private fun classifyAudioDevice(device: AudioDeviceInfo): String {
        return when (device.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_BLE_BROADCAST -> {
                val name = device.productName?.toString()?.trim()
                if (!name.isNullOrBlank()) name else "Bluetooth"
            }
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired Headphones"
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE -> "USB Audio"
            AudioDeviceInfo.TYPE_HDMI,
            AudioDeviceInfo.TYPE_LINE_ANALOG,
            AudioDeviceInfo.TYPE_LINE_DIGITAL -> "External Audio"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "This phone"
            else -> {
                val name = device.productName?.toString()?.trim()
                if (!name.isNullOrBlank()) name else "This phone"
            }
        }
    }

    private fun detectAudioRoute(): String {
        val am = audioManager ?: return "This phone"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val preferred = preferredAudioDevice
            if (preferred != null) {
                return classifyAudioDevice(preferred)
            }
            val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            // Priority 1: Bluetooth
            devices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                it.type == AudioDeviceInfo.TYPE_BLE_BROADCAST
            }?.let { return classifyAudioDevice(it) }

            // Priority 2: Wired & USB
            devices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE
            }?.let { return classifyAudioDevice(it) }

            // Priority 3: External (HDMI, Line)
            devices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_HDMI ||
                it.type == AudioDeviceInfo.TYPE_LINE_ANALOG ||
                it.type == AudioDeviceInfo.TYPE_LINE_DIGITAL
            }?.let { return classifyAudioDevice(it) }

            // Priority 4: Built-in speaker
            devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let {
                return "This phone"
            }
        }
        return "This phone"
    }

    fun setPreferredAudioDevice(device: AudioDeviceInfo?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val am = audioManager
            val speaker = am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            }
            val target = device ?: speaker
            preferredAudioDevice = target
            exoPlayer.setPreferredAudioDevice(target)
            _audioRoute.value = detectAudioRoute()
        }
    }

    private val _audioRoute = MutableStateFlow(detectAudioRoute())
    val audioRoute: StateFlow<String> = _audioRoute.asStateFlow()

    private val _playingFrom = MutableStateFlow("Unknown")
    val playingFrom: StateFlow<String> = _playingFrom.asStateFlow()

    private var sleepTimerJob: kotlinx.coroutines.Job? = null
    private var sessionTasteVector = SessionTasteVector()
    private val _sleepTimerMinutes = MutableStateFlow<Int?>(null)
    val sleepTimerMinutes: StateFlow<Int?> = _sleepTimerMinutes.asStateFlow()
    private var sleepWhenTrackEnds: Boolean = false

    private var activeStreamUrl: String? = null
    private var currentHistoryId: String? = null
    private var currentTrackStartTime: Long = 0L
    private var isResolvingRadio: Boolean = false
    private var topUpRetryAttempt: Int = 0
    private var topUpRetryJob: kotlinx.coroutines.Job? = null
    private val _topUpRetryExhausted = MutableStateFlow(false)
    val topUpRetryExhausted: StateFlow<Boolean> = _topUpRetryExhausted.asStateFlow()
    private val MAX_TOPUP_RETRY = 3
    private val TOPUP_BACKOFF_MS = longArrayOf(2_000L, 5_000L, 12_000L)
    private var hasTriggered80PercentPrefetch: Boolean = false
    @Volatile
    private var hasTriggeredVideoIdResolve: Boolean = false
    @Volatile
    private var hasTriggeredInitialQueuePrefetch: Boolean = false
    @Volatile
    private var midPlayRecoveryAttempted: Boolean = false
    @Volatile
    private var pendingPlayStartMs: Long = 0L
    @Volatile
    private var pendingPlayTrackId: String? = null
    private var audioFocusBehavior: String = "duck"
    private var pausedByTransientFocusLoss = false

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                pausedByTransientFocusLoss = false
                exoPlayer.pause()
                abandonAudioFocus()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (exoPlayer.isPlaying) {
                    pausedByTransientFocusLoss = true
                    exoPlayer.pause()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (audioFocusBehavior == "pause") {
                    if (exoPlayer.isPlaying) {
                        pausedByTransientFocusLoss = true
                        exoPlayer.pause()
                    }
                } else {
                    exoPlayer.volume = 0.2f
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                exoPlayer.volume = 1.0f
                if (pausedByTransientFocusLoss) {
                    pausedByTransientFocusLoss = false
                    exoPlayer.play()
                }
            }
        }
    }

    private val audioFocusRequest: android.media.AudioFocusRequest? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val playbackAttributes = android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(playbackAttributes)
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener(audioFocusChangeListener)
                .build()
        } else {
            null
        }
    }

    private fun requestAudioFocus(): Boolean {
        val am = audioManager ?: return true
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && audioFocusRequest != null) {
            am.requestAudioFocus(audioFocusRequest!!)
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(
                audioFocusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }
        return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && audioFocusRequest != null) {
            am.abandonAudioFocusRequest(audioFocusRequest!!)
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(audioFocusChangeListener)
        }
    }

    private fun buildMediaItem(track: Track, streamUrl: String): MediaItem {
        val mediaUri = if (!streamUrl.startsWith("http://") && !streamUrl.startsWith("https://")) {
            Uri.fromFile(File(streamUrl))
        } else {
            Uri.parse(streamUrl)
        }

        val mediaMetadata = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.album)
            .apply {
                if (!track.artworkUrl.isNullOrBlank()) {
                    setArtworkUri(Uri.parse(track.artworkUrl))
                }
            }
            .build()

        return MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(mediaUri)
            .setCustomCacheKey(track.id)
            .setMediaMetadata(mediaMetadata)
            .build()
    }

    fun prefetch(track: Track) {
        scope.launch(Dispatchers.IO) {
            try {
                streamUrlResolver.resolve(track)
            } catch (e: Exception) {
                android.util.Log.w("PlayerController", "Prefetch failed for ${track.id}", e)
            }
        }
    }

    private fun prefetchLookaheadAudio() {
        val current = _state.value.currentTrack ?: return
        val currentQueue = _queue.value
        val currentIndex = currentQueue.indexOfFirst { it.id == current.id }
        val lookahead = if (currentIndex >= 0) {
            currentQueue.drop(currentIndex + 1).take(3)
        } else {
            emptyList()
        }
        if (lookahead.isEmpty()) return

        scope.launch(Dispatchers.IO) {
            for (nextTrack in lookahead) {
                try {
                    var alreadyAdded = false
                    withContext(Dispatchers.Main) {
                        for (i in 0 until exoPlayer.mediaItemCount) {
                            if (exoPlayer.getMediaItemAt(i).mediaId == nextTrack.id) {
                                alreadyAdded = true
                                break
                            }
                        }
                    }
                    if (alreadyAdded) continue

                    val nextStreamUrl = streamUrlResolver.resolve(nextTrack)
                    if (!nextStreamUrl.isNullOrBlank()) {
                        val nextMediaItem = buildMediaItem(nextTrack, nextStreamUrl)
                        withContext(Dispatchers.Main) {
                            var recheckAdded = false
                            for (i in 0 until exoPlayer.mediaItemCount) {
                                if (exoPlayer.getMediaItemAt(i).mediaId == nextTrack.id) {
                                    recheckAdded = true
                                    break
                                }
                            }
                            if (!recheckAdded) {
                                exoPlayer.addMediaItem(nextMediaItem)
                            }
                        }
                    }
                } catch (e: Exception) {
                    android.util.Log.w("PlayerController", "Lookahead prefetch failed for ${nextTrack.id}", e)
                }
            }
        }
    }

    fun checkAndPrefetchQueuePublic() {
        topUpRetryAttempt = 0
        _topUpRetryExhausted.value = false
        topUpRetryJob?.cancel()
        checkAndPrefetchQueue()
    }

    fun startRadioFromCurrent() {
        val current = _state.value.currentTrack ?: return
        playTrack(current, preserveTieredQueue = false)
    }

    private fun checkAndPrefetchQueue() {
        val current = _state.value.currentTrack ?: return
        val currentQueue = _queue.value
        val currentIndex = currentQueue.indexOfFirst { it.id == current.id }
        val remainingCount = if (currentIndex >= 0) {
            currentQueue.size - 1 - currentIndex
        } else {
            currentQueue.size
        }

        if (remainingCount < 5 && !isResolvingRadio) {
            isResolvingRadio = true
            _queuePrefetching.value = true
            scope.launch(Dispatchers.IO) {
                val startMs = SystemClock.elapsedRealtime()
                var fetchSucceeded = false
                try {
                    val candidates = queueRecommendationEngine.generateRadioCandidates(
                        seedTrack = current,
                        recentTracks = currentQueue,
                        sessionTasteVector = sessionTasteVector
                    )
                    if (candidates.isNotEmpty()) {
                        fetchSucceeded = true
                        topUpRetryAttempt = 0
                        _topUpRetryExhausted.value = false
                        topUpRetryJob?.cancel()
                        withContext(Dispatchers.Main) {
                            val updated = QueueMutationHelper.appendRadioTopUp(_tieredQueue.value, candidates)
                            if (updated != _tieredQueue.value) {
                                _tieredQueue.value = updated
                                syncFlatQueueFromTiered()
                                persistPlaybackStateNow()
                            }
                        }
                    }
                    android.util.Log.d("PlayerController", "queue prefetch done in ${SystemClock.elapsedRealtime() - startMs}ms")
                } catch (e: Exception) {
                    android.util.Log.w("PlayerController", "Queue auto-fill failed", e)
                } finally {
                    isResolvingRadio = false
                    _queuePrefetching.value = false
                    if (!fetchSucceeded) {
                        if (topUpRetryAttempt < MAX_TOPUP_RETRY) {
                            val backoffMs = TOPUP_BACKOFF_MS[topUpRetryAttempt]
                            topUpRetryAttempt++
                            topUpRetryJob?.cancel()
                            topUpRetryJob = scope.launch {
                                delay(backoffMs)
                                val cur = _state.value.currentTrack ?: return@launch
                                val q = _queue.value
                                val idx = q.indexOfFirst { it.id == cur.id }
                                val rem = if (idx >= 0) q.size - 1 - idx else q.size
                                if (rem < 5 && !isResolvingRadio) {
                                    checkAndPrefetchQueue()
                                }
                            }
                        } else {
                            android.util.Log.w("QueueRecoEngine", "top-up exhausted retries")
                            _topUpRetryExhausted.value = true
                        }
                    }
                }
            }
        }
    }

    private var isLoudnessNormEnabled: Boolean = false
    private var isCrossfadeEnabled: Boolean = false
    private var crossfadeSeconds: Int = 0
    private var loudnessEnhancer: android.media.audiofx.LoudnessEnhancer? = null
    private var crossfadeJob: kotlinx.coroutines.Job? = null

    /**
     * Applies a gentle volume ramp from 0f -> 1f when transitioning between tracks.
     * Note: ExoPlayer does not natively support true dual-decoder track overlap crossfade;
     * this ramps the incoming track volume over [durationSeconds] as a smooth transition approximation.
     */
    private fun serializeTrack(track: Track): String {
        val obj = JSONObject()
        obj.put("id", track.id)
        obj.put("title", track.title)
        obj.put("artist", track.artist)
        if (track.album != null) obj.put("album", track.album)
        if (track.artworkUrl != null) obj.put("artworkUrl", track.artworkUrl)
        if (track.animatedArtworkUrl != null) obj.put("animatedArtworkUrl", track.animatedArtworkUrl)
        obj.put("durationMs", track.durationMs)
        obj.put("provider", track.provider.name)
        if (track.youtubeVideoId != null) obj.put("youtubeVideoId", track.youtubeVideoId)
        if (track.year != null) obj.put("year", track.year)
        return obj.toString()
    }

    private fun deserializeTrack(jsonStr: String): Track? {
        return try {
            val obj = JSONObject(jsonStr)
            Track(
                id = obj.getString("id"),
                title = obj.getString("title"),
                artist = obj.getString("artist"),
                album = if (obj.has("album") && !obj.isNull("album")) obj.getString("album") else null,
                artworkUrl = if (obj.has("artworkUrl") && !obj.isNull("artworkUrl")) obj.getString("artworkUrl") else null,
                animatedArtworkUrl = if (obj.has("animatedArtworkUrl") && !obj.isNull("animatedArtworkUrl")) obj.getString("animatedArtworkUrl") else null,
                durationMs = if (obj.has("durationMs")) obj.optLong("durationMs", 0L) else 0L,
                provider = try {
                    ProviderId.valueOf(obj.optString("provider", ProviderId.JIOSAAVN.name))
                } catch (_: Exception) {
                    ProviderId.JIOSAAVN
                },
                youtubeVideoId = if (obj.has("youtubeVideoId") && !obj.isNull("youtubeVideoId")) obj.getString("youtubeVideoId") else null,
                year = if (obj.has("year") && !obj.isNull("year")) obj.getInt("year") else null
            )
        } catch (_: Exception) {
            null
        }
    }

    private var persistJob: Job? = null
    @Volatile
    private var lastPeriodicPersistMs: Long = 0L

    private fun serializeQueue(queue: List<Track>): String {
        if (queue.size > MAX_QUEUE_SIZE) {
            android.util.Log.d("PlayerController", "serializeQueue capped ${queue.size}->$MAX_QUEUE_SIZE")
        }
        val capped = queue.take(MAX_QUEUE_SIZE)
        val arr = JSONArray()
        for (track in capped) {
            val obj = JSONObject()
            obj.put("id", track.id)
            obj.put("title", track.title)
            obj.put("artist", track.artist)
            if (track.album != null) obj.put("album", track.album)
            if (track.artworkUrl != null) obj.put("artworkUrl", track.artworkUrl)
            if (track.animatedArtworkUrl != null) obj.put("animatedArtworkUrl", track.animatedArtworkUrl)
            obj.put("durationMs", track.durationMs)
            obj.put("provider", track.provider.name)
            if (track.youtubeVideoId != null) obj.put("youtubeVideoId", track.youtubeVideoId)
            if (track.year != null) obj.put("year", track.year)
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun deserializeQueue(jsonStr: String): List<Track> {
        return try {
            val arr = JSONArray(jsonStr)
            if (arr.length() > QueuePersistenceHelper.MAX_LEGACY_QUEUE_THRESHOLD) {
                android.util.Log.w("PlayerController", "Rejecting oversized legacy queue: ${arr.length()} items")
                return emptyList()
            }
            val limit = minOf(arr.length(), MAX_QUEUE_SIZE)
            val list = mutableListOf<Track>()
            for (i in 0 until limit) {
                deserializeTrack(arr.getJSONObject(i).toString())?.let { list.add(it) }
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun schedulePersist(delayMs: Long = 500L) {
        persistJob?.cancel()
        persistJob = scope.launch {
            delay(delayMs)
            persistPlaybackStateNow()
        }
    }

    private fun persistPlaybackState() {
        persistJob?.cancel()
        persistJob = null
        persistPlaybackStateNow()
    }

    private fun persistPlaybackStateNow() {
        val track = _state.value.currentTrack
        val queue = _queue.value
        val tiered = _tieredQueue.value
        val pos = if (exoPlayer.currentMediaItem != null) {
            exoPlayer.currentPosition.coerceAtLeast(0L)
        } else {
            _state.value.positionMs.coerceAtLeast(0L)
        }
        scope.launch(Dispatchers.IO) {
            try {
                val trackJson = track?.let { serializeTrack(it) }
                val queueJson = if (queue.isNotEmpty()) serializeQueue(queue) else null
                val tieredJson = if (tiered.toFlatList().isNotEmpty()) {
                    TieredQueueSnapshot.encode(tiered.toSnapshot())
                } else {
                    null
                }
                settingsDataStore.savePlaybackState(trackJson, queueJson, pos, tieredJson)
            } catch (e: Exception) {
                android.util.Log.w("PlayerController", "Failed to persist playback state", e)
            }
        }
    }

    private suspend fun restorePlaybackState() {
        try {
            val tieredJson = settingsDataStore.lastTieredQueueJson.firstOrNull()
            val (trackJson, queueJson, pos) = settingsDataStore.getLastPlaybackState()
            val restoredPos = (pos ?: 0L).coerceAtLeast(0L)

            if (!tieredJson.isNullOrBlank()) {
                when (val result = QueuePersistenceHelper.validateAndRestoreTieredSnapshot(tieredJson)) {
                    is TieredRestoreResult.Valid -> {
                        if (_state.value.currentTrack == null) {
                            _tieredQueue.value = result.tieredQueue
                            syncFlatQueueFromTiered()
                            _playingFrom.value = result.tieredQueue.context.origin
                            _state.value = _state.value.copy(
                                currentTrack = result.currentTrack,
                                isPlaying = false,
                                positionMs = restoredPos,
                                durationMs = result.currentTrack.durationMs,
                                queue = _queue.value
                            )
                            android.util.Log.d(
                                "PlayerController",
                                "restore tiered=ok track=${result.currentTrack.id} tier=${result.tieredQueue.currentTier.name} index=${result.tieredQueue.currentIndex} age=${result.ageDays}"
                            )
                        }
                        return
                    }
                    is TieredRestoreResult.Invalid -> {
                        android.util.Log.d(
                            "PlayerController",
                            "restore tiered=fail reason=${result.reason} track=none tier=${result.tier} index=${result.index} age=${result.ageDays}"
                        )
                    }
                }
            } else {
                android.util.Log.d(
                    "PlayerController",
                    "restore tiered=fail reason=missing track=none tier=NONE index=-1 age=-1"
                )
            }

            // Legacy flat-queue fallback
            if (!trackJson.isNullOrBlank()) {
                val restoredTrack = deserializeTrack(trackJson)
                val restoredQueue = if (!queueJson.isNullOrBlank()) deserializeQueue(queueJson) else emptyList()
                if (restoredTrack != null && _state.value.currentTrack == null) {
                    val effectiveQueue = if (restoredQueue.isNotEmpty()) restoredQueue else listOf(restoredTrack)
                    val idx = effectiveQueue.indexOfFirst { it.id == restoredTrack.id }.coerceAtLeast(0)
                    _tieredQueue.value = TieredQueue(
                        context = QueueTier.Context(effectiveQueue, "Restored"),
                        currentTier = TieredQueue.Tier.CONTEXT,
                        currentIndex = idx
                    )
                    syncFlatQueueFromTiered()
                    _state.value = _state.value.copy(
                        currentTrack = restoredTrack,
                        isPlaying = false,
                        positionMs = restoredPos,
                        durationMs = restoredTrack.durationMs,
                        queue = _queue.value
                    )
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("PlayerController", "Failed to restore playback state", e)
        }
    }

    private fun applyCrossfadeRamp(durationSeconds: Int) {
        if (durationSeconds <= 0) {
            exoPlayer.volume = 1.0f
            return
        }
        crossfadeJob?.cancel()
        crossfadeJob = scope.launch {
            val steps = 20
            val stepDelayMs = (durationSeconds * 1000L) / steps
            exoPlayer.volume = 0f
            for (i in 1..steps) {
                kotlinx.coroutines.delay(stepDelayMs)
                exoPlayer.volume = i.toFloat() / steps.toFloat()
            }
            exoPlayer.volume = 1.0f
        }
    }

    private fun releaseLoudnessEnhancer() {
        try {
            loudnessEnhancer?.setEnabled(false)
            loudnessEnhancer?.release()
        } catch (e: Exception) {
            android.util.Log.w("PlayerController", "Failed to release LoudnessEnhancer", e)
        } finally {
            loudnessEnhancer = null
        }
    }

    private fun applyLoudnessEnhancer(enabled: Boolean) {
        try {
            val sessionId = exoPlayer.audioSessionId
            if (sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId > 0) {
                if (enabled) {
                    if (loudnessEnhancer == null) {
                        loudnessEnhancer = android.media.audiofx.LoudnessEnhancer(sessionId).apply {
                            setTargetGain(1000)
                            setEnabled(true)
                        }
                    } else {
                        loudnessEnhancer?.setEnabled(true)
                    }
                } else {
                    releaseLoudnessEnhancer()
                }
            } else {
                releaseLoudnessEnhancer()
            }
        } catch (e: Exception) {
            android.util.Log.w("PlayerController", "LoudnessEnhancer not supported or failed to attach", e)
            releaseLoudnessEnhancer()
        }
    }

    init {
        scope.launch {
            settingsDataStore.audioFocusBehaviorFlow.collect { behavior ->
                audioFocusBehavior = behavior.lowercase()
            }
        }

        scope.launch {
            settingsDataStore.skipSilenceFlow.collect { enabled ->
                exoPlayer.skipSilenceEnabled = enabled
            }
        }

        scope.launch {
            settingsDataStore.loudnessNormFlow.collect { enabled ->
                isLoudnessNormEnabled = enabled
                applyLoudnessEnhancer(enabled)
            }
        }

        scope.launch {
            settingsDataStore.crossfadeFlow.collect { enabled ->
                isCrossfadeEnabled = enabled
            }
        }

        scope.launch {
            settingsDataStore.crossfadeSecondsFlow.collect { sec ->
                crossfadeSeconds = sec
            }
        }

        scope.launch {
            restorePlaybackState()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                audioManager?.registerAudioDeviceCallback(object : AudioDeviceCallback() {
                    override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                        _audioRoute.value = detectAudioRoute()
                    }
                    override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                        if (preferredAudioDevice != null && removedDevices != null) {
                            if (removedDevices.any { it.id == preferredAudioDevice?.id }) {
                                preferredAudioDevice = null
                                exoPlayer.setPreferredAudioDevice(null)
                            }
                        }
                        _audioRoute.value = detectAudioRoute()
                    }
                }, null)
            } catch (_: Exception) {
                // Ignore fallback
            }
        }


        scope.launch {
            while (true) {
                if (exoPlayer.isPlaying) {
                    val pos = exoPlayer.currentPosition
                    val dur = exoPlayer.duration.coerceAtLeast(0L)
                    _state.value = _state.value.copy(
                        positionMs = pos,
                        durationMs = dur
                    )
                    val activeTrack = _state.value.currentTrack
                    if (activeTrack != null && dur > 0L) {
                        val progress = pos.toFloat() / dur.toFloat()
                        if (progress >= 0.20f && !hasTriggeredVideoIdResolve) {
                            hasTriggeredVideoIdResolve = true
                            if (activeTrack.provider == ProviderId.JIOSAAVN || activeTrack.youtubeVideoId.isNullOrBlank()) {
                                val pct = (progress * 100f).toInt().coerceIn(20, 30)
                                scope.launch {
                                    val tStart = SystemClock.elapsedRealtime()
                                    val resolved = trackMatcher.resolveVideoId(activeTrack)
                                    val elapsed = SystemClock.elapsedRealtime() - tStart
                                    if (!resolved.isNullOrBlank()) {
                                        resolvedVideoIds[activeTrack.id] = resolved
                                        android.util.Log.d(
                                            "TrackMatcher",
                                            "resolved videoId=$resolved in ${elapsed}ms at pos=${pct}%"
                                        )
                                    }
                                }
                            }
                        }
                        if (progress >= 0.80f && !hasTriggered80PercentPrefetch) {
                            hasTriggered80PercentPrefetch = true
                            prefetchLookaheadAudio()
                        }
                    }
                    val nowElapsed = SystemClock.elapsedRealtime()
                    if (nowElapsed - lastPeriodicPersistMs >= 30_000L) {
                        lastPeriodicPersistMs = nowElapsed
                        persistPlaybackState()
                    }
                }
                kotlinx.coroutines.delay(250)
            }
        }
        exoPlayer.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (audioSessionId != C.AUDIO_SESSION_ID_UNSET && audioSessionId > 0 && isLoudnessNormEnabled) {
                    applyLoudnessEnhancer(true)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    requestAudioFocus()
                    if (isLoudnessNormEnabled) {
                        applyLoudnessEnhancer(true)
                    }
                } else {
                    if (!pausedByTransientFocusLoss) {
                        abandonAudioFocus()
                    }
                    releaseLoudnessEnhancer()
                    persistPlaybackState()
                }
                _state.value = _state.value.copy(isPlaying = isPlaying)
                notifyPlaybackChanged(_state.value.currentTrack, isPlaying)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                releaseLoudnessEnhancer()
                if (isLoudnessNormEnabled) {
                    applyLoudnessEnhancer(true)
                }
                if (isCrossfadeEnabled) {
                    val durationSec = if (crossfadeSeconds > 0) crossfadeSeconds else 3
                    applyCrossfadeRamp(durationSec)
                }
                val nextTrackId = mediaItem?.mediaId
                if (!nextTrackId.isNullOrBlank()) {
                    val matchedTrack = _queue.value.find { it.id == nextTrackId }
                    if (matchedTrack != null && _state.value.currentTrack?.id != matchedTrack.id) {
                        val prevHistoryId = currentHistoryId
                        if (prevHistoryId != null) {
                            scope.launch(Dispatchers.IO) {
                                try { libraryDao.updateCompletion(prevHistoryId, 100) } catch (_: Exception) {}
                            }
                        }
                        val newHistoryId = UUID.randomUUID().toString()
                        currentHistoryId = newHistoryId
                        currentTrackStartTime = System.currentTimeMillis()
                        hasTriggered80PercentPrefetch = false
                        hasTriggeredVideoIdResolve = false
                        midPlayRecoveryAttempted = false
                        hasTriggeredInitialQueuePrefetch = false

                        syncTieredPosition(matchedTrack)
                        _state.value = _state.value.copy(
                            currentTrack = matchedTrack,
                            isPlaying = true,
                            positionMs = 0L,
                            durationMs = matchedTrack.durationMs
                        )
                        notifyPlaybackChanged(matchedTrack, true)
                        persistPlaybackState()

                        scope.launch(Dispatchers.IO) {
                            try {
                                recordPlayForCaching(matchedTrack, _playingFrom.value, incrementCount = true)
                                libraryDao.insertHistory(
                                    PlaybackHistoryEntity(
                                        id = newHistoryId,
                                        provider = matchedTrack.provider.name,
                                        providerTrackId = matchedTrack.id,
                                        title = matchedTrack.title,
                                        artist = matchedTrack.artist,
                                        album = matchedTrack.album,
                                        artworkUrl = matchedTrack.artworkUrl,
                                        durationMs = matchedTrack.durationMs,
                                        playedAt = System.currentTimeMillis(),
                                        language = matchedTrack.language
                                    )
                                )
                            } catch (_: Exception) {}
                        }
                    }
                }
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                    checkAndPrefetchQueue()
                    prefetchLookaheadAudio()
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                _isBuffering.value = (playbackState == Player.STATE_BUFFERING)
                if (playbackState == Player.STATE_READY) {
                    val tappedId = pendingPlayTrackId
                    if (tappedId != null) {
                        val elapsed = SystemClock.elapsedRealtime() - pendingPlayStartMs
                        android.util.Log.d("PlayerController", "tap-to-play firstFrame track=$tappedId elapsed=${elapsed}ms")
                        pendingPlayTrackId = null
                    }
                    if (!hasTriggeredInitialQueuePrefetch) {
                        hasTriggeredInitialQueuePrefetch = true
                        checkAndPrefetchQueue()
                        prefetchLookaheadAudio()
                    }
                }
                if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) {
                    releaseLoudnessEnhancer()
                }
                if (playbackState == Player.STATE_ENDED) {
                    val track = _state.value.currentTrack
                    val streamUrl = activeStreamUrl
                    val histId = currentHistoryId
                    if (histId != null) {
                        scope.launch(Dispatchers.IO) {
                            try {
                                libraryDao.updateCompletion(histId, 100)
                            } catch (_: Exception) {}
                        }
                    }
                    if (sleepWhenTrackEnds) {
                        sleepWhenTrackEnds = false
                        _sleepTimerMinutes.value = null
                        exoPlayer.pause()
                    } else if (_state.value.repeatMode == PlaybackRepeatMode.ONE) {
                        seekTo(0L)
                        exoPlayer.play()
                    } else if (_state.value.repeatMode == PlaybackRepeatMode.ALL) {
                        skipToNext()
                    } else {
                        val q = _queue.value
                        val current = _state.value.currentTrack
                        val currentIndex = if (current != null) q.indexOfFirst { it.id == current.id } else -1
                        if (currentIndex in 0 until q.size - 1 || exoPlayer.hasNextMediaItem()) {
                            skipToNext()
                        } else {
                            exoPlayer.pause()
                            seekTo(0L)
                        }
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                android.util.Log.e("PlayerController", "ExoPlayer error [${error.errorCodeName}]: ${error.message}", error)
                val failedTrack = _state.value.currentTrack
                val resumePositionMs = exoPlayer.currentPosition.coerceAtLeast(_state.value.positionMs)
                if (failedTrack != null && !midPlayRecoveryAttempted) {
                    midPlayRecoveryAttempted = true
                    scope.launch {
                        val quality = runCatching { settingsDataStore.streamingQualityFlow.firstOrNull() }.getOrNull() ?: "Auto"
                        val cachedVid = resolvedVideoIds[failedTrack.id]
                            ?: failedTrack.youtubeVideoId?.takeIf { it.isNotBlank() }
                            ?: withTimeoutOrNull(3000L) { trackMatcher.resolveVideoId(failedTrack) }
                                ?.also { resolvedVideoIds[failedTrack.id] = it }

                        val recoveredUrl = if (!cachedVid.isNullOrBlank()) {
                            streamUrlResolver.resolveYoutubeStreamByVideoId(cachedVid, failedTrack, quality)
                        } else {
                            null
                        } ?: streamUrlResolver.resolveLastResortJamendo(failedTrack)

                        if (!recoveredUrl.isNullOrBlank()) {
                            activeStreamUrl = recoveredUrl
                            val mediaItem = buildMediaItem(failedTrack, recoveredUrl)
                            exoPlayer.setMediaItem(mediaItem)
                            exoPlayer.prepare()
                            if (resumePositionMs > 0L) {
                                exoPlayer.seekTo(resumePositionMs)
                            }
                            exoPlayer.playWhenReady = true
                            _playbackError.value = null
                            return@launch
                        }

                        _playbackError.value = "Playback failed. Check your connection and retry."
                        if (error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                        ) {
                            kotlinx.coroutines.delay(2000)
                            exoPlayer.prepare()
                            exoPlayer.play()
                        }
                    }
                    return
                }

                _playbackError.value = "Playback failed. Check your connection and retry."
                if (error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                ) {
                    scope.launch {
                        kotlinx.coroutines.delay(2000)
                        exoPlayer.prepare()
                        exoPlayer.play()
                    }
                }
            }
        })
    }

    fun playTrack(track: Track, preserveTieredQueue: Boolean = false, initialPositionMs: Long = 0L) {
        // Record fast skip / completion on previous track
        val prevHistoryId = currentHistoryId
        val prevPos = exoPlayer.currentPosition
        val prevDuration = exoPlayer.duration
        if (prevHistoryId != null) {
            val durationPlayed = System.currentTimeMillis() - currentTrackStartTime
            val skippedFast = durationPlayed < 10_000L && prevPos < 10_000L
            val completion = if (prevDuration > 0) ((prevPos * 100) / prevDuration).toInt().coerceIn(0, 100) else 0
            scope.launch(Dispatchers.IO) {
                try {
                    if (skippedFast) {
                        libraryDao.markSkippedFast(prevHistoryId)
                    }
                    if (completion > 0) {
                        libraryDao.updateCompletion(prevHistoryId, completion)
                    }
                } catch (_: Exception) {}
            }
        }

        if (!preserveTieredQueue) {
            topUpRetryAttempt = 0
            _topUpRetryExhausted.value = false
            topUpRetryJob?.cancel()
            _tieredQueue.value = QueueMutationHelper.clearOnSeed(track, _playingFrom.value)
            syncFlatQueueFromTiered()
            schedulePersist()
        } else if (_queue.value.none { it.id == track.id }) {
            _queue.value = _queue.value + track
        }
        shuffleStrategy.recordPlayed(track)
        originalVolume = 1.0f
        if (exoPlayer.volume < 1.0f) {
            exoPlayer.volume = 1.0f
        }
        // Immediate optimistic UI update so MiniPlayer shows instantly on tap
        pendingPlayStartMs = SystemClock.elapsedRealtime()
        pendingPlayTrackId = track.id
        hasTriggeredVideoIdResolve = false
        hasTriggeredInitialQueuePrefetch = false
        midPlayRecoveryAttempted = false
        _state.value = _state.value.copy(
            currentTrack = track,
            isPlaying = true,
            positionMs = initialPositionMs.coerceAtLeast(0L),
            durationMs = track.durationMs,
            queue = _queue.value
        )

        scope.launch {
            val playSource = _playingFrom.value
            val streamUrl = streamUrlResolver.resolve(track)

            if (!streamUrl.isNullOrBlank()) {
                withContext(Dispatchers.IO) {
                    recordPlayForCaching(track, playSource, incrementCount = initialPositionMs == 0L)
                }
                activeStreamUrl = streamUrl
                hasTriggered80PercentPrefetch = false
                val mediaItem = buildMediaItem(track, streamUrl)

                exoPlayer.setMediaItem(mediaItem)
                exoPlayer.prepare()
                if (initialPositionMs > 0L) {
                    exoPlayer.seekTo(initialPositionMs)
                }
                exoPlayer.playWhenReady = true
                ensurePlaybackServiceStarted()
                _state.value = _state.value.copy(
                    currentTrack = track,
                    isPlaying = true,
                    positionMs = initialPositionMs.coerceAtLeast(0L),
                    durationMs = track.durationMs
                )
                notifyPlaybackChanged(track, true)
                persistPlaybackState()

                val newHistoryId = UUID.randomUUID().toString()
                currentHistoryId = newHistoryId
                currentTrackStartTime = System.currentTimeMillis()

                scope.launch(Dispatchers.IO) {
                    try {
                        libraryDao.insertHistory(
                            PlaybackHistoryEntity(
                                id = newHistoryId,
                                provider = track.provider.name,
                                providerTrackId = track.id,
                                title = track.title,
                                artist = track.artist,
                                album = track.album,
                                artworkUrl = track.artworkUrl,
                                durationMs = track.durationMs,
                                playedAt = System.currentTimeMillis(),
                                language = track.language
                            )
                        )
                    } catch (_: Exception) {
                        // Ignore history failure
                    }
                }
            } else {
                pendingPlayTrackId = null
                // Playback source resolution failed: update isPlaying back to false
                _state.value = _state.value.copy(isPlaying = false)
                _playbackError.value = "Playback failed. Check your connection and retry."
            }
        }
    }

    private suspend fun recordPlayForCaching(track: Track, source: String, incrementCount: Boolean) {
        try {
            songDao.insertIgnore(
                SongEntity(
                    id = track.id,
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    artworkUrl = track.artworkUrl,
                    durationMs = track.durationMs,
                    provider = track.provider.name,
                    playCount = 0,
                    youtubeVideoId = track.youtubeVideoId,
                    language = track.language
                )
            )
            if (incrementCount) {
                songDao.incrementPlayCount(track.id)
            }
            val updatedCount = songDao.getPlayCount(track.id) ?: 0
            cachePolicyRegistry.setPlayCount(track.id, updatedCount)
            if (source.equals("Search", ignoreCase = true)) {
                cachePolicyRegistry.markForceCache(track.id)
            }
        } catch (_: Exception) {
        }
    }

    fun playTrack(track: Track, streamUrl: String) {
        // Immediate optimistic UI update
        _state.value = _state.value.copy(
            currentTrack = track,
            isPlaying = true,
            positionMs = 0L,
            durationMs = track.durationMs
        )
        activeStreamUrl = streamUrl
        scope.launch {
            val localPath = withContext(Dispatchers.IO) {
                downloadManager.getDownloadedPath(track.id)
                    ?: audioCacheManager.getCachedPath(track.id)
            }

            val mediaUri = if (localPath != null) {
                if (localPath.startsWith("http://") || localPath.startsWith("https://")) {
                    Uri.parse(localPath)
                } else {
                    Uri.fromFile(File(localPath))
                }
            } else {
                Uri.parse(streamUrl)
            }

            val mediaMetadata = MediaMetadata.Builder()
                .setTitle(track.title)
                .setArtist(track.artist)
                .setAlbumTitle(track.album)
                .apply {
                    if (!track.artworkUrl.isNullOrBlank()) {
                        setArtworkUri(Uri.parse(track.artworkUrl))
                    }
                }
                .build()

            val mediaItem = MediaItem.Builder()
                .setMediaId(track.id)
                .setUri(mediaUri)
                .setCustomCacheKey(track.id)
                .setMediaMetadata(mediaMetadata)
                .build()

            exoPlayer.setMediaItem(mediaItem)
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
            ensurePlaybackServiceStarted()
            _state.value = _state.value.copy(
                currentTrack = track,
                isPlaying = true,
                positionMs = 0L,
                durationMs = track.durationMs
            )
            notifyPlaybackChanged(track, true)
            persistPlaybackState()

            scope.launch(Dispatchers.IO) {
                try {
                    libraryDao.insertHistory(
                        PlaybackHistoryEntity(
                            id = UUID.randomUUID().toString(),
                            provider = track.provider.name,
                            providerTrackId = track.id,
                            title = track.title,
                            artist = track.artist,
                            album = track.album,
                            artworkUrl = track.artworkUrl,
                            durationMs = track.durationMs,
                            playedAt = System.currentTimeMillis(),
                            language = track.language
                        )
                    )
                } catch (_: Exception) {
                    // Ignore history failure
                }
            }
        }
    }

    private var originalVolume: Float = 1.0f

    fun setVoiceDucking(active: Boolean) {
        if (active) {
            if (exoPlayer.volume > 0.2f) {
                originalVolume = exoPlayer.volume
            }
            exoPlayer.volume = 0.2f
        } else {
            exoPlayer.volume = originalVolume.coerceAtLeast(0.5f)
        }
    }

    fun setMuted(muted: Boolean) {
        exoPlayer.volume = if (muted) 0f else 1f
    }

    fun togglePlayPause() {
        if (exoPlayer.isPlaying) {
            exoPlayer.pause()
        } else {
            if (exoPlayer.currentMediaItem == null && _state.value.currentTrack != null) {
                val track = _state.value.currentTrack!!
                val pos = _state.value.positionMs
                playTrack(track, preserveTieredQueue = true, initialPositionMs = pos)
            } else {
                exoPlayer.play()
            }
        }
        _state.value = _state.value.copy(isPlaying = exoPlayer.isPlaying)
        notifyPlaybackChanged(_state.value.currentTrack, exoPlayer.isPlaying)
    }

    fun setQueue(tracks: List<Track>) {
        _queue.value = tracks
        _state.value = _state.value.copy(queue = tracks)
        checkAndPrefetchQueue()
        prefetchLookaheadAudio()
    }

    fun addToQueue(track: Track) {
        val currentQueue = _queue.value.toMutableList()
        currentQueue.add(track)
        setQueue(currentQueue)
    }

    fun setPlayingFrom(source: String) {
        _playingFrom.value = source
    }

    fun setPlaybackSpeed(speed: Float) {
        exoPlayer.setPlaybackSpeed(speed)
    }

    fun setSleepTimer(minutes: Int?) {
        sleepTimerJob?.cancel()
        sleepWhenTrackEnds = false
        _sleepTimerMinutes.value = minutes
        if (minutes == -1) {
            sleepWhenTrackEnds = true
        } else if (minutes != null && minutes > 0) {
            sleepTimerJob = scope.launch {
                kotlinx.coroutines.delay(minutes * 60 * 1000L)
                exoPlayer.pause()
                _sleepTimerMinutes.value = null
            }
        }
    }

    fun playQueue(tracks: List<Track>, startIndex: Int = 0, source: String = "Unknown") {
        if (tracks.isEmpty()) return
        topUpRetryAttempt = 0
        _topUpRetryExhausted.value = false
        topUpRetryJob?.cancel()
        _playingFrom.value = source
        val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)
        _tieredQueue.value = TieredQueue(
            context = QueueTier.Context(tracks, source),
            user = QueueTier.User(emptyList()),
            autoplay = QueueTier.Autoplay(emptyList()),
            currentTier = TieredQueue.Tier.CONTEXT,
            currentIndex = safeIndex
        )
        syncFlatQueueFromTiered()
        schedulePersist()
        playTrack(tracks[safeIndex], preserveTieredQueue = true)
    }

    fun removeFromQueue(trackId: String) {
        val (updatedTq, found) = QueueMutationHelper.removeTrack(_tieredQueue.value, trackId)
        if (found) {
            _tieredQueue.value = updatedTq
            syncFlatQueueFromTiered()
            schedulePersist()
        } else {
            _queue.value = _queue.value.filter { it.id != trackId }
            _state.value = _state.value.copy(queue = _queue.value)
        }
    }

    fun toggleShuffle() {
        val newShuffle = !_state.value.isShuffleEnabled
        exoPlayer.shuffleModeEnabled = newShuffle
        _state.value = _state.value.copy(isShuffleEnabled = newShuffle)
    }

    fun toggleRepeat() {
        val nextMode = when (_state.value.repeatMode) {
            PlaybackRepeatMode.OFF -> PlaybackRepeatMode.ALL
            PlaybackRepeatMode.ALL -> PlaybackRepeatMode.ONE
            PlaybackRepeatMode.ONE -> PlaybackRepeatMode.OFF
        }
        exoPlayer.repeatMode = when (nextMode) {
            PlaybackRepeatMode.OFF -> Player.REPEAT_MODE_OFF
            PlaybackRepeatMode.ALL -> Player.REPEAT_MODE_ALL
            PlaybackRepeatMode.ONE -> Player.REPEAT_MODE_ONE
        }
        _state.value = _state.value.copy(
            repeatMode = nextMode,
            isRepeatEnabled = nextMode != PlaybackRepeatMode.OFF
        )
    }

    private val _likedIds = MutableStateFlow<Set<String>>(emptySet())
    val likedIds: StateFlow<Set<String>> = _likedIds.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            runCatching {
                libraryDao.getLikedSongs().collect { songs ->
                    _likedIds.value = songs.map { it.songId }.toSet()
                }
            }
        }
    }

    fun isLiked(trackId: String): Flow<Boolean> = libraryDao.isSongLiked(trackId)

    fun toggleLike(trackId: String) {
        if (trackId.isBlank()) return
        scope.launch(Dispatchers.IO) {
            val currentlyLiked = libraryDao.isSongLiked(trackId).first()
            if (currentlyLiked) {
                libraryDao.deleteLikedSong(trackId)
                _likedIds.value = _likedIds.value - trackId
            } else {
                val track = _state.value.currentTrack?.takeIf { it.id == trackId }
                    ?: _queue.value.find { it.id == trackId }
                val songEntity = if (track == null) songDao.getSongById(trackId) else null
                val title = track?.title ?: songEntity?.title ?: ""
                val artist = track?.artist ?: songEntity?.artist ?: ""
                val album = track?.album ?: songEntity?.album ?: ""
                val artworkUrl = track?.artworkUrl ?: songEntity?.artworkUrl
                val durationMs = track?.durationMs ?: songEntity?.durationMs ?: 0L
                val provider = track?.provider?.name ?: songEntity?.provider ?: ProviderId.JIOSAAVN.name
                libraryDao.insertLikedSong(
                    LikedSongEntity(
                        songId = trackId,
                        title = title,
                        artist = artist,
                        album = album,
                        artworkUrl = artworkUrl,
                        durationMs = durationMs,
                        provider = provider,
                        likedAt = System.currentTimeMillis(),
                        isDirty = true
                    )
                )
                _likedIds.value = _likedIds.value + trackId
                if (artist.isNotBlank()) {
                    sessionTasteVector = sessionTasteVector.like(artist)
                }
            }
        }
    }

    fun skipToNext() {
        val q = _queue.value
        val current = _state.value.currentTrack
        if (current != null && exoPlayer.currentPosition in 1L..14_999L) {
            sessionTasteVector = sessionTasteVector.penalize(current.artist)
        }
        if (exoPlayer.hasNextMediaItem()) {
            exoPlayer.seekToNextMediaItem()
            exoPlayer.play()
        } else if (q.isNotEmpty()) {
            val currentIndex = if (current != null) q.indexOfFirst { it.id == current.id } else -1
            val nextIndex = if (_state.value.isShuffleEnabled && q.size > 1) {
                shuffleStrategy.nextIndex(q, currentIndex)
            } else {
                if (currentIndex in 0 until q.size - 1) currentIndex + 1 else 0
            }
            val nextTrack = q[nextIndex]
            syncTieredPosition(nextTrack)
            playTrack(nextTrack, preserveTieredQueue = true)
        }
        checkAndPrefetchQueue()
        prefetchLookaheadAudio()
    }

    fun skipToPrevious() {
        if (exoPlayer.currentPosition > 3000L) {
            seekTo(0L)
            return
        }
        val q = _queue.value
        val current = _state.value.currentTrack
        if (q.isNotEmpty()) {
            val prevIndex = if (_state.value.isShuffleEnabled) {
                val prevId = shuffleStrategy.getPreviousTrackId()
                val foundIndex = if (prevId != null) q.indexOfFirst { it.id == prevId } else -1
                if (foundIndex != -1) foundIndex else {
                    val currentIndex = if (current != null) q.indexOfFirst { it.id == current.id } else -1
                    if (currentIndex > 0) currentIndex - 1 else q.size - 1
                }
            } else {
                val currentIndex = if (current != null) q.indexOfFirst { it.id == current.id } else -1
                if (currentIndex > 0) currentIndex - 1 else q.size - 1
            }
            val prevTrack = q[prevIndex]
            syncTieredPosition(prevTrack)
            playTrack(prevTrack, preserveTieredQueue = true)
        } else if (exoPlayer.hasPreviousMediaItem()) {
            exoPlayer.seekToPreviousMediaItem()
        }
    }

    private fun notifyPlaybackChanged(track: Track?, isPlaying: Boolean) {
        onPlaybackChanged?.invoke(
            track?.title ?: "Not Playing",
            track?.artist ?: "Open app to play",
            track?.artworkUrl,
            isPlaying
        )
    }

    private fun ensurePlaybackServiceStarted() {
        try {
            val intent = android.content.Intent(context, MuEPlaybackService::class.java)
            androidx.core.content.ContextCompat.startForegroundService(context, intent)
        } catch (e: Exception) {
            android.util.Log.w("PlayerController", "Failed to start playback foreground service", e)
        }
    }

    companion object {
        var onPlaybackChanged: ((title: String, artist: String, artworkUrl: String?, isPlaying: Boolean) -> Unit)? = null
    }

    fun seekTo(positionMs: Long) {
        exoPlayer.seekTo(positionMs)
        _state.value = _state.value.copy(positionMs = positionMs)
        schedulePersist()
    }

    fun applyListenTogetherSync(trackId: String, hostPositionMs: Long, isPlaying: Boolean) {
        scope.launch {
            val current = _state.value.currentTrack
            if (current == null || current.id != trackId) {
                val resolvedTrack = withContext(Dispatchers.IO) {
                    val searchMatches = jioSaavnProvider.queryTracks(trackId)
                    searchMatches.firstOrNull { it.id == trackId } ?: searchMatches.firstOrNull()
                } ?: Track(
                    id = trackId,
                    title = "Synced Track",
                    artist = "Listen Together",
                    album = "",
                    durationMs = 0L,
                    artworkUrl = null,
                    provider = com.mue.core.model.ProviderId.JIOSAAVN
                )
                playTrack(resolvedTrack)
                if (hostPositionMs > 0) {
                    exoPlayer.seekTo(hostPositionMs)
                    _state.value = _state.value.copy(positionMs = hostPositionMs)
                }
                if (isPlaying && !exoPlayer.isPlaying) {
                    exoPlayer.play()
                    _state.value = _state.value.copy(isPlaying = true)
                } else if (!isPlaying && exoPlayer.isPlaying) {
                    exoPlayer.pause()
                    _state.value = _state.value.copy(isPlaying = false)
                }
            } else {
                val currentPos = exoPlayer.currentPosition
                if (kotlin.math.abs(currentPos - hostPositionMs) > 150) {
                    exoPlayer.seekTo(hostPositionMs)
                    _state.value = _state.value.copy(positionMs = hostPositionMs)
                }
                if (isPlaying && !exoPlayer.isPlaying) {
                    exoPlayer.play()
                    _state.value = _state.value.copy(isPlaying = true)
                } else if (!isPlaying && exoPlayer.isPlaying) {
                    exoPlayer.pause()
                    _state.value = _state.value.copy(isPlaying = false)
                }
            }
        }
    }
}

internal sealed interface TieredRestoreResult {
    data class Valid(
        val tieredQueue: TieredQueue,
        val currentTrack: Track,
        val ageDays: Long
    ) : TieredRestoreResult

    data class Invalid(
        val reason: String,
        val tier: String = "NONE",
        val index: Int = -1,
        val ageDays: Long = -1L
    ) : TieredRestoreResult
}

internal object QueuePersistenceHelper {
    const val MAX_SNAPSHOT_AGE_MS = 7L * 24L * 60L * 60L * 1000L
    const val MAX_LEGACY_QUEUE_THRESHOLD = 200

    fun shouldAcceptLegacyQueueCount(count: Int): Boolean = count in 1..MAX_LEGACY_QUEUE_THRESHOLD

    fun validateAndRestoreTieredSnapshot(
        tieredJson: String?,
        nowMs: Long = System.currentTimeMillis()
    ): TieredRestoreResult {
        if (tieredJson.isNullOrBlank()) {
            return TieredRestoreResult.Invalid(reason = "missing")
        }
        val snapshot = TieredQueueSnapshot.decode(tieredJson)
            ?: return TieredRestoreResult.Invalid(reason = "corrupt_json")

        val parsedTier = TieredQueueSnapshot.parseTierOrNull(snapshot.currentTier)
            ?: return TieredRestoreResult.Invalid(
                reason = "invalid_tier",
                tier = snapshot.currentTier,
                index = snapshot.currentIndex
            )

        val ageMs = nowMs - snapshot.savedAt
        val ageDays = if (snapshot.savedAt > 0L && ageMs >= 0L) {
            ageMs / (24L * 60L * 60L * 1000L)
        } else {
            -1L
        }
        if (snapshot.savedAt <= 0L || ageMs < -3_600_000L || ageMs > MAX_SNAPSHOT_AGE_MS) {
            return TieredRestoreResult.Invalid(
                reason = "expired",
                tier = parsedTier.name,
                index = snapshot.currentIndex,
                ageDays = ageDays
            )
        }

        val cappedContext = snapshot.contextItems.take(MAX_QUEUE_SIZE)
        val cappedUser = snapshot.userItems.take(MAX_QUEUE_SIZE)
        val cappedAutoplay = snapshot.autoplayItems.take(MAX_QUEUE_SIZE)
        val (resolvedContext, resolvedAutoplay, resolvedTier) = if (cappedContext.isEmpty() && cappedAutoplay.isNotEmpty()) {
            Triple(
                cappedAutoplay,
                emptyList(),
                if (parsedTier == TieredQueue.Tier.AUTOPLAY) TieredQueue.Tier.CONTEXT else parsedTier
            )
        } else {
            Triple(cappedContext, cappedAutoplay, parsedTier)
        }
        val activeItems = when (resolvedTier) {
            TieredQueue.Tier.CONTEXT -> resolvedContext
            TieredQueue.Tier.USER -> cappedUser
            TieredQueue.Tier.AUTOPLAY -> resolvedAutoplay
        }

        if (activeItems.isEmpty() || snapshot.currentIndex !in activeItems.indices) {
            return TieredRestoreResult.Invalid(
                reason = "index_out_of_bounds",
                tier = resolvedTier.name,
                index = snapshot.currentIndex,
                ageDays = ageDays
            )
        }

        val restored = TieredQueue(
            context = QueueTier.Context(
                items = resolvedContext,
                origin = snapshot.source.ifBlank { "Restored" }
            ),
            user = QueueTier.User(items = cappedUser),
            autoplay = QueueTier.Autoplay(items = resolvedAutoplay),
            currentTier = resolvedTier,
            currentIndex = snapshot.currentIndex
        )
        return TieredRestoreResult.Valid(
            tieredQueue = restored,
            currentTrack = activeItems[snapshot.currentIndex],
            ageDays = ageDays.coerceAtLeast(0L)
        )
    }
}

/**
 * Pure [TieredQueue] mutation helpers shared between [PlayerController] and unit tests.
 */
internal object QueueMutationHelper {

    fun removeTrack(tq: TieredQueue, trackId: String): Pair<TieredQueue, Boolean> {
        val userIdx = tq.user.items.indexOfFirst { it.id == trackId }
        val contextIdx = tq.context.items.indexOfFirst { it.id == trackId }
        val autoIdx = tq.autoplay.items.indexOfFirst { it.id == trackId }
        if (userIdx < 0 && contextIdx < 0 && autoIdx < 0) return tq to false

        val newUser = if (userIdx >= 0) tq.user.items.filterNot { it.id == trackId } else tq.user.items
        val newContext = if (contextIdx >= 0) tq.context.items.filterNot { it.id == trackId } else tq.context.items
        val newAuto = if (autoIdx >= 0) tq.autoplay.items.filterNot { it.id == trackId } else tq.autoplay.items

        val removedIndexInCurrentTier = when (tq.currentTier) {
            TieredQueue.Tier.USER -> userIdx
            TieredQueue.Tier.CONTEXT -> contextIdx
            TieredQueue.Tier.AUTOPLAY -> autoIdx
        }
        val newIndex = if (removedIndexInCurrentTier in 0 until tq.currentIndex) {
            (tq.currentIndex - 1).coerceAtLeast(0)
        } else {
            tq.currentIndex
        }

        return tq.copy(
            context = tq.context.copy(items = newContext),
            user = tq.user.copy(items = newUser),
            autoplay = tq.autoplay.copy(items = newAuto),
            currentIndex = newIndex
        ) to true
    }

    fun jumpToAutoplay(tq: TieredQueue, index: Int): Pair<TieredQueue, Track>? {
        val track = tq.autoplay.items.getOrNull(index) ?: return null
        return tq.copy(
            currentTier = TieredQueue.Tier.AUTOPLAY,
            currentIndex = index
        ) to track
    }

    fun moveUserQueueItem(tq: TieredQueue, from: Int, to: Int): TieredQueue? {
        val items = tq.user.items
        if (from !in items.indices || to !in items.indices) return null
        if (from == to) return tq

        val mutable = items.toMutableList()
        val moved = mutable.removeAt(from)
        mutable.add(to, moved)

        val updatedIndex = if (tq.currentTier == TieredQueue.Tier.USER) {
            when {
                tq.currentIndex == from -> to
                from < tq.currentIndex && to >= tq.currentIndex -> tq.currentIndex - 1
                from > tq.currentIndex && to <= tq.currentIndex -> tq.currentIndex + 1
                else -> tq.currentIndex
            }
        } else {
            tq.currentIndex
        }

        return tq.copy(
            user = QueueTier.User(mutable),
            currentIndex = updatedIndex
        )
    }

    fun clearOnSeed(track: Track, origin: String): TieredQueue = TieredQueue(
        context = QueueTier.Context(items = listOf(track), origin = origin),
        user = QueueTier.User(emptyList()),
        autoplay = QueueTier.Autoplay(emptyList()),
        currentTier = TieredQueue.Tier.CONTEXT,
        currentIndex = 0
    )

    fun appendRadioTopUp(tq: TieredQueue, candidates: List<Track>): TieredQueue {
        if (candidates.isEmpty()) return tq
        val existing = tq.context.items + tq.user.items + tq.autoplay.items
        val existingIds = existing.map { it.id }.toMutableSet()
        val existingKeys = existing.map { com.mue.core.providers.TrackDeduplicator.dedupeKey(it) }.toMutableSet()
        val newTracks = candidates.filter { candidate ->
            val key = com.mue.core.providers.TrackDeduplicator.dedupeKey(candidate)
            existingIds.add(candidate.id) && existingKeys.add(key)
        }
        if (newTracks.isEmpty()) return tq
        return tq.copy(
            context = tq.context.copy(items = tq.context.items + newTracks)
        )
    }

    fun shouldTriggerTopUp(tq: TieredQueue, currentTrackId: String?): Boolean {
        val flat = tq.toFlatList()
        if (flat.isEmpty()) return false
        val idx = if (currentTrackId != null) flat.indexOfFirst { it.id == currentTrackId } else -1
        val remaining = if (idx >= 0) flat.size - 1 - idx else flat.size
        return remaining < 5
    }
}

internal enum class EndOfQueueAction {
    REPEAT_ONE,
    SKIP_TO_NEXT,
    PAUSE_AND_REWIND
}

internal object TopUpRetryHelper {
    const val MAX_TOPUP_RETRY = 3
    val TOPUP_BACKOFF_MS = longArrayOf(2_000L, 5_000L, 12_000L)

    fun nextRetryDelayMs(attempt: Int): Long? {
        return if (attempt in 0 until MAX_TOPUP_RETRY) TOPUP_BACKOFF_MS[attempt] else null
    }

    fun resolveEndOfQueueAction(
        repeatMode: PlaybackRepeatMode,
        queueSize: Int,
        currentIndex: Int,
        hasNextMediaItem: Boolean
    ): EndOfQueueAction = when {
        repeatMode == PlaybackRepeatMode.ONE -> EndOfQueueAction.REPEAT_ONE
        repeatMode == PlaybackRepeatMode.ALL -> EndOfQueueAction.SKIP_TO_NEXT
        currentIndex in 0 until queueSize - 1 || hasNextMediaItem -> EndOfQueueAction.SKIP_TO_NEXT
        else -> EndOfQueueAction.PAUSE_AND_REWIND
    }
}
