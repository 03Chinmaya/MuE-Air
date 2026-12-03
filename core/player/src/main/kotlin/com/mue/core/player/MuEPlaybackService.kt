package com.mue.core.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.mue.core.datastore.SettingsDataStore
import com.mue.core.player.notification.MuEMediaNotificationProvider
import com.mue.core.player.notification.NotificationCustomActions
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@OptIn(UnstableApi::class)
@AndroidEntryPoint
class MuEPlaybackService : MediaSessionService() {
    companion object {
        const val CHANNEL_ID = "mue_playback_channel"
        const val NOTIFICATION_ID = 1001
    }

    @Inject lateinit var playerController: PlayerController
    @Inject lateinit var settingsDataStore: SettingsDataStore
    private var mediaSession: MediaSession? = null
    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var isAvrcpEnabled: Boolean = true

    private var lastHeadsetHookClickTime = 0L
    private var headsetHookClickCount = 0
    private val headsetHookHandler = Handler(Looper.getMainLooper())
    private val headsetHookRunnable = Runnable {
        when (headsetHookClickCount) {
            1 -> playerController.togglePlayPause()
            2 -> playerController.skipToNext()
            3 -> playerController.skipToPrevious()
            else -> playerController.togglePlayPause()
        }
        headsetHookClickCount = 0
    }

    override fun onCreate() {
        super.onCreate()
        serviceScope.launch {
            settingsDataStore.avrcpEnabledFlow.collect { enabled ->
                isAvrcpEnabled = enabled
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "MuE-Air Playback",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Media playback controls and currently playing song"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            notificationManager?.createNotificationChannel(channel)
        }

        val notificationProvider = MuEMediaNotificationProvider(
            context = this,
            channelId = CHANNEL_ID,
            notificationId = NOTIFICATION_ID
        )
        setMediaNotificationProvider(notificationProvider)

        val callback = object : MediaSession.Callback {
            override fun onConnect(
                session: MediaSession,
                controller: MediaSession.ControllerInfo
            ): MediaSession.ConnectionResult {
                if (!isAvrcpEnabled && controller.packageName.contains("bluetooth", ignoreCase = true)) {
                    return MediaSession.ConnectionResult.reject()
                }
                val connectionResult = super.onConnect(session, controller)
                val availablePlayerCommands = connectionResult.availablePlayerCommands.buildUpon()
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .add(Player.COMMAND_PLAY_PAUSE)
                    .add(Player.COMMAND_SET_SHUFFLE_MODE)
                    .add(Player.COMMAND_SET_REPEAT_MODE)
                    .build()

                val sessionCommands = connectionResult.availableSessionCommands.buildUpon()
                    .add(SessionCommand(NotificationCustomActions.ACTION_TOGGLE_SHUFFLE, Bundle.EMPTY))
                    .add(SessionCommand(NotificationCustomActions.ACTION_CYCLE_REPEAT, Bundle.EMPTY))
                    .add(SessionCommand(NotificationCustomActions.ACTION_TOGGLE_LIKE, Bundle.EMPTY))
                    .build()

                session.setCustomLayout(buildCurrentCustomLayout())

                return MediaSession.ConnectionResult.accept(
                    sessionCommands,
                    availablePlayerCommands
                )
            }

            override fun onCustomCommand(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand,
                args: Bundle
            ): ListenableFuture<SessionResult> {
                when (NotificationCustomActions.actionForId(customCommand.customAction)) {
                    NotificationCustomActions.ACTION_TOGGLE_SHUFFLE -> {
                        playerController.toggleShuffle()
                        refreshCustomLayoutAndNotification(session)
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    NotificationCustomActions.ACTION_CYCLE_REPEAT -> {
                        playerController.toggleRepeat()
                        refreshCustomLayoutAndNotification(session)
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    NotificationCustomActions.ACTION_TOGGLE_LIKE -> {
                        val currentId = playerController.state.value.currentTrack?.id
                            ?: playerController.exoPlayer.currentMediaItem?.mediaId
                        if (!currentId.isNullOrBlank()) {
                            playerController.toggleLike(currentId)
                        }
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                }
                return super.onCustomCommand(session, controller, customCommand, args)
            }

            override fun onPlayerCommandRequest(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                playerCommand: Int
            ): Int {
                when (playerCommand) {
                    Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> {
                        playerController.skipToNext()
                        return SessionResult.RESULT_SUCCESS
                    }
                    Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> {
                        playerController.skipToPrevious()
                        return SessionResult.RESULT_SUCCESS
                    }
                    Player.COMMAND_SET_SHUFFLE_MODE -> {
                        playerController.toggleShuffle()
                        return SessionResult.RESULT_SUCCESS
                    }
                    Player.COMMAND_SET_REPEAT_MODE -> {
                        playerController.toggleRepeat()
                        return SessionResult.RESULT_SUCCESS
                    }
                }
                return super.onPlayerCommandRequest(session, controller, playerCommand)
            }

            override fun onMediaButtonEvent(
                session: MediaSession,
                controllerInfo: MediaSession.ControllerInfo,
                intent: Intent
            ): Boolean {
                @Suppress("DEPRECATION")
                val keyEvent = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
                if (keyEvent != null && keyEvent.action == KeyEvent.ACTION_DOWN) {
                    when (keyEvent.keyCode) {
                        KeyEvent.KEYCODE_MEDIA_PLAY -> {
                            playerController.exoPlayer.play()
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                            playerController.exoPlayer.pause()
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> {
                            val now = System.currentTimeMillis()
                            if (now - lastHeadsetHookClickTime < 350L) {
                                headsetHookClickCount++
                                headsetHookHandler.removeCallbacks(headsetHookRunnable)
                                headsetHookHandler.postDelayed(headsetHookRunnable, 350L)
                            } else {
                                headsetHookClickCount = 1
                                headsetHookHandler.removeCallbacks(headsetHookRunnable)
                                headsetHookHandler.postDelayed(headsetHookRunnable, 350L)
                            }
                            lastHeadsetHookClickTime = now
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                            headsetHookHandler.removeCallbacks(headsetHookRunnable)
                            playerController.skipToNext()
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                            headsetHookHandler.removeCallbacks(headsetHookRunnable)
                            playerController.skipToPrevious()
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_STOP -> {
                            headsetHookHandler.removeCallbacks(headsetHookRunnable)
                            playerController.exoPlayer.stop()
                            return true
                        }
                    }
                }
                return super.onMediaButtonEvent(session, controllerInfo, intent)
            }
        }

        val sessionActivityIntent = packageManager.getLaunchIntentForPackage(packageName)
        val pendingIntent = if (sessionActivityIntent != null) {
            PendingIntent.getActivity(
                this, 0, sessionActivityIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        } else null

        val forwardingPlayer = MuEForwardingPlayer(playerController.exoPlayer, playerController)
        val sessionBuilder = MediaSession.Builder(this, forwardingPlayer)
            .setCallback(callback)
        if (pendingIntent != null) {
            sessionBuilder.setSessionActivity(pendingIntent)
        }
        val session = sessionBuilder.build()
        mediaSession = session
        addSession(session)

        playerController.exoPlayer.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                onUpdateNotification(session, isPlaying)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY && playerController.exoPlayer.isPlaying) {
                    onUpdateNotification(session, true)
                }
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                refreshCustomLayoutAndNotification(session)
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                refreshCustomLayoutAndNotification(session)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                refreshCustomLayoutAndNotification(session)
            }
        })

        serviceScope.launch {
            combine(
                playerController.likedIds,
                playerController.state.map { it.currentTrack?.id }.distinctUntilChanged()
            ) { liked, trackId ->
                !trackId.isNullOrBlank() && trackId in liked
            }.distinctUntilChanged().collect {
                refreshCustomLayoutAndNotification(session)
            }
        }
    }

    private fun buildCurrentCustomLayout() = NotificationCustomActions.buildCustomLayout(
        shuffleEnabled = playerController.exoPlayer.shuffleModeEnabled,
        repeatMode = playerController.exoPlayer.repeatMode,
        isLiked = (playerController.state.value.currentTrack?.id
            ?: playerController.exoPlayer.currentMediaItem?.mediaId)
            ?.let { it in playerController.likedIds.value } == true
    )

    private fun refreshCustomLayoutAndNotification(session: MediaSession) {
        session.setCustomLayout(buildCurrentCustomLayout())
        onUpdateNotification(session, playerController.exoPlayer.isPlaying)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val isActivelyPlaying = try {
            playerController.exoPlayer.isPlaying
        } catch (_: Throwable) {
            false
        }
        if (isActivelyPlaying) {
            super.onTaskRemoved(rootIntent)
            return
        }
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
        }
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        if (!isAvrcpEnabled && controllerInfo.packageName.contains("bluetooth", ignoreCase = true)) {
            return null
        }
        return mediaSession
    }

    override fun onDestroy() {
        headsetHookHandler.removeCallbacks(headsetHookRunnable)
        serviceScope.cancel()
        mediaSession?.run {
            removeSession(this)
            release()
            mediaSession = null
        }
        super.onDestroy()
    }

    private class MuEForwardingPlayer(
        player: Player,
        private val controller: PlayerController
    ) : ForwardingPlayer(player) {
        override fun isCommandAvailable(command: Int): Boolean {
            if (command == Player.COMMAND_SEEK_TO_NEXT ||
                command == Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM ||
                command == Player.COMMAND_SEEK_TO_PREVIOUS ||
                command == Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM ||
                command == Player.COMMAND_PLAY_PAUSE
            ) {
                return true
            }
            return super.isCommandAvailable(command)
        }

        override fun getAvailableCommands(): Player.Commands {
            return super.getAvailableCommands().buildUpon()
                .add(Player.COMMAND_SEEK_TO_NEXT)
                .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .add(Player.COMMAND_PLAY_PAUSE)
                .build()
        }

        override fun hasNextMediaItem(): Boolean {
            return controller.queue.value.isNotEmpty() || super.hasNextMediaItem()
        }

        override fun hasPreviousMediaItem(): Boolean {
            return controller.queue.value.isNotEmpty() || super.hasPreviousMediaItem()
        }

        override fun seekToNext() {
            controller.skipToNext()
        }

        override fun seekToNextMediaItem() {
            controller.skipToNext()
        }

        override fun seekToPrevious() {
            controller.skipToPrevious()
        }

        override fun seekToPreviousMediaItem() {
            controller.skipToPrevious()
        }
    }
}

