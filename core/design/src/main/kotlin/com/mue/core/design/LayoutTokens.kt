package com.mue.core.design

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

object LayoutTokens {
    // Visual breathing gap below MiniPlayer pill (consistent across root tabs and subscreens)
    val MiniPlayerBottomGap: Dp = 4.dp

    // Root tabs: MiniPlayer (~72dp) + FloatingBottomBar (~60dp, carries nav inset) + nav insets (~24dp) + breathing (16dp)
    val ListBottomPaddingWithMiniPlayer: Dp = 172.dp

    // Subscreens: MiniPlayer (~72dp) + MuELayout nav inset (~24dp) + breathing (16dp) without BottomNav
    val ListBottomPaddingMiniPlayerOnly: Dp = 112.dp
}
