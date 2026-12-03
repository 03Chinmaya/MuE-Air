package com.mue.feature.player

import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.mue.core.design.FrostedOverlay
import com.mue.core.design.LayoutTokens
import com.mue.core.design.applePressEffect
import com.mue.core.design.chromeBorderColor
import com.mue.core.design.chromeShadowColor
import com.mue.core.design.chromeSurfaceColor
import com.mue.core.design.sharedArtworkElement
import dev.chrisbanes.haze.HazeState
import com.mue.core.model.Track

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MiniPlayer(
    trackId: String = "",
    title: String,
    artist: String,
    isPlaying: Boolean,
    isBuffering: Boolean = false,
    positionMs: Long = 0L,
    durationMs: Long = 0L,
    onPlayPause: () -> Unit,
    onNext: () -> Unit = {},
    onClick: () -> Unit = {},
    artworkUrl: String? = null,
    youtubeVideoId: String? = null,
    track: Track? = null,
    onShare: ((Track) -> Unit)? = null,
    hazeState: HazeState? = null,
    frostedEnabled: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    LaunchedEffect(artworkUrl) {
        if (!artworkUrl.isNullOrEmpty()) {
            try {
                val imageLoader = SingletonImageLoader.get(context)
                // Prefetch high-res variant for FullPlayer transition
                val highResUrl = when {
                    artworkUrl.contains("150x150") -> artworkUrl.replace("150x150", "500x500")
                    artworkUrl.contains("hqdefault") -> artworkUrl.replace("hqdefault", "maxresdefault")
                    else -> null
                }
                if (!highResUrl.isNullOrBlank() && highResUrl != artworkUrl) {
                    imageLoader.enqueue(ImageRequest.Builder(context).data(highResUrl).build())
                }
            } catch (_: Throwable) {
                // Fallback gracefully
            }
        }
    }

    val progress = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val shape = RoundedCornerShape(16.dp)
    val isLight = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val chromeBg = chromeSurfaceColor(isLight)
    val chromeRim = chromeBorderColor(isLight)
    val chromeElevShadow = chromeShadowColor(isLight)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .padding(bottom = LayoutTokens.MiniPlayerBottomGap)
            .applePressEffect()
            .shadow(
                elevation = 8.dp,
                shape = shape,
                ambientColor = chromeElevShadow,
                spotColor = chromeElevShadow
            )
            .clip(shape)
            .background(chromeBg)
            .border(1.dp, chromeRim, shape)
            .clickable(onClick = onClick)
    ) {
        FrostedOverlay(
            enabled = frostedEnabled && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S,
            shape = shape,
            modifier = Modifier.matchParentSize(),
            hazeState = hazeState
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!artworkUrl.isNullOrEmpty()) {
                AsyncImage(
                    model = artworkUrl,
                    contentDescription = null,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .sharedArtworkElement(key = "artwork_$trackId"),
                    contentScale = ContentScale.Crop
                )
                Spacer(modifier = Modifier.width(12.dp))
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .combinedClickable(
                        onClick = onClick,
                        onLongClick = {
                            val trackToShare = track ?: Track(
                                id = trackId,
                                title = title,
                                artist = artist,
                                album = "",
                                durationMs = durationMs,
                                artworkUrl = artworkUrl,
                                youtubeVideoId = youtubeVideoId,
                                provider = com.mue.core.model.ProviderId.JIOSAAVN
                            )
                            if (onShare != null) {
                                onShare(trackToShare)
                            } else {
                                val resolvedYtId = youtubeVideoId ?: (if (trackId.isNotBlank() && trackId.length in 10..12) trackId else null)
                                val shareText = if (resolvedYtId != null) {
                                    "https://music.youtube.com/watch?v=$resolvedYtId"
                                } else {
                                    "Listening to $title by $artist on MuE"
                                }
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, shareText)
                                    putExtra(Intent.EXTRA_SUBJECT, "$title — $artist")
                                }
                                val chooserIntent = Intent.createChooser(sendIntent, "Share track")
                                context.startActivity(chooserIntent)
                            }
                        }
                    )
            ) {
                Text(
                    title,
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1
                )
                Text(
                    artist,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1
                )
            }

            IconButton(onClick = onPlayPause) {
                if (isBuffering) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = MaterialTheme.colorScheme.onSurface,
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(
                        if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            IconButton(onClick = onNext) {
                Icon(
                    Icons.Default.SkipNext,
                    contentDescription = "Next",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        // Custom BitChord thin progress bar at the bottom
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .align(Alignment.BottomStart)
                .background(MaterialTheme.colorScheme.surface)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction = progress)
                    .height(2.dp)
                    .background(MaterialTheme.colorScheme.primary)
            )
        }
    }
}
