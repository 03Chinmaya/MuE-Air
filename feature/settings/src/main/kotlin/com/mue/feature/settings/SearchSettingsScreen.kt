package com.mue.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mue.core.design.GlassSwitchRow
import com.mue.core.design.SettingsSection

@Composable
fun SearchSettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val searchAutoCorrect by viewModel.searchAutoCorrect.collectAsStateWithLifecycle()
    val searchBlockLowRelevance by viewModel.searchBlockLowRelevance.collectAsStateWithLifecycle()
    val searchLanguageFilter by viewModel.searchLanguageFilter.collectAsStateWithLifecycle()
    val searchMoodGenreFilter by viewModel.searchMoodGenreFilter.collectAsStateWithLifecycle()
    val moodGenreCatalog by viewModel.moodGenreCatalog.collectAsStateWithLifecycle()
    val searchShowVideos by viewModel.searchShowVideos.collectAsStateWithLifecycle()

    var showLanguageMenu by remember { mutableStateOf(false) }
    var showMoodGenreMenu by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.refreshMoodGenreCatalog()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        SubScreenHeader(title = "Search Settings", onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 24.dp)
        ) {
            SettingsSection("SEARCH") {
                GlassSwitchRow(
                    title = "Auto-correct search",
                    subtitle = "Show Did you mean banner; never silently rewrites",
                    checked = searchAutoCorrect,
                    onCheckedChange = viewModel::setSearchAutoCorrect
                )
                GlassSwitchRow(
                    title = "Block low-relevance results",
                    subtitle = "Hide results below 35% relevance when Did you mean fires",
                    checked = searchBlockLowRelevance,
                    onCheckedChange = viewModel::setSearchBlockLowRelevance
                )

                val langOptions = listOf(
                    "any" to "Any",
                    "" to "Off",
                    "hindi" to "Hindi",
                    "english" to "English",
                    "punjabi" to "Punjabi",
                    "tamil" to "Tamil",
                    "telugu" to "Telugu",
                    "kannada" to "Kannada",
                    "malayalam" to "Malayalam",
                    "bengali" to "Bengali",
                    "marathi" to "Marathi",
                    "gujarati" to "Gujarati",
                    "urdu" to "Urdu",
                    "spanish" to "Spanish",
                    "korean" to "Korean",
                    "japanese" to "Japanese"
                )
                val currentLangLabel = langOptions.firstOrNull { it.first == searchLanguageFilter.lowercase() }?.second ?: "Off"
                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showLanguageMenu = true }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Search language",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Filter results by detected language",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = currentLangLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    DropdownMenu(
                        expanded = showLanguageMenu,
                        onDismissRequest = { showLanguageMenu = false }
                    ) {
                        langOptions.forEach { (key, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = {
                                    showLanguageMenu = false
                                    viewModel.setSearchLanguageFilter(key)
                                }
                            )
                        }
                    }
                }

                val allMoodGenreItems = (moodGenreCatalog?.moods.orEmpty() + moodGenreCatalog?.genres.orEmpty())
                val currentMoodGenreLabel = if (searchMoodGenreFilter.isBlank()) {
                    "Off"
                } else {
                    allMoodGenreItems.firstOrNull { it.params == searchMoodGenreFilter }?.label ?: "Selected"
                }
                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                viewModel.refreshMoodGenreCatalog()
                                showMoodGenreMenu = true
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Search mood / genre",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Bias results toward a mood or genre",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = currentMoodGenreLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    DropdownMenu(
                        expanded = showMoodGenreMenu,
                        onDismissRequest = { showMoodGenreMenu = false }
                    ) {
                        val cat = moodGenreCatalog
                        if (cat == null) {
                            DropdownMenuItem(
                                text = { Text("Loading…") },
                                enabled = false,
                                onClick = {}
                            )
                        } else {
                            DropdownMenuItem(
                                text = { Text("Off") },
                                onClick = {
                                    showMoodGenreMenu = false
                                    viewModel.setSearchMoodGenreFilter("")
                                }
                            )
                            if (cat.moods.isNotEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("Moods", fontWeight = FontWeight.SemiBold) },
                                    enabled = false,
                                    onClick = {}
                                )
                                cat.moods.forEach { item ->
                                    DropdownMenuItem(
                                        text = { Text(item.label) },
                                        onClick = {
                                            showMoodGenreMenu = false
                                            viewModel.setSearchMoodGenreFilter(item.params)
                                        }
                                    )
                                }
                            }
                            if (cat.genres.isNotEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("Genres", fontWeight = FontWeight.SemiBold) },
                                    enabled = false,
                                    onClick = {}
                                )
                                cat.genres.forEach { item ->
                                    DropdownMenuItem(
                                        text = { Text(item.label) },
                                        onClick = {
                                            showMoodGenreMenu = false
                                            viewModel.setSearchMoodGenreFilter(item.params)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                GlassSwitchRow(
                    title = "Show Videos chip",
                    subtitle = "Adds a Videos filter to search results",
                    checked = searchShowVideos,
                    onCheckedChange = viewModel::setSearchShowVideos
                )
            }
        }
    }
}
