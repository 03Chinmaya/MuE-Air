package com.mue.core.design

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade

enum class ImmersiveBackgroundMode {
    GRADIENT,
    ARTWORK_BLUR;

    companion object {
        fun fromPreference(raw: String?): ImmersiveBackgroundMode = when (raw) {
            "artwork_blur" -> ARTWORK_BLUR
            else -> GRADIENT
        }
    }
}

val LocalImmersiveBackgroundMode = compositionLocalOf { ImmersiveBackgroundMode.GRADIENT }

/**
 * Shared immersive background for FullPlayer, QueueSheet, LyricsBottomSheet, and player 3-dot menu.
 * API <31 or HighPerformance mode automatically falls back to opaque trackGradientScrim.
 */
@Composable
fun TrackImmersiveBackground(
    mode: ImmersiveBackgroundMode,
    dominantColor: Color,
    artworkUrl: String?,
    isLight: Boolean,
    modifier: Modifier = Modifier,
    shape: Shape? = null
) {
    val clippedModifier = if (shape != null) modifier.clip(shape) else modifier
    val useArtworkBlur = mode == ImmersiveBackgroundMode.ARTWORK_BLUR &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        !LocalHighPerformanceMode.current &&
        !artworkUrl.isNullOrBlank()

    if (useArtworkBlur) {
        Box(modifier = clippedModifier) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(artworkUrl)
                    .crossfade(true)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .scale(1.15f)
                    .blur(48.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded)
            )
            // Translucent scrim over blurred artwork so artwork shows through while keeping text legible
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        trackGradientScrim(
                            dominantColor = dominantColor,
                            isLight = isLight,
                            intensity = 0.55f,
                            alpha = if (isLight) 0.55f else 0.52f
                        )
                    )
            )
        }
    } else {
        Box(
            modifier = clippedModifier.background(
                trackGradientScrim(dominantColor, isLight)
            )
        )
    }
}
