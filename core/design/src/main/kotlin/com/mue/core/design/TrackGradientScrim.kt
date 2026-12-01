package com.mue.core.design

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * Opaque-ish vertical gradient derived from the current track's dominant artwork color.
 * API 26+ safe (no RenderEffect, Modifier.blur, or Haze).
 */
@Composable
fun trackGradientScrim(
    dominantColor: Color,
    isLight: Boolean,
    intensity: Float = 1.0f,
    alpha: Float = 1.0f
): Brush {
    val clampedAlpha = alpha.coerceIn(0f, 1f)
    val isUnset = dominantColor == Color.Unspecified ||
        dominantColor.alpha == 0f ||
        dominantColor == DarkGrey
    if (isUnset) {
        val fallback = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = clampedAlpha)
        return Brush.verticalGradient(colors = listOf(fallback, fallback))
    }

    val solidDominant = dominantColor.copy(alpha = 1f)
    val clampedIntensity = intensity.coerceIn(0f, 1.2f)
    val base = if (isLight) {
        lerp(solidDominant, Color.White, 0.55f)
    } else {
        lerp(solidDominant, Color.Black, 0.72f)
    }.copy(alpha = clampedAlpha)

    val top = if (isLight) {
        lerp(base, Color.White, (0.18f * clampedIntensity).coerceIn(0f, 0.4f))
    } else {
        lerp(base, solidDominant, (0.16f * clampedIntensity).coerceIn(0f, 0.35f))
    }.copy(alpha = clampedAlpha)

    val bottom = if (isLight) {
        lerp(solidDominant, Color.White, 0.85f)
    } else {
        lerp(solidDominant, Color.Black, 0.95f)
    }.copy(alpha = clampedAlpha)

    return Brush.verticalGradient(
        0.0f to top,
        0.55f to base,
        1.0f to bottom
    )
}

