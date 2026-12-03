package com.mue.feature.player

import android.content.Intent
import android.media.AudioDeviceInfo
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.Subject
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.mue.core.design.DarkGrey
import com.mue.core.design.LocalHazeState
import com.mue.core.design.MutedGrey
import com.mue.core.design.PureBlack
import com.mue.core.design.PureWhite
import com.mue.core.design.ImmersiveBackgroundMode
import com.mue.core.design.LocalImmersiveBackgroundMode
import com.mue.core.design.ThinSlider
import com.mue.core.design.TrackImmersiveBackground
import com.mue.core.design.chromeBorderColor
import com.mue.core.design.chromeSurfaceColor
import com.mue.core.design.specularPress
import com.mue.core.design.trackGradientScrim
import com.mue.core.model.ProviderId
import com.mue.core.model.TieredQueue
import com.mue.core.model.Track
import kotlinx.coroutines.launch

private fun formatTime(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}

@Composable
fun AnimatedPlayingBars(
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    color: Color = PureWhite
) {
    val infiniteTransition = rememberInfiniteTransition(label = "PlayingBars")
    val bar1Height by infiniteTransition.animateFloat(
        initialValue = 0.3f, targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(450, easing = LinearEasing), RepeatMode.Reverse),
        label = "Bar1"
    )
    val bar2Height by infiniteTransition.animateFloat(
        initialValue = 0.8f, targetValue = 0.2f,
        animationSpec = infiniteRepeatable(tween(350, easing = LinearEasing), RepeatMode.Reverse),
        label = "Bar2"
    )
    val bar3Height by infiniteTransition.animateFloat(
        initialValue = 0.4f, targetValue = 0.9f,
        animationSpec = infiniteRepeatable(tween(550, easing = LinearEasing), RepeatMode.Reverse),
        label = "Bar3"
    )

    Row(
        modifier = modifier.height(16.dp).width(16.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        listOf(bar1Height, bar2Height, bar3Height).forEach { scale ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(if (isPlaying) scale else 0.35f)
                    .clip(RoundedCornerShape(1.dp))
                    .background(color)
            )
        }
    }
}

@Composable
fun ReorderHandle(
    modifier: Modifier = Modifier,
    color: Color = MutedGrey
) {
    Column(
        modifier = modifier.width(16.dp).height(10.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(color)
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(color)
        )
    }
}

private val defaultAutoPlayTracks = listOf(
    Track(
        id = "autoplay_1",
        title = "Tainu Khabar Nahi (From \"Munjya\")",
        artist = "Sachin-Jigar, Arijit Singh & Amitabh Bhattacharya",
        album = "Munjya",
        durationMs = 210000L,
        artworkUrl = "https://c.saavncdn.com/978/Munjya-Hindi-2024-20240527181005-500x500.jpg",
        provider = ProviderId.JIOSAAVN
    ),
    Track(
        id = "autoplay_2",
        title = "Kaahe Mose",
        artist = "Garvit Soni, Priyansh Srivastava & Garvit-Priyansh",
        album = "Kaahe Mose",
        durationMs = 195000L,
        artworkUrl = "https://c.saavncdn.com/391/Kaahe-Mose-Hindi-2023-20230623053825-500x500.jpg",
        provider = ProviderId.JIOSAAVN
    ),
    Track(
        id = "autoplay_3",
        title = "Ishq Di Baajiyaan",
        artist = "Shankar Ehsaan Loy & Diljit Dosanjh",
        album = "Soorma",
        durationMs = 240000L,
        artworkUrl = "https://c.saavncdn.com/152/Soorma-Hindi-2018-20180709-500x500.jpg",
        provider = ProviderId.JIOSAAVN
    ),
    Track(
        id = "autoplay_4",
        title = "Tenu Chad Ke (Samjhawan - Trending Version)",
        artist = "Jawad Ahmed, Sharib Toshi, Shreya Ghoshal",
        album = "Trending Version",
        durationMs = 225000L,
        artworkUrl = "https://c.saavncdn.com/743/Samjhawan-From-Humpty-Sharma-Ki-Dulhania--Hindi-2014-500x500.jpg",
        provider = ProviderId.JIOSAAVN
    )
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueSheet(
    tieredQueue: TieredQueue = TieredQueue(),
    currentTrackId: String?,
    currentTrack: Track? = null,
    isPlaying: Boolean = false,
    positionMs: Long = 0L,
    durationMs: Long = 0L,
    dominantColor: Color = Color.Unspecified,
    artworkUrl: String? = null,
    backgroundMode: ImmersiveBackgroundMode = LocalImmersiveBackgroundMode.current,
    currentLyricLine: String? = null,
    onSeekTo: (Long) -> Unit = {},
    onPlayPause: () -> Unit = {},
    onPrevious: () -> Unit = {},
    onNext: () -> Unit = {},
    onTrackSelect: (Track) -> Unit,
    onJumpToTierItem: ((TieredQueue.Tier, Int) -> Unit)? = null,
    onRemoveUserQueueItem: ((Int) -> Track?)? = null,
    onRestoreUserQueueItem: ((Track, Int) -> Unit)? = null,
    onRemoveFromQueue: ((Track) -> Unit)? = null,
    onClearQueue: (() -> Unit)? = null,
    onMoveUserQueueItem: ((Int, Int) -> Unit)? = null,
    onOpenLyrics: () -> Unit = {},
    onListenTogether: (() -> Unit)? = null,
    audioRoute: String = "This phone",
    onSelectAudioDevice: ((AudioDeviceInfo?) -> Unit)? = null,
    isQueuePrefetching: Boolean = false,
    onDismiss: () -> Unit,
    playerViewModel: PlayerViewModel = hiltViewModel()
) {
    BackHandler(enabled = true) {
        onDismiss()
    }

    val effectiveClearQueue: () -> Unit = onClearQueue ?: { playerViewModel.clearQueue() }
    val effectiveMoveUserQueueItem: (Int, Int) -> Unit = onMoveUserQueueItem ?: { from, to ->
        playerViewModel.moveUserQueueItem(from, to)
    }

    var showMenu by remember { mutableStateOf(false) }
    var showAudioOutputSheet by remember { mutableStateOf(false) }
    var draggedUserId by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val rowHeightPx = with(LocalDensity.current) { 62.dp.toPx() }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val flatQueue = tieredQueue.toFlatList()
    val hasRetryExhausted by playerViewModel.topUpRetryExhausted.collectAsState()
    // Derive active playing track
    val activeTrack = currentTrack ?: flatQueue.firstOrNull { it.id == currentTrackId } ?: flatQueue.firstOrNull()

    val autoplayItems = if (
        tieredQueue.context.items.isEmpty() &&
        tieredQueue.user.items.isEmpty() &&
        tieredQueue.autoplay.items.isEmpty()
    ) {
        defaultAutoPlayTracks
    } else {
        tieredQueue.autoplay.items
    }

    val isLight = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val chromeSurface = chromeSurfaceColor(isLight)
    val chromeBorder = chromeBorderColor(isLight)
    val sheetGradientBrush = trackGradientScrim(dominantColor, isLight, intensity = 0.85f)
    val sheetShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(sheetShape)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        TrackImmersiveBackground(
            mode = backgroundMode,
            dominantColor = dominantColor,
            artworkUrl = activeTrack?.artworkUrl ?: artworkUrl,
            isLight = isLight,
            shape = sheetShape,
            modifier = Modifier.matchParentSize()
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp)
        ) {
            // Drag Handle
            Spacer(modifier = Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f))
                    .clickable { onDismiss() }
            )
            Spacer(modifier = Modifier.height(16.dp))

            // 1. Top Section: Small artwork, title, artist, 3-dot menu
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(chromeSurface),
                    contentAlignment = Alignment.Center
                ) {
                    if (!activeTrack?.artworkUrl.isNullOrEmpty()) {
                        AsyncImage(
                            model = ImageRequest.Builder(LocalContext.current)
                                .data(activeTrack?.artworkUrl)
                                .size(128)
                                .crossfade(true)
                                .build(),
                            contentDescription = activeTrack?.title,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = activeTrack?.title ?: "No track playing",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = activeTrack?.artist ?: "Unknown artist",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .specularPress(shape = CircleShape, enabled = true, intensity = 0.8f)
                        .clickable { showMenu = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Options",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false },
                        containerColor = Color.Transparent
                    ) {
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(sheetGradientBrush)
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "Clear Queue",
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                },
                                onClick = {
                                    showMenu = false
                                    effectiveClearQueue()
                                }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            val totalQueueCount = flatQueue.size
            // Header text: "Queue (N)"
            Text(
                text = "Queue ($totalQueueCount)",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 24.sp
            )

            Spacer(modifier = Modifier.height(16.dp))

            // 2. Now Playing Section
            Text(
                text = "Now playing",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(chromeSurface)
                    .padding(vertical = 8.dp, horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    if (!activeTrack?.artworkUrl.isNullOrEmpty()) {
                        AsyncImage(
                            model = ImageRequest.Builder(LocalContext.current)
                                .data(activeTrack?.artworkUrl)
                                .size(128)
                                .crossfade(true)
                                .build(),
                            contentDescription = activeTrack?.title,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = activeTrack?.title ?: "Track Title",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = activeTrack?.artist ?: "Artist Name",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                AnimatedPlayingBars(
                    isPlaying = isPlaying,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                IconButton(
                    onClick = {
                        activeTrack?.let { onRemoveFromQueue?.invoke(it) }
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Remove",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Tiered Queue List (Context -> User -> Autoplay)
            val listState = rememberLazyListState()
            LaunchedEffect(tieredQueue.currentTier, tieredQueue.currentIndex) {
                listState.animateScrollToItem(0)
            }

            val upcomingContext = if (tieredQueue.currentTier == TieredQueue.Tier.CONTEXT) {
                tieredQueue.context.items
                    .mapIndexed { idx, t -> idx to t }
                    .drop(tieredQueue.currentIndex.coerceAtLeast(0))
            } else emptyList()

            val upcomingUser = when (tieredQueue.currentTier) {
                TieredQueue.Tier.CONTEXT -> tieredQueue.user.items.mapIndexed { idx, t -> idx to t }
                TieredQueue.Tier.USER -> tieredQueue.user.items
                    .mapIndexed { idx, t -> idx to t }
                    .drop(tieredQueue.currentIndex.coerceAtLeast(0))
                TieredQueue.Tier.AUTOPLAY -> emptyList()
            }

            val upcomingAutoplay = if (tieredQueue.currentTier == TieredQueue.Tier.AUTOPLAY) {
                autoplayItems
                    .mapIndexed { idx, t -> idx to t }
                    .drop(tieredQueue.currentIndex.coerceAtLeast(0))
            } else {
                autoplayItems.mapIndexed { idx, t -> idx to t }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (upcomingContext.isNotEmpty()) {
                    item(key = "header_context") {
                        Text(
                            text = "Playing from ${tieredQueue.context.origin} (${upcomingContext.size})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                        )
                    }
                    itemsIndexed(
                        upcomingContext,
                        key = { _, (originalIndex, item) -> "ctx_${originalIndex}_${item.id}" }
                    ) { _, (originalIndex, track) ->
                        QueueTrackRow(
                            track = track,
                            isCurrent = track.id == currentTrackId,
                            showReorderHandle = false,
                            onClick = {
                                onJumpToTierItem?.invoke(TieredQueue.Tier.CONTEXT, originalIndex) ?: onTrackSelect(track)
                            },
                            onRemove = { onRemoveFromQueue?.invoke(track) }
                        )
                    }
                }

                if (upcomingUser.isNotEmpty()) {
                    item(key = "header_user") {
                        Text(
                            text = "Next in queue (${upcomingUser.size})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                        )
                    }
                    itemsIndexed(
                        upcomingUser,
                        key = { _, (_, item) -> "usr_${item.id}" }
                    ) { _, (originalIndex, track) ->
                        val latestOriginalIndex by rememberUpdatedState(originalIndex)
                        val latestUserLastIndex by rememberUpdatedState(tieredQueue.user.items.lastIndex)
                        val isDraggingThis = draggedUserId == track.id
                        val handleUserRemove: () -> Unit = {
                            val removed = onRemoveUserQueueItem?.invoke(latestOriginalIndex)
                            if (removed != null) {
                                scope.launch {
                                    snackbarHostState.currentSnackbarData?.dismiss()
                                    val result = snackbarHostState.showSnackbar(
                                        message = "Removed ${removed.title}",
                                        actionLabel = "Undo",
                                        duration = SnackbarDuration.Short
                                    )
                                    if (result == SnackbarResult.ActionPerformed) {
                                        onRestoreUserQueueItem?.invoke(removed, latestOriginalIndex)
                                    }
                                }
                            } else {
                                onRemoveFromQueue?.invoke(track)
                            }
                        }
                        val dismissState = rememberSwipeToDismissBoxState(
                            confirmValueChange = { value ->
                                if (value != SwipeToDismissBoxValue.Settled) {
                                    handleUserRemove()
                                    true
                                } else {
                                    false
                                }
                            }
                        )
                        SwipeToDismissBox(
                            state = dismissState,
                            backgroundContent = {},
                            modifier = Modifier
                                .zIndex(if (isDraggingThis) 1f else 0f)
                                .graphicsLayer {
                                    translationY = if (isDraggingThis) dragOffsetY else 0f
                                },
                            content = {
                                QueueTrackRow(
                                    track = track,
                                    isCurrent = track.id == currentTrackId,
                                    showReorderHandle = true,
                                    reorderModifier = Modifier.pointerInput(track.id) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = {
                                                draggedUserId = track.id
                                                dragOffsetY = 0f
                                            },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                dragOffsetY += dragAmount.y
                                                val steps = (dragOffsetY / rowHeightPx).toInt()
                                                if (steps != 0 && latestUserLastIndex >= 0) {
                                                    val fromIdx = latestOriginalIndex
                                                    val targetIdx = (fromIdx + steps).coerceIn(0, latestUserLastIndex)
                                                    if (targetIdx != fromIdx) {
                                                        effectiveMoveUserQueueItem(fromIdx, targetIdx)
                                                        dragOffsetY -= (targetIdx - fromIdx) * rowHeightPx
                                                    }
                                                }
                                            },
                                            onDragEnd = {
                                                draggedUserId = null
                                                dragOffsetY = 0f
                                            },
                                            onDragCancel = {
                                                draggedUserId = null
                                                dragOffsetY = 0f
                                            }
                                        )
                                    },
                                    onClick = {
                                        onJumpToTierItem?.invoke(TieredQueue.Tier.USER, latestOriginalIndex)
                                            ?: onTrackSelect(track)
                                    },
                                    onRemove = handleUserRemove
                                )
                            }
                        )
                    }
                }

                if (upcomingAutoplay.isNotEmpty()) {
                    item(key = "header_autoplay") {
                        Column(modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.AllInclusive,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Autoplay (${upcomingAutoplay.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Text(
                                text = "Similar music, selected to play next",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp
                            )
                        }
                    }
                    itemsIndexed(
                        upcomingAutoplay,
                        key = { _, (originalIndex, item) -> "auto_${originalIndex}_${item.id}" }
                    ) { _, (originalIndex, track) ->
                        QueueTrackRow(
                            track = track,
                            isCurrent = track.id == currentTrackId,
                            showReorderHandle = false,
                            onClick = {
                                onJumpToTierItem?.invoke(TieredQueue.Tier.AUTOPLAY, originalIndex)
                                    ?: onTrackSelect(track)
                            },
                            onRemove = { onRemoveFromQueue?.invoke(track) }
                        )
                    }
                } else if (isQueuePrefetching && tieredQueue.autoplay.items.isEmpty()) {
                    item(key = "autoplay_loading_shimmer") {
                        val pulseTransition = rememberInfiniteTransition(label = "QueueShimmer")
                        val pulseAlpha by pulseTransition.animateFloat(
                            initialValue = 0.25f,
                            targetValue = 0.7f,
                            animationSpec = infiniteRepeatable(
                                tween(750, easing = LinearEasing),
                                RepeatMode.Reverse
                            ),
                            label = "QueueShimmerAlpha"
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(PureWhite.copy(alpha = pulseAlpha * 0.25f))
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Loading queue\u2026",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MutedGrey.copy(alpha = pulseAlpha)
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(0.55f)
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(PureWhite.copy(alpha = pulseAlpha * 0.2f))
                                )
                            }
                        }
                    }
                } else {
                    val activeIdx = flatQueue.indexOfFirst { it.id == currentTrackId }
                    val remainingCount = if (activeIdx >= 0) {
                        (flatQueue.size - 1 - activeIdx).coerceAtLeast(0)
                    } else {
                        0
                    }
                    if (remainingCount == 0 && !isQueuePrefetching && !hasRetryExhausted && activeTrack != null) {
                        item(key = "queue_end_actions") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                androidx.compose.material3.OutlinedButton(
                                    onClick = { playerViewModel.retryQueueTopUp() }
                                ) {
                                    Text("Retry")
                                }
                                androidx.compose.material3.Button(
                                    onClick = { playerViewModel.startRadioFromCurrent() }
                                ) {
                                    Text("Start Radio")
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 5. Seekbar
            ThinSlider(
                value = if (durationMs > 0) positionMs.toFloat() / durationMs.toFloat() else 0f,
                onValueChange = { frac ->
                    val target = (frac * durationMs).toLong()
                    onSeekTo(target)
                },
                onValueChangeFinished = {},
                activeColor = MaterialTheme.colorScheme.onSurface,
                inactiveColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatTime(positionMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp
                )
                val remainingMs = (durationMs - positionMs).coerceAtLeast(0L)
                Text(
                    text = "-${formatTime(remainingMs)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
        }

        // Native Audio Output Switcher Bottom Sheet
        if (showAudioOutputSheet) {
            AudioOutputSheet(
                currentRoute = audioRoute,
                onSelectDevice = { device ->
                    onSelectAudioDevice?.invoke(device)
                    showAudioOutputSheet = false
                },
                onDismiss = { showAudioOutputSheet = false }
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
        )
    }
}

@Composable
private fun QueueTrackRow(
    track: Track,
    isCurrent: Boolean = false,
    showReorderHandle: Boolean = false,
    reorderModifier: Modifier = Modifier,
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (isCurrent) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
            .clickable { onClick() }
            .padding(vertical = 4.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showReorderHandle) {
            ReorderHandle(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = reorderModifier.padding(end = 12.dp, start = 4.dp)
            )
        }

        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            if (!track.artworkUrl.isNullOrEmpty()) {
                AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current)
                        .data(track.artworkUrl)
                        .size(128)
                        .crossfade(true)
                        .build(),
                    contentDescription = track.title,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Icon(
                    imageVector = Icons.Default.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = track.artist,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        IconButton(
            onClick = onRemove,
            modifier = Modifier.size(32.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Remove",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
