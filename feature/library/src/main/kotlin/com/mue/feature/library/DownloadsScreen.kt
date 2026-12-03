package com.mue.feature.library

import com.mue.core.design.LayoutTokens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.mue.core.database.toTrack
import com.mue.core.design.ListRow
import com.mue.core.design.MutedGrey
import com.mue.core.design.PureBlack
import com.mue.core.design.PureWhite
import com.mue.core.design.SfIcons
import com.mue.core.model.Track
import java.util.Locale

private data class CollectionTrackItem(
    val track: Track,
    val fileSize: Long
)

@Composable
fun DownloadsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LibraryViewModel = hiltViewModel()
) {
    val downloads by viewModel.downloadedSongs.collectAsStateWithLifecycle()
    val items = downloads.map { CollectionTrackItem(it.toTrack(), it.fileSize) }
    MediaCollectionListScreen(
        title = "Downloads",
        emptyTitle = "No Downloaded Tracks",
        emptySubtitle = "Downloaded songs will be saved here for offline playback with zero latency.",
        items = items,
        onBack = onBack,
        onTrackClick = { item, queue ->
            viewModel.playTrack(item.track, queue, source = "Downloads")
        },
        modifier = modifier
    )
}

@Composable
fun CachedSongsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LibraryViewModel = hiltViewModel()
) {
    val cached by viewModel.cachedTracks.collectAsStateWithLifecycle()
    val items = cached.map { CollectionTrackItem(it.track, it.fileSize) }
    MediaCollectionListScreen(
        title = "Cached Songs",
        emptyTitle = "No Cached Songs",
        emptySubtitle = "Songs played from Search or replayed from Home are cached here automatically (LRU).",
        items = items,
        onBack = onBack,
        onTrackClick = { item, queue ->
            viewModel.playTrack(item.track, queue, source = "Cached Songs")
        },
        modifier = modifier
    )
}

@Composable
private fun MediaCollectionListScreen(
    title: String,
    emptyTitle: String,
    emptySubtitle: String,
    items: List<CollectionTrackItem>,
    onBack: () -> Unit,
    onTrackClick: (CollectionTrackItem, List<Track>) -> Unit,
    modifier: Modifier = Modifier
) {
    val domainQueue = items.map { it.track }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(PureBlack)
            .statusBarsPadding()
    ) {
        // Top App Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
            ) {
                Icon(
                    imageVector = SfIcons.ArrowBack,
                    contentDescription = "Back",
                    tint = PureWhite,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = PureWhite
                )
                Text(
                    text = "${items.size} tracks",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedGrey
                )
            }
        }

        if (items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = emptyTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = PureWhite
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = emptySubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedGrey,
                        fontSize = 13.sp
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = LayoutTokens.ListBottomPaddingWithMiniPlayer),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(items, key = { _, item -> item.track.id }) { _, item ->
                    val sizeStr = formatFileSize(item.fileSize)
                    val subtitle = if (sizeStr.isNotEmpty()) "${item.track.artist} • $sizeStr" else item.track.artist
                    ListRow(
                        title = item.track.title,
                        subtitle = subtitle,
                        artworkUrl = item.track.artworkUrl,
                        onClick = { onTrackClick(item, domainQueue) }
                    )
                }
            }
        }
    }
}

private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0) return ""
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    return if (mb >= 1.0) {
        String.format(Locale.US, "%.1f MB", mb)
    } else {
        String.format(Locale.US, "%.0f KB", kb)
    }
}

