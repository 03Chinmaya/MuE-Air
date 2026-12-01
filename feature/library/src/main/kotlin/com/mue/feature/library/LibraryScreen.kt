package com.mue.feature.library

import androidx.activity.compose.BackHandler
import com.mue.core.design.LayoutTokens
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.mue.core.design.GlassDialog
import com.mue.core.design.HeroCard
import com.mue.core.design.ListRow
import com.mue.core.design.LocalHazeState
import com.mue.core.design.MutedGrey
import com.mue.core.design.PureBlack
import com.mue.core.design.PureWhite
import com.mue.core.design.SfIcons
import com.mue.core.design.SystemAccentBlue
import com.mue.core.design.applePressEffect
import com.mue.core.design.liquidGlass
import com.mue.core.design.settingsRadioButtonColors
import dev.chrisbanes.haze.HazeState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    hazeState: HazeState? = LocalHazeState.current,
    onOpenProfile: () -> Unit = {},
    onNavigate: (String) -> Unit = {},
    viewModel: LibraryViewModel = hiltViewModel()
) {
    var showSortFilterSheet by remember { mutableStateOf(false) }
    var selectedFilter by remember { mutableStateOf("All") }

    val sortSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val listState = rememberLazyListState()
    val reselectFlow = com.mue.core.design.LocalTabReselectFlow.current

    androidx.compose.runtime.LaunchedEffect(reselectFlow) {
        reselectFlow?.collect { route ->
            if (route == "library") {
                if (listState.firstVisibleItemIndex != 0) {
                    listState.animateScrollToItem(0)
                } else {
                    viewModel.refresh()
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Quick Filter Bar: Chips & View/Filter Actions
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val filterOptions = listOf("All", "Liked", "Recent", "Downloaded")
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f, fill = false)
            ) {
                items(filterOptions.size) { index ->
                    val filter = filterOptions[index]
                    val isSelected = selectedFilter == filter
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.onBackground
                                else MaterialTheme.colorScheme.surfaceVariant
                            )
                            .clickable { selectedFilter = filter }
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = filter,
                            color = if (isSelected) MaterialTheme.colorScheme.background
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        )
                    }
                }
            }

            // Quick Filter Button: Sort/Filter Sheet (list-only collections)
            IconButton(
                onClick = { showSortFilterSheet = true },
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = SfIcons.Filter,
                    contentDescription = "Sort & Filter",
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // Main Library Scrolling Content (List View Only)
        LibraryErrorBannerSlot(viewModel = viewModel)
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = LayoutTokens.ListBottomPaddingWithMiniPlayer),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            item(key = "list_hero_row") {
                LibraryHeroRowSlot(
                    viewModel = viewModel,
                    selectedFilter = selectedFilter,
                    hazeState = hazeState,
                    onNavigate = onNavigate,
                    extraBottomSpace = true
                )
            }

            item(key = "row_playlists") {
                val playlistsCount by viewModel.playlistsCount.collectAsStateWithLifecycle()
                ListRow(
                    title = "Playlists",
                    subtitle = "$playlistsCount personal & imported mixes",
                    leadingIcon = SfIcons.Playlists,
                    onClick = { onNavigate("library/playlists") }
                )
            }

            item(key = "row_local_files") {
                ListRow(
                    title = "Local Files",
                    subtitle = "Tracks on device storage",
                    leadingIcon = SfIcons.Library,
                    onClick = { onNavigate("library/local_files") }
                )
            }

            item(key = "row_import_playlists") {
                ListRow(
                    title = "Import Playlists",
                    subtitle = "Spotify / YouTube",
                    leadingIcon = Icons.AutoMirrored.Filled.PlaylistAdd,
                    onClick = { onNavigate("import_playlists") }
                )
            }

            item(key = "row_cached_songs") {
                val cachedCount by viewModel.cachedSongsCount.collectAsStateWithLifecycle()
                ListRow(
                    title = "Cached Songs",
                    subtitle = "$cachedCount cached",
                    leadingIcon = Icons.Rounded.CloudDone,
                    onClick = { onNavigate("library/cached") }
                )
            }
        }
        }

    // Sort & Filter Bottom Sheet
    if (showSortFilterSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSortFilterSheet = false },
            sheetState = sortSheetState,
            containerColor = Color.Transparent,
            contentColor = PureWhite,
            dragHandle = {
                Box(
                    modifier = Modifier
                        .padding(vertical = 10.dp)
                        .width(36.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MutedGrey.copy(alpha = 0.4f))
                )
            }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(
                        hazeState = LocalHazeState.current,
                        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
                    )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = "Sort & Filter",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Black,
                        color = PureWhite
                    )
                    Text(
                        text = "Customize your library display and ordering.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedGrey,
                        modifier = Modifier.padding(top = 4.dp, bottom = 16.dp)
                    )

                    // Filter Options
                    Text(
                        text = "FILTER",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MutedGrey,
                        letterSpacing = 1.sp,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("All", "Liked", "Recent", "Downloaded").forEach { opt ->
                            val isOptSelected = selectedFilter == opt
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (isOptSelected) PureWhite else PureWhite.copy(alpha = 0.08f))
                                    .clickable { selectedFilter = opt }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = opt,
                                    color = if (isOptSelected) PureBlack else PureWhite,
                                    fontWeight = if (isOptSelected) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }

                    // Sort By
                    Text(
                        text = "SORT BY",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MutedGrey,
                        letterSpacing = 1.sp,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                    val librarySortOrder by viewModel.librarySortOrder.collectAsStateWithLifecycle()
                    val sortOptions = listOf("Recently Added", "A-Z", "Most Played", "Recently Played")
                    sortOptions.forEach { option ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    viewModel.setLibrarySortOrder(option)
                                    showSortFilterSheet = false
                                }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = librarySortOrder == option,
                                onClick = {
                                    viewModel.setLibrarySortOrder(option)
                                    showSortFilterSheet = false
                                },
                                colors = settingsRadioButtonColors()
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = option,
                                style = MaterialTheme.typography.bodyLarge,
                                color = PureWhite,
                                fontWeight = if (librarySortOrder == option) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(28.dp))
                }
            }
        }
    }
}

@Composable
private fun LibraryErrorBannerSlot(viewModel: LibraryViewModel) {
    val libraryError by viewModel.error.collectAsStateWithLifecycle()
    if (!libraryError.isNullOrBlank()) {
        Text(
            text = libraryError!!,
            color = com.mue.core.design.AccentRed,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun LibraryHeroRowSlot(
    viewModel: LibraryViewModel,
    selectedFilter: String,
    hazeState: HazeState?,
    onNavigate: (String) -> Unit,
    extraBottomSpace: Boolean = false
) {
    val stats by viewModel.heroStats.collectAsStateWithLifecycle()
    Column {
        val heroWidth = if (selectedFilter != "All") 260.dp else 220.dp
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 4.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (selectedFilter == "All" || selectedFilter == "Recent") {
                item(key = "hero_history") {
                    HeroCard(
                        title = "Recently Played",
                        count = "${stats.historyCount} tracks",
                        icon = SfIcons.History,
                        artworkPreviews = stats.historyArtworks,
                        backdropArtworkUrl = stats.historyArtworks.firstOrNull(),
                        onClick = { onNavigate("library/history") },
                        modifier = Modifier.width(heroWidth).height(145.dp),
                        hazeState = hazeState
                    )
                }
            }
            if (selectedFilter == "All" || selectedFilter == "Liked") {
                item(key = "hero_liked") {
                    HeroCard(
                        title = "Liked Songs",
                        count = "${stats.likedCount} songs",
                        icon = SfIcons.Favorite,
                        artworkPreviews = stats.likedArtworks,
                        backdropArtworkUrl = stats.likedArtworks.firstOrNull(),
                        onClick = { onNavigate("library/liked") },
                        modifier = Modifier.width(heroWidth).height(145.dp),
                        hazeState = hazeState
                    )
                }
            }
            if (selectedFilter == "All" || selectedFilter == "Downloaded") {
                item(key = "hero_downloads") {
                    HeroCard(
                        title = "Downloads",
                        count = "${stats.downloadsCount} tracks",
                        icon = SfIcons.Download,
                        artworkPreviews = stats.downloadedArtworks,
                        backdropArtworkUrl = stats.downloadedArtworks.firstOrNull(),
                        onClick = { onNavigate("library/downloads") },
                        modifier = Modifier.width(heroWidth).height(145.dp),
                        hazeState = hazeState
                    )
                }
                item(key = "hero_cached") {
                    HeroCard(
                        title = "Cached Songs",
                        count = "${stats.cachedCount} cached",
                        icon = Icons.Rounded.CloudDone,
                        artworkPreviews = stats.cachedArtworks,
                        backdropArtworkUrl = stats.cachedArtworks.firstOrNull(),
                        onClick = { onNavigate("library/cached") },
                        modifier = Modifier.width(heroWidth).height(145.dp),
                        hazeState = hazeState
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = "COLLECTIONS",
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Black
            ),
            color = MaterialTheme.colorScheme.onBackground,
            letterSpacing = 1.2.sp
        )
        if (extraBottomSpace) {
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}
