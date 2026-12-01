package com.mue.core.design

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint

/**
 * Phase 10.11.3: Apple-style frosted glass accent overlay on API 31+ (Android 12+).
 * Layered ON TOP of the 10.11.2 Oppo-tinted opaque base; strict no-op on API < 31.
 */
@Composable
fun FrostedOverlay(
    enabled: Boolean,
    shape: Shape,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = LocalHazeState.current
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !enabled) return

    val isLight = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val tintBase = chromeSurfaceColor(isLight)
    val specularBrush = Brush.verticalGradient(
        colors = if (isLight) {
            listOf(
                Color.White.copy(alpha = 0.28f),
                Color.White.copy(alpha = 0.08f),
                Color.Transparent
            )
        } else {
            listOf(
                Color.White.copy(alpha = 0.14f),
                Color.White.copy(alpha = 0.04f),
                Color.Transparent
            )
        }
    )
    val specularRim = Color.White.copy(alpha = if (isLight) 0.45f else 0.18f)

    val hazeModifier = if (hazeState != null) {
        Modifier.optimizedHazeEffect(
            state = hazeState,
            style = HazeStyle(
                backgroundColor = Color.Transparent,
                tints = listOf(HazeTint(tintBase.copy(alpha = 0.55f))),
                blurRadius = 20.dp
            )
        )
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .clip(shape)
            .then(hazeModifier)
            .background(specularBrush)
            .border(0.5.dp, specularRim, shape)
    )
}
