package com.mue.feature.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mue.core.design.SettingsSection
import com.mue.core.model.ProviderId
import com.mue.core.model.Track
import com.mue.core.player.PlayerController

internal fun seedLargeQueue(playerController: PlayerController) {
    val tracks = (1..150).map { i ->
        Track(
            id = "stress_$i",
            title = "Stress Track $i",
            artist = "Test",
            album = "Stress",
            durationMs = 180_000L,
            artworkUrl = null,
            provider = ProviderId.JIOSAAVN
        )
    }
    playerController.playQueue(tracks, startIndex = 0, source = "Debug Stress")
}

@Composable
internal fun DebugDangerZoneSection(playerController: PlayerController) {
    val context = LocalContext.current
    Spacer(modifier = Modifier.height(16.dp))
    SettingsSection("DEBUG QUEUE TOOLS") {
        DangerActionRow(
            icon = Icons.AutoMirrored.Filled.QueueMusic,
            title = "Seed 150-track queue",
            subtitle = "Seeds 150 context tracks (debug-only) to verify 100-track persistence cap.",
            accentColor = Color(0xFFFFA726),
            onClick = {
                seedLargeQueue(playerController)
                Toast.makeText(context, "Seeded 150-track queue", Toast.LENGTH_SHORT).show()
            }
        )
    }
}
