package com.mue.core.player

import androidx.media3.common.Player
import com.mue.core.player.notification.NotificationCustomActions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class NotificationCustomActionsTest {

    @Test
    fun `shuffle button icon swaps between on and off`() {
        val enabledLayout = NotificationCustomActions.buildCustomLayout(
            shuffleEnabled = true,
            repeatMode = Player.REPEAT_MODE_OFF,
            isLiked = false
        )
        val disabledLayout = NotificationCustomActions.buildCustomLayout(
            shuffleEnabled = false,
            repeatMode = Player.REPEAT_MODE_OFF,
            isLiked = false
        )

        assertEquals(R.drawable.mue_ic_notif_shuffle, enabledLayout[0].iconResId)
        assertEquals(R.drawable.mue_ic_notif_shuffle_off, disabledLayout[0].iconResId)
    }

    @Test
    fun `repeat button icon maps OFF ALL and ONE`() {
        val offLayout = NotificationCustomActions.buildCustomLayout(false, Player.REPEAT_MODE_OFF, false)
        val allLayout = NotificationCustomActions.buildCustomLayout(false, Player.REPEAT_MODE_ALL, false)
        val oneLayout = NotificationCustomActions.buildCustomLayout(false, Player.REPEAT_MODE_ONE, false)

        assertEquals(R.drawable.mue_ic_notif_repeat_off, offLayout[1].iconResId)
        assertEquals(R.drawable.mue_ic_notif_repeat_all, allLayout[1].iconResId)
        assertEquals(R.drawable.mue_ic_notif_repeat_one, oneLayout[1].iconResId)
    }

    @Test
    fun `like button icon swaps between filled and outlined heart`() {
        val likedLayout = NotificationCustomActions.buildCustomLayout(false, Player.REPEAT_MODE_OFF, true)
        val unlikedLayout = NotificationCustomActions.buildCustomLayout(false, Player.REPEAT_MODE_OFF, false)

        assertEquals(R.drawable.mue_ic_notif_like_on, likedLayout[2].iconResId)
        assertEquals(R.drawable.mue_ic_notif_like_off, unlikedLayout[2].iconResId)
    }

    @Test
    fun `actionForId round-trips all three custom action constants`() {
        assertEquals(
            NotificationCustomActions.ACTION_TOGGLE_SHUFFLE,
            NotificationCustomActions.actionForId(NotificationCustomActions.ACTION_TOGGLE_SHUFFLE)
        )
        assertEquals(
            NotificationCustomActions.ACTION_CYCLE_REPEAT,
            NotificationCustomActions.actionForId(NotificationCustomActions.ACTION_CYCLE_REPEAT)
        )
        assertEquals(
            NotificationCustomActions.ACTION_TOGGLE_LIKE,
            NotificationCustomActions.actionForId(NotificationCustomActions.ACTION_TOGGLE_LIKE)
        )
        assertNull(NotificationCustomActions.actionForId("com.mueair.app.action.UNKNOWN"))
    }
}
