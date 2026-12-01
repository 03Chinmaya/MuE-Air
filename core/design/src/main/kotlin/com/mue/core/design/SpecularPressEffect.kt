package com.mue.core.design

import android.provider.Settings
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext

val LocalReduceAnimation = compositionLocalOf { false }

/**
 * Phase 10.11.6: Liquid-touch specular press highlight (API 26+ safe, pure draw overlay).
 * Draws a radial white sheen centered on the pointer press position using BlendMode.Screen.
 * Disabled automatically when HIGH_PERFORMANCE is true, Reduce Animations is ON, or
 * system ANIMATOR_DURATION_SCALE == 0.
 */
fun Modifier.specularPress(
    shape: Shape,
    enabled: Boolean = true,
    intensity: Float = 1.0f,
    interactionSource: MutableInteractionSource? = null
): Modifier = composed {
    val highPerformance = LocalHighPerformanceMode.current
    val reduceAnimation = LocalReduceAnimation.current
    val context = LocalContext.current
    val animatorEnabled = remember(context) {
        try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) != 0f
        } catch (_: Throwable) {
            true
        }
    }

    val effectiveEnabled = enabled && !highPerformance && !reduceAnimation && animatorEnabled
    if (!effectiveEnabled) return@composed this

    val sourcePressed = if (interactionSource != null) {
        val state by interactionSource.collectIsPressedAsState()
        state
    } else {
        false
    }
    var pointerPressed by remember { mutableStateOf(false) }
    var pressOffset by remember { mutableStateOf<Offset?>(null) }
    val isPressed = sourcePressed || pointerPressed
    val peakAlpha = (0.18f * intensity).coerceIn(0f, 0.35f)

    this
        .clip(shape)
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                pressOffset = down.position
                pointerPressed = true
                waitForUpOrCancellation()
                pointerPressed = false
            }
        }
        .drawWithContent {
            drawContent()
            if (isPressed) {
                val center = pressOffset ?: Offset(size.width / 2f, size.height / 2f)
                val radius = (size.maxDimension * 0.6f).coerceAtLeast(1f)
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.White.copy(alpha = peakAlpha), Color.Transparent),
                        center = center,
                        radius = radius
                    ),
                    blendMode = BlendMode.Screen,
                    alpha = 1f
                )
            }
        }
}

