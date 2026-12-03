package com.mue.core.player.notification

import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import com.mue.core.player.R

@OptIn(UnstableApi::class)
object NotificationCustomActions {
    const val ACTION_TOGGLE_SHUFFLE = "com.mueair.app.action.TOGGLE_SHUFFLE"
    const val ACTION_CYCLE_REPEAT = "com.mueair.app.action.CYCLE_REPEAT"
    const val ACTION_TOGGLE_LIKE = "com.mueair.app.action.TOGGLE_LIKE"

    fun buildCustomLayout(
        shuffleEnabled: Boolean,
        repeatMode: Int,
        isLiked: Boolean
    ): List<CommandButton> {
        val shuffleButton = CommandButton.Builder()
            .setDisplayName(if (shuffleEnabled) "Shuffle On" else "Shuffle Off")
            .setIconResId(
                if (shuffleEnabled) R.drawable.mue_ic_notif_shuffle
                else R.drawable.mue_ic_notif_shuffle_off
            )
            .setSessionCommand(SessionCommand(ACTION_TOGGLE_SHUFFLE, Bundle()))
            .build()

        val repeatIcon = when (repeatMode) {
            Player.REPEAT_MODE_ALL -> R.drawable.mue_ic_notif_repeat_all
            Player.REPEAT_MODE_ONE -> R.drawable.mue_ic_notif_repeat_one
            else -> R.drawable.mue_ic_notif_repeat_off
        }
        val repeatLabel = when (repeatMode) {
            Player.REPEAT_MODE_ALL -> "Repeat All"
            Player.REPEAT_MODE_ONE -> "Repeat One"
            else -> "Repeat Off"
        }
        val repeatButton = CommandButton.Builder()
            .setDisplayName(repeatLabel)
            .setIconResId(repeatIcon)
            .setSessionCommand(SessionCommand(ACTION_CYCLE_REPEAT, Bundle()))
            .build()

        val likeButton = CommandButton.Builder()
            .setDisplayName(if (isLiked) "Unlike" else "Like")
            .setIconResId(
                if (isLiked) R.drawable.mue_ic_notif_like_on
                else R.drawable.mue_ic_notif_like_off
            )
            .setSessionCommand(SessionCommand(ACTION_TOGGLE_LIKE, Bundle()))
            .build()

        return listOf(shuffleButton, repeatButton, likeButton)
    }

    fun actionForId(id: String): String? = when (id) {
        ACTION_TOGGLE_SHUFFLE -> ACTION_TOGGLE_SHUFFLE
        ACTION_CYCLE_REPEAT -> ACTION_CYCLE_REPEAT
        ACTION_TOGGLE_LIKE -> ACTION_TOGGLE_LIKE
        else -> null
    }
}
