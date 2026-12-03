package com.mue.feature.search

import com.mue.core.design.LayoutTokens

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.mue.core.providers.SearchSuggestionEngine
import androidx.hilt.navigation.compose.hiltViewModel
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import com.mue.core.design.ArtistCircleCard
import com.mue.core.design.CoverCard
import com.mue.core.design.DarkGrey
import com.mue.core.design.LocalTabReselectFlow
import com.mue.core.design.MutedGrey
import com.mue.core.design.PillSegmentedControl
import com.mue.core.design.PureBlack
import com.mue.core.design.PureWhite
import com.mue.core.design.SectionHeader
import com.mue.core.design.SfIcons
import com.mue.core.design.SongListSkeleton
import com.mue.core.design.VideoCarouselCard
import com.mue.core.design.VideoListRow
import com.mue.core.design.applePressEffect
import com.mue.core.design.liquidGlass
import com.mue.core.model.Track
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SearchViewModel = hiltViewModel(),
    onTrackClick: (Track) -> Unit = { viewModel.playTrack(it) },
    onNavigateToLibrary: () -> Unit = {},
    onNavigateToArtist: (String) -> Unit = {},
    onNavigateToAlbum: (String) -> Unit = {},
    onNavigateToPlaylist: (String) -> Unit = {}
) {
    val searchFocusRequester = remember { FocusRequester() }
    var selectedTrackForMenu by remember { mutableStateOf<Track?>(null) }
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val reselectFlow = LocalTabReselectFlow.current
    val navEvent by viewModel.navEvents.collectAsStateWithLifecycle()

    androidx.compose.runtime.LaunchedEffect(navEvent) {
        val ev = navEvent ?: return@LaunchedEffect
        when (ev.kind) {
            SearchNavEvent.Kind.ALBUM -> onNavigateToAlbum("album/${ev.id}")
            SearchNavEvent.Kind.ARTIST -> onNavigateToArtist(ev.id)
            SearchNavEvent.Kind.PLAYLIST -> onNavigateToPlaylist("playlist/${ev.id}")
        }
        viewModel.consumeNavEvent()
    }

    androidx.compose.runtime.LaunchedEffect(reselectFlow) {
        reselectFlow?.collect { route ->
            if (route == "search") {
                if (listState.firstVisibleItemIndex > 0) {
                    coroutineScope.launch { listState.animateScrollToItem(0) }
                } else {
                    viewModel.retry()
                }
            }
        }
    }

    selectedTrackForMenu?.let { track ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { selectedTrackForMenu = null },
            sheetState = sheetState,
            containerColor = Color.Transparent,
            dragHandle = null
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f))
                    .padding(horizontal = 20.dp, vertical = 20.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Track Header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(DarkGrey)
                        ) {
                            if (!track.artworkUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = ImageRequest.Builder(LocalContext.current)
                                        .data(track.artworkUrl)
                                        .size(96, 96)
                                        .crossfade(false)
                                        .allowHardware(true)
                                        .build(),
                                    contentDescription = track.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.matchParentSize()
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = track.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = track.artist,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    HorizontalDivider(
                        color = Color.White.copy(alpha = 0.08f),
                        thickness = 0.5.dp
                    )

                    // Action 1: Play Now
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .applePressEffect()
                            .clickable {
                                selectedTrackForMenu = null
                                onTrackClick(track)
                            }
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Play",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "Play Now",
                            color = MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    // Action 2: Play next
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .applePressEffect()
                            .clickable {
                                viewModel.playNextInUserQueue(track)
                                selectedTrackForMenu = null
                            }
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlaylistPlay,
                            contentDescription = "Play next",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "Play next",
                            color = MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    // Action 3: Add to queue
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .applePressEffect()
                            .clickable {
                                viewModel.addToQueue(track)
                                selectedTrackForMenu = null
                            }
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.QueueMusic,
                            contentDescription = "Add to queue",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "Add to queue",
                            color = MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    // Action 3: Share (YTM Link)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .applePressEffect()
                            .clickable {
                                coroutineScope.launch {
                                    val url = viewModel.getShareUrl(track)
                                    val sendIntent = Intent().apply {
                                        action = Intent.ACTION_SEND
                                        putExtra(Intent.EXTRA_SUBJECT, "${track.title} - ${track.artist}")
                                        putExtra(Intent.EXTRA_TEXT, "${track.title} by ${track.artist}\n$url")
                                        type = "text/plain"
                                    }
                                    context.startActivity(Intent.createChooser(sendIntent, "Share Track"))
                                    selectedTrackForMenu = null
                                }
                            }
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = "Share",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "Share YouTube Music Link",
                            color = MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Pinned Header Section (isolated per-slot StateFlow collectors)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
        ) {
            SearchFieldSlot(
                viewModel = viewModel,
                searchFocusRequester = searchFocusRequester
            )
            FilterChipsSlot(viewModel = viewModel)
            TopResultSlot(
                viewModel = viewModel,
                onTrackClick = onTrackClick,
                onNavigateToArtist = onNavigateToArtist,
                onNavigateToAlbum = onNavigateToAlbum
            )
            ErrorBannerSlot(viewModel = viewModel)
        }

        SearchResultsSlot(
            viewModel = viewModel,
            listState = listState,
            onTrackClick = onTrackClick,
            onShowTrackMenu = { selectedTrackForMenu = it },
            onNavigateToArtist = onNavigateToArtist,
            onNavigateToAlbum = onNavigateToAlbum,
            onNavigateToPlaylist = onNavigateToPlaylist
        )
    }
}

@Composable
private fun SearchFieldSlot(
    viewModel: SearchViewModel,
    searchFocusRequester: FocusRequester
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val suggestions by viewModel.suggestions.collectAsStateWithLifecycle()
    val isSuggestionsLoading by viewModel.isSuggestionsLoading.collectAsStateWithLifecycle()
    val recentSearches by viewModel.recentSearches.collectAsStateWithLifecycle()
    var searchFieldFocused by remember { mutableStateOf(false) }
    var anchorSize by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current

    LaunchedEffect(Unit) {
        if (query.isBlank()) {
            searchFocusRequester.requestFocus()
        }
    }

    val showSuggestionDropdown =
        searchFieldFocused && query.trim().length >= 2 && !suggestions.isEmpty
    androidx.activity.compose.BackHandler(enabled = showSuggestionDropdown) {
        viewModel.onSuggestionDismiss()
    }
    Box(modifier = Modifier.fillMaxWidth()) {
        SearchField(
            query = query,
            onQueryChange = { viewModel.onQueryChange(it) },
            onSubmit = {
                viewModel.submitSearch()
                viewModel.onSuggestionDismiss()
                focusManager.clearFocus()
            },
            focusRequester = searchFocusRequester,
            autoFocus = query.isBlank(),
            isSuggestionsLoading = isSuggestionsLoading,
            onFocusChanged = { focused ->
                searchFieldFocused = focused
                if (!focused) viewModel.onSuggestionDismiss()
            },
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { coordinates ->
                    anchorSize = coordinates.size
                }
        )
        if (showSuggestionDropdown && anchorSize.width > 0) {
            val dropdownWidth = with(density) { anchorSize.width.toDp() }
            val maxDropdownHeight = (configuration.screenHeightDp * 0.6f).dp
            val queryItems = suggestions.queries.take(5)
            val trackItems = suggestions.tracks.take(5)

            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(0, anchorSize.height),
                onDismissRequest = { viewModel.onSuggestionDismiss() },
                properties = PopupProperties(
                    focusable = false,
                    dismissOnBackPress = true,
                    dismissOnClickOutside = true
                )
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .width(dropdownWidth)
                        .padding(top = 6.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = maxDropdownHeight)
                            .verticalScroll(rememberScrollState())
                    ) {
                        queryItems.forEach { suggestion ->
                            val isDidYouMean = suggestion.text.startsWith(SearchSuggestionEngine.DID_YOU_MEAN_PREFIX)
                            val hasMatchingHistory = suggestion.isLocal &&
                                recentSearches.any {
                                    it.track == null && it.query == suggestion.text.trim().lowercase()
                                }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .clickable {
                                        focusManager.clearFocus()
                                        viewModel.onQuerySuggestionTap(suggestion.text)
                                    }
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (suggestion.isLocal) Icons.Rounded.History else Icons.Rounded.Search,
                                    contentDescription = null,
                                    tint = if (isDidYouMean) Color(0xFFFF6961) else MutedGrey,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = suggestion.text,
                                    color = if (isDidYouMean) Color(0xFFFF6961) else MaterialTheme.colorScheme.onSurface,
                                    fontWeight = if (isDidYouMean) FontWeight.SemiBold else FontWeight.Normal,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (hasMatchingHistory) {
                                    androidx.compose.material3.IconButton(
                                        onClick = { viewModel.removeSearch(suggestion.text) },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Remove",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }

                        if (queryItems.isNotEmpty() && trackItems.isNotEmpty()) {
                            HorizontalDivider(
                                color = Color.White.copy(alpha = 0.1f),
                                thickness = 0.5.dp
                            )
                        }

                        trackItems.forEach { track ->
                            val durationText = formatSuggestionDuration(track.durationMs)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp)
                                    .clickable {
                                        focusManager.clearFocus()
                                        viewModel.onTrackSuggestionTap(track)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(DarkGrey),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (!track.artworkUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = ImageRequest.Builder(context)
                                                .data(track.artworkUrl)
                                                .size(96, 96)
                                                .crossfade(false)
                                                .allowHardware(true)
                                                .build(),
                                            contentDescription = track.title,
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.PlayArrow,
                                            contentDescription = track.title,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = "${track.title} — ${track.artist}",
                                    color = MaterialTheme.colorScheme.onSurface,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (durationText.isNotEmpty()) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = durationText,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatSuggestionDuration(durationMs: Long): String {
    if (durationMs <= 0L) return ""
    val totalSec = durationMs / 1000L
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return "%d:%02d".format(mins, secs)
}

@Composable
private fun TopResultSlot(
    viewModel: SearchViewModel,
    onTrackClick: (Track) -> Unit,
    onNavigateToArtist: (String) -> Unit,
    onNavigateToAlbum: (String) -> Unit
) {
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val isQueryPending by viewModel.isQueryPending.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val allResults by viewModel.allResults.collectAsStateWithLifecycle()
    val searchIntent by viewModel.searchIntent.collectAsStateWithLifecycle()

    val activeTopResult = uiState.topResult ?: allResults.topResult
    if (selectedCategory == SearchCategory.ALL &&
        query.trim().length >= 2 &&
        !isLoading &&
        activeTopResult != null
    ) {
        Spacer(modifier = Modifier.height(10.dp))
        TopResultCard(
            topResult = activeTopResult,
            onPlayTrack = { track -> onTrackClick(track) },
            onAddTrack = { track -> viewModel.addToQueue(track) },
            onArtistClick = { route ->
                if (activeTopResult is TopResult.ArtistResult) {
                    val a = activeTopResult.artist
                    viewModel.recordEntityClick("artist", a.id, a.name, a.subscribers ?: "Artist", a.artworkUrl)
                }
                onNavigateToArtist(route)
            },
            onAlbumClick = { albumId ->
                if (activeTopResult is TopResult.AlbumResult) {
                    val alb = activeTopResult.album
                    viewModel.recordEntityClick(
                        "album",
                        albumId,
                        alb.title ?: alb.name ?: "Album",
                        alb.subtitle ?: "Album",
                        alb.artworkUrl
                    )
                }
                onNavigateToAlbum("album/$albumId")
            },
            intent = searchIntent,
            intentLabel = SearchIntent.topResultKind(searchIntent)
        )
    }
}

@Composable
private fun ErrorBannerSlot(viewModel: SearchViewModel) {
    val error by viewModel.error.collectAsStateWithLifecycle()
    if (!error.isNullOrBlank()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = error!!,
                color = com.mue.core.design.AccentRed,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
            androidx.compose.material3.TextButton(
                onClick = {
                    viewModel.retry()
                    viewModel.clearError()
                }
            ) {
                Text("Retry", color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun FilterChipsSlot(viewModel: SearchViewModel) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val orderedCategories by viewModel.orderedCategories.collectAsStateWithLifecycle()
    val showVideos by viewModel.showVideos.collectAsStateWithLifecycle()
    val visibleCategories = orderedCategories.filter { it != SearchCategory.VIDEOS || showVideos }
    if (query.trim().length >= 2) {
        Spacer(modifier = Modifier.height(10.dp))
        PillSegmentedControl(
            options = visibleCategories.map { it.label },
            selectedIndex = visibleCategories.indexOf(selectedCategory).coerceAtLeast(0),
            onSelect = { index ->
                visibleCategories.getOrNull(index)?.let { viewModel.onCategorySelect(it) }
            }
        )
    }
}

@Composable
private fun SearchResultsSlot(
    viewModel: SearchViewModel,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onTrackClick: (Track) -> Unit,
    onShowTrackMenu: (Track) -> Unit,
    onNavigateToArtist: (String) -> Unit,
    onNavigateToAlbum: (String) -> Unit,
    onNavigateToPlaylist: (String) -> Unit
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val isQueryPending by viewModel.isQueryPending.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val allResults by viewModel.allResults.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()
    val artistResults by viewModel.artistResults.collectAsStateWithLifecycle()
    val recentSearches by viewModel.recentSearches.collectAsStateWithLifecycle()
    val didYouMean by viewModel.didYouMean.collectAsStateWithLifecycle()
    val autoCorrectEnabled by viewModel.autoCorrectEnabled.collectAsStateWithLifecycle()
    val blockedCount by viewModel.blockedCount.collectAsStateWithLifecycle()
    val softWarn by viewModel.softWarn.collectAsStateWithLifecycle()
    val showVideos by viewModel.showVideos.collectAsStateWithLifecycle()
    val playbackStateFlow = remember(viewModel) {
        viewModel.playerState.map { it.isPlaying to it.currentTrack?.id }.distinctUntilChanged()
    }
    val (isPlaying, currentPlayingId) = playbackStateFlow.collectAsStateWithLifecycle(initialValue = false to null).value

        val hasActiveResults = when (selectedCategory) {
            SearchCategory.ALL -> {
                allResults.topResult != null ||
                allResults.songs.isNotEmpty() ||
                allResults.videos.isNotEmpty() ||
                allResults.albums.isNotEmpty() ||
                allResults.artists.isNotEmpty() ||
                allResults.playlists.isNotEmpty() ||
                searchResults.isNotEmpty()
            }
            SearchCategory.ARTISTS -> artistResults.isNotEmpty()
            else -> searchResults.isNotEmpty()
        }

        val emptyMessage = when (selectedCategory) {
            SearchCategory.ALL -> "No results found for \"$query\""
            SearchCategory.SONGS -> "No songs found for \"$query\""
            SearchCategory.VIDEOS -> "No videos found for \"$query\""
            SearchCategory.ALBUMS -> "No albums found for \"$query\""
            SearchCategory.ARTISTS -> "No artists found for \"$query\""
            SearchCategory.PLAYLISTS -> "No playlists found for \"$query\""
        }

        val activePage = uiState.pages[selectedCategory]
        val shouldLoadMore by remember(selectedCategory, activePage) {
            derivedStateOf {
                if (selectedCategory == SearchCategory.ALL || selectedCategory == SearchCategory.ARTISTS) {
                    false
                } else {
                    val page = activePage
                    if (page == null || page.isLoadingMore || !page.hasMore) {
                        false
                    } else {
                        val info = listState.layoutInfo
                        val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
                        info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 3
                    }
                }
            }
        }
        LaunchedEffect(shouldLoadMore, selectedCategory) {
            if (shouldLoadMore) {
                viewModel.loadMore(selectedCategory)
            }
        }

        // Scrollable Content
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = LayoutTokens.ListBottomPaddingWithMiniPlayer),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (query.trim().length >= 2 && !isLoading && didYouMean != null) {
                item(key = "did_you_mean_banner") {
                    DidYouMeanBanner(
                        state = didYouMean,
                        autoCorrectEnabled = autoCorrectEnabled,
                        onApply = viewModel::applyCorrection,
                        onDismiss = viewModel::dismissDidYouMean
                    )
                }
            }
            if (query.trim().length >= 2 && !isLoading && softWarn != null && hasActiveResults) {
                item(key = "soft_warn_banner") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = softWarn ?: "",
                            color = MutedGrey,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        androidx.compose.material3.IconButton(
                            onClick = viewModel::dismissSoftWarn,
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss warning",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
            when {
                // 1. Loading Skeleton State
                isLoading -> {
                    item(key = "search_skeleton") {
                        SongListSkeleton(
                            count = 6,
                            circular = selectedCategory == SearchCategory.ARTISTS
                        )
                    }
                }

                // 3. Empty / Under-Min-Length Query State (Show Recent Searches or Placeholder)
                query.trim().length < 2 -> {
                    if (recentSearches.isNotEmpty()) {
                        item(key = "recent_searches_header") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Recent Searches",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Clear",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color(0xFFFA2D48),
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(percent = 50))
                                        .clickable { viewModel.clearHistory() }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        items(recentSearches, key = { "recent_${it.id}_${it.timestamp}" }) { item ->
                            RecentSearchRow(
                                item = item,
                                onClick = { viewModel.onHistoryItemClick(item) },
                                onRemove = { viewModel.removeHistoryItem(item) }
                            )
                        }
                    } else {
                        item(key = "empty_placeholder") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 120.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Search for songs, albums, or artists",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyLarge
                                )
                            }
                        }
                    }
                }

                // 3b. Pending debounced / in-flight query or active error banner: avoid premature/contradictory empty state
                (isQueryPending || error != null) && !hasActiveResults -> Unit

                // 4. Results Empty State
                !hasActiveResults -> {
                    item(key = "no_results") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = if (blockedCount > 0 && didYouMean != null) 32.dp else 100.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (blockedCount > 0 && didYouMean != null) {
                                    "$blockedCount results hidden due to low relevance. Tap the suggestion above to search again."
                                } else {
                                    emptyMessage
                                },
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                    }
                }

                // 5. Results Available: Categorized View for ALL
                selectedCategory == SearchCategory.ALL -> {
                    // 1. Songs (compact vertical list matching YouTube Music)
                    if (allResults.songs.isNotEmpty()) {
                        item(key = "header_songs") {
                            SectionHeader(
                                title = "Songs",
                                onSeeAllClick = { viewModel.onCategorySelect(SearchCategory.SONGS) },
                                horizontalPadding = 0.dp
                            )
                        }
                        itemsIndexed(allResults.songs.take(4), key = { _, it -> "all_song_${it.id}" }) { index, track ->
                            val isTrackPlaying = isPlaying && currentPlayingId == track.id
                            com.mue.core.design.BitChordTrackRow(
                                title = track.title,
                                artist = track.artist,
                                artworkUrl = track.artworkUrl,
                                index = index,
                                isPlaying = isTrackPlaying,
                                onPlay = { onTrackClick(track) },
                                onOverflow = { onShowTrackMenu(track) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        item(key = "spacer_after_songs") {
                            Spacer(modifier = Modifier.height(10.dp))
                        }
                    }

                    // 2. Videos Carousel
                    if (showVideos && allResults.videos.isNotEmpty()) {
                        item(key = "header_videos") {
                            SectionHeader(
                                title = "Videos",
                                onSeeAllClick = { viewModel.onCategorySelect(SearchCategory.VIDEOS) },
                                horizontalPadding = 0.dp
                            )
                        }
                        item(key = "carousel_videos") {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                items(allResults.videos.take(10), key = { "video_${it.id}" }) { video ->
                                    VideoCarouselCard(
                                        title = video.title,
                                        channelName = video.artist,
                                        thumbnailUrl = video.artworkUrl,
                                        durationMs = video.durationMs,
                                        onClick = { onTrackClick(video) },
                                        width = 160.dp
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }

                    // 3. Albums List (YTM-style)
                    if (allResults.albums.isNotEmpty()) {
                        item(key = "header_albums") {
                            SectionHeader(
                                title = "Albums",
                                onSeeAllClick = { viewModel.onCategorySelect(SearchCategory.ALBUMS) },
                                horizontalPadding = 0.dp
                            )
                        }
                        items(allResults.albums.take(5), key = { "album_${it.id ?: it.title}" }) { album ->
                            val rawTitle = album.title ?: album.name ?: "Album"
                            val typeUpper = (album.type ?: if (rawTitle.contains("EP", ignoreCase = true)) "EP" else null)?.uppercase()
                            val albumSubtitle = when {
                                album.year != null && typeUpper != null -> "${album.year} • $typeUpper"
                                album.year != null -> "${album.year}"
                                !album.subtitle.isNullOrBlank() && typeUpper != null -> "${album.subtitle} • $typeUpper"
                                else -> album.subtitle ?: "Album"
                            }
                            SearchEntityRow(
                                artworkUrl = album.artworkUrl,
                                title = rawTitle,
                                subtitle = albumSubtitle,
                                chip = typeUpper,
                                onClick = {
                                    val albumId = album.id ?: ""
                                    viewModel.recordEntityClick("album", albumId, rawTitle, albumSubtitle, album.artworkUrl)
                                    val title = android.net.Uri.encode(rawTitle)
                                    val art = android.net.Uri.encode(album.artworkUrl ?: "")
                                    val artist = android.net.Uri.encode(album.subtitle ?: "")
                                    val type = if (rawTitle.contains("EP", ignoreCase = true)) "ep" else "album"
                                    onNavigateToAlbum("album/$albumId?title=$title&art=$art&artist=$artist&type=$type")
                                }
                            )
                        }
                        item(key = "spacer_after_albums") {
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }

                    // 4. Artists Carousel
                    if (allResults.artists.isNotEmpty()) {
                        item(key = "header_artists") {
                            SectionHeader(
                                title = "Artists",
                                onSeeAllClick = { viewModel.onCategorySelect(SearchCategory.ARTISTS) },
                                horizontalPadding = 0.dp
                            )
                        }
                        item(key = "carousel_artists") {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                items(allResults.artists.take(10), key = { "artist_${it.id}" }) { artist ->
                                    ArtistCircleCard(
                                        name = artist.name,
                                        imageUrl = artist.artworkUrl,
                                        role = artist.subscribers ?: "Artist",
                                        onClick = {
                                            viewModel.recordEntityClick(
                                                "artist",
                                                artist.id,
                                                artist.name,
                                                artist.subscribers ?: "Artist",
                                                artist.artworkUrl
                                            )
                                            val name = android.net.Uri.encode(artist.name)
                                            val subs = artist.subscribers?.let { android.net.Uri.encode(it) } ?: ""
                                            val art = artist.artworkUrl?.let { android.net.Uri.encode(it) } ?: ""
                                            val route = "artist/${artist.id}?name=$name&subs=$subs&art=$art"
                                            onNavigateToArtist(route)
                                        },
                                        modifier = Modifier.width(110.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }

                    // 5. Playlists List (YTM-style)
                    if (allResults.playlists.isNotEmpty()) {
                        item(key = "header_playlists") {
                            SectionHeader(
                                title = "Playlists",
                                onSeeAllClick = { viewModel.onCategorySelect(SearchCategory.PLAYLISTS) },
                                horizontalPadding = 0.dp
                            )
                        }
                        items(allResults.playlists.take(5), key = { "playlist_${it.id ?: it.title}" }) { playlist ->
                            val rawTitle = playlist.title ?: playlist.name ?: "Playlist"
                            val rawAuthor = playlist.subtitle ?: playlist.author ?: "Community Playlist"
                            val rawArt = playlist.artworkUrl ?: playlist.thumbnail
                            SearchEntityRow(
                                artworkUrl = rawArt,
                                title = rawTitle,
                                subtitle = rawAuthor,
                                onClick = {
                                    val playlistId = playlist.id ?: ""
                                    viewModel.recordEntityClick("playlist", playlistId, rawTitle, rawAuthor.ifBlank { "Playlist" }, rawArt)
                                    val title = android.net.Uri.encode(rawTitle)
                                    val art = android.net.Uri.encode(rawArt ?: "")
                                    val author = android.net.Uri.encode(playlist.subtitle ?: playlist.author ?: "")
                                    onNavigateToPlaylist("playlist/$playlistId?title=$title&art=$art&author=$author")
                                }
                            )
                        }
                        item(key = "spacer_after_playlists") {
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }
                }

                // 6. Results Available: Dedicated View for SONGS
                selectedCategory == SearchCategory.SONGS -> {
                    itemsIndexed(searchResults, key = { _, it -> "${it.id}_${it.provider.name}" }) { index, track ->
                        val isTrackPlaying = isPlaying && currentPlayingId == track.id
                        com.mue.core.design.BitChordTrackRow(
                            title = track.title,
                            artist = track.artist,
                            artworkUrl = track.artworkUrl,
                            index = index,
                            isPlaying = isTrackPlaying,
                            onPlay = { onTrackClick(track) },
                            onOverflow = { onShowTrackMenu(track) }
                        )
                        HorizontalDivider(
                            color = Color.White.copy(alpha = 0.08f),
                            thickness = 0.5.dp,
                            modifier = Modifier.padding(start = 66.dp)
                        )
                    }
                }

                // 7. Results Available: Dedicated View for VIDEOS
                selectedCategory == SearchCategory.VIDEOS && showVideos -> {
                    itemsIndexed(
                        items = searchResults,
                        key = { _, it -> "${it.id}_${it.provider.name}" }
                    ) { index, track ->
                        VideoListRow(
                            title = track.title,
                            channelName = track.artist,
                            thumbnailUrl = track.artworkUrl,
                            durationMs = track.durationMs,
                            onClick = { onTrackClick(track) },
                            onMoreClick = null,
                            showDivider = index < searchResults.lastIndex
                        )
                    }
                }

                // 8. Results Available: Dedicated View for ALBUMS
                selectedCategory == SearchCategory.ALBUMS -> {
                    items(searchResults, key = { "albums_row_${it.id}" }) { albumTrack ->
                        val typeUpper = (albumTrack.type ?: if (albumTrack.title.contains("EP", ignoreCase = true)) "EP" else "ALBUM").uppercase()
                        val albumSubtitle = albumTrack.year?.let { "$it • $typeUpper" } ?: albumTrack.artist.ifBlank { "Album" }
                        SearchEntityRow(
                            artworkUrl = albumTrack.artworkUrl,
                            title = albumTrack.title,
                            subtitle = albumSubtitle,
                            chip = typeUpper,
                            onClick = {
                                val albumId = albumTrack.id
                                viewModel.recordEntityClick("album", albumId, albumTrack.title, albumTrack.artist, albumTrack.artworkUrl)
                                val title = android.net.Uri.encode(albumTrack.title)
                                val art = android.net.Uri.encode(albumTrack.artworkUrl ?: "")
                                val artist = android.net.Uri.encode(albumTrack.artist)
                                val type = if (albumTrack.title.contains("EP", ignoreCase = true)) "ep" else "album"
                                onNavigateToAlbum("album/$albumId?title=$title&art=$art&artist=$artist&type=$type")
                            }
                        )
                    }
                }

                // 9. Results Available: Dedicated View for PLAYLISTS
                selectedCategory == SearchCategory.PLAYLISTS -> {
                    items(searchResults, key = { "playlists_row_${it.id}" }) { playlistTrack ->
                        SearchEntityRow(
                            artworkUrl = playlistTrack.artworkUrl,
                            title = playlistTrack.title,
                            subtitle = playlistTrack.artist.ifBlank { "Community Playlist" },
                            onClick = {
                                val playlistId = playlistTrack.id
                                viewModel.recordEntityClick("playlist", playlistId, playlistTrack.title, playlistTrack.artist, playlistTrack.artworkUrl)
                                val title = android.net.Uri.encode(playlistTrack.title)
                                val art = android.net.Uri.encode(playlistTrack.artworkUrl ?: "")
                                val author = android.net.Uri.encode(playlistTrack.artist)
                                onNavigateToPlaylist("playlist/$playlistId?title=$title&art=$art&author=$author")
                            }
                        )
                    }
                }

                // 10. Results Available: Dedicated View for ARTISTS
                selectedCategory == SearchCategory.ARTISTS -> {
                    items(artistResults, key = { it.id }) { artist ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .applePressEffect()
                                .clickable {
                                    viewModel.recordEntityClick(
                                        "artist",
                                        artist.id,
                                        artist.name,
                                        artist.subscribers ?: "Artist",
                                        artist.artworkUrl
                                    )
                                    val name = android.net.Uri.encode(artist.name)
                                    val subs = artist.subscribers?.let { android.net.Uri.encode(it) } ?: ""
                                    val art = artist.artworkUrl?.let { android.net.Uri.encode(it) } ?: ""
                                    val route = "artist/${artist.id}?name=$name&subs=$subs&art=$art"
                                    onNavigateToArtist(route)
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(CircleShape)
                                    .background(DarkGrey),
                                contentAlignment = Alignment.Center
                            ) {
                                if (!artist.artworkUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(LocalContext.current)
                                            .data(artist.artworkUrl)
                                            .size(96, 96)
                                            .crossfade(false)
                                            .allowHardware(true)
                                            .build(),
                                        contentDescription = artist.name,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.Person,
                                        contentDescription = artist.name,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = artist.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val subCount = artist.subscribers
                                Text(
                                    text = if (!subCount.isNullOrBlank()) subCount else "Artist",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        HorizontalDivider(
                            color = Color.White.copy(alpha = 0.08f),
                            thickness = 0.5.dp,
                            modifier = Modifier.padding(start = 66.dp)
                        )
                    }
                }
            }
            if (selectedCategory != SearchCategory.ALL && selectedCategory != SearchCategory.ARTISTS) {
                val page = uiState.pages[selectedCategory]
                if (page?.isLoadingMore == true) {
                    item(key = "pagination_loader") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                } else if (page?.errorPage == true) {
                    item(key = "pagination_retry") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            TextButton(onClick = { viewModel.loadMore(selectedCategory) }) {
                                Text("Retry")
                            }
                        }
                    }
                }
            }
        }
}
