package com.mue.feature.settings

import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mue.core.design.GlassSwitchRow
import com.mue.core.design.SettingsSection

@Composable
fun AppearanceSettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val scrollState = rememberScrollState()
    val theme by viewModel.theme.collectAsStateWithLifecycle()
    val frostedGlassEnabled by viewModel.frostedGlassEnabled.collectAsStateWithLifecycle()
    val reduceDynamicBlur by viewModel.reduceDynamicBlur.collectAsStateWithLifecycle()
    val reduceAnimation by viewModel.reduceAnimation.collectAsStateWithLifecycle()
    val liquidNavEnabled by viewModel.liquidNavEnabled.collectAsStateWithLifecycle()
    val immersiveBackgroundMode by viewModel.immersiveBackgroundMode.collectAsStateWithLifecycle()
    val isApi31Plus = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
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
    val liquidToggleAvailable = !reduceAnimation && animatorEnabled

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(scrollState)
    ) {
        SubScreenHeader(title = "Appearance", onBack = onBack)

        SettingsSection(title = "THEME PALETTE") {
            GlassOptionRow(
                title = "Pure Black OLED",
                subtitle = "Absolute pitch black #000000 for maximum battery savings",
                selected = theme == "Pure Black OLED",
                swatchColors = listOf(Color(0xFF3B82F6), Color(0xFF111111), Color(0xFF000000)),
                onClick = { viewModel.setTheme("Pure Black OLED") }
            )
            GlassOptionRow(
                title = "Aurora Dark",
                subtitle = "Teal & lavender accents on deep obsidian surfaces",
                selected = theme == "Aurora Dark",
                swatchColors = listOf(Color(0xFF14B8A6), Color(0xFFA855F7), Color(0xFF0F0F12)),
                onClick = { viewModel.setTheme("Aurora Dark") }
            )
            GlassOptionRow(
                title = "Aurora Light",
                subtitle = "Deeper teal & lavender on warm ivory surfaces",
                selected = theme == "Aurora Light",
                swatchColors = listOf(Color(0xFF0EA5A3), Color(0xFF7C3AED), Color(0xFFF8F6F2)),
                onClick = { viewModel.setTheme("Aurora Light") }
            )
            GlassOptionRow(
                title = "Slate",
                subtitle = "Subtle dark slate accents with softened contrast",
                selected = theme == "Slate",
                swatchColors = listOf(Color(0xFF3B82F6), Color(0xFF1F222A), Color(0xFF16181D)),
                onClick = { viewModel.setTheme("Slate") }
            )
            GlassOptionRow(
                title = "Light Mode",
                subtitle = "Clean light interface with bright neutral surfaces",
                selected = theme == "Light Mode" || theme == "Light",
                swatchColors = listOf(Color(0xFF3B82F6), Color(0xFFFFFFFF), Color(0xFFF2F2F7)),
                onClick = { viewModel.setTheme("Light Mode") }
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        SettingsSection(title = "GLASS & BLUR") {
            GlassSwitchRow(
                title = "Frosted glass",
                subtitle = when {
                    !isApi31Plus -> "Requires Android 12+"
                    frostedGlassEnabled && reduceDynamicBlur -> "Frosted glass is currently suppressed by Reduce dynamic blur"
                    frostedGlassEnabled -> "Apple-style frosted accents (Android 12+)"
                    else -> "Oppo-tinted base only"
                },
                checked = if (isApi31Plus) frostedGlassEnabled else false,
                enabled = isApi31Plus,
                onCheckedChange = { viewModel.setFrostedGlassEnabled(it) }
            )
            GlassSwitchRow(
                title = "Reduce dynamic blur",
                subtitle = when {
                    !isApi31Plus -> "Requires Android 12+"
                    reduceDynamicBlur -> "Blur disabled — higher performance"
                    else -> "Blur enabled"
                },
                checked = if (isApi31Plus) reduceDynamicBlur else true,
                enabled = isApi31Plus,
                onCheckedChange = { viewModel.setReduceDynamicBlur(it) }
            )
            GlassSwitchRow(
                title = "Immersive artwork background",
                subtitle = when {
                    !isApi31Plus -> "Requires Android 12+"
                    reduceDynamicBlur -> "Blur is off — Reduce dynamic blur"
                    immersiveBackgroundMode == "artwork_blur" -> "On: Blurred artwork behind player & sheets"
                    else -> "Off: Track-tinted gradient across player & sheets"
                },
                checked = isApi31Plus && !reduceDynamicBlur && immersiveBackgroundMode == "artwork_blur",
                enabled = isApi31Plus && !reduceDynamicBlur,
                onCheckedChange = { enabled ->
                    viewModel.setImmersiveBackground(if (enabled) "artwork_blur" else "gradient")
                }
            )
            GlassSwitchRow(
                title = "Liquid navigation",
                subtitle = if (liquidToggleAvailable) {
                    "Spring overshoot & trailing pill on tab switch"
                } else {
                    "Unavailable — system animations are off."
                },
                checked = liquidNavEnabled && liquidToggleAvailable,
                enabled = liquidToggleAvailable,
                onCheckedChange = { viewModel.setLiquidNavEnabled(it) }
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        SettingsSection(title = "ACCESSIBILITY & MOTION") {
            GlassSwitchRow(
                title = "Reduce Animations",
                subtitle = "Replaces spring physics and slide animations with instant cuts",
                checked = reduceAnimation,
                onCheckedChange = { viewModel.setReduceAnimation(it) }
            )
        }

        Spacer(modifier = Modifier.height(32.dp))
    }
}
