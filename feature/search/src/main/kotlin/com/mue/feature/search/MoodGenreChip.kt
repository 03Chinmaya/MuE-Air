package com.mue.feature.search

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mue.core.design.MutedGrey
import com.mue.core.design.PureWhite
import com.mue.core.providers.MoodGenreCatalog
import com.mue.core.providers.MoodGenreItem

@Composable
fun MoodGenreChip(
    selected: MoodGenreItem?,
    catalog: MoodGenreCatalog?,
    onSelect: (MoodGenreItem?) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val isActive = selected != null
    val labelText = selected?.label ?: "Mood / Genre"

    Box(modifier = modifier) {
        FilterChip(
            selected = isActive,
            onClick = { expanded = true },
            label = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = labelText,
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    if (isActive) {
                        IconButton(
                            onClick = { onSelect(null) },
                            modifier = Modifier.size(18.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear mood or genre filter",
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            },
            colors = FilterChipDefaults.filterChipColors(
                containerColor = Color(0xFF1C1C1E),
                labelColor = PureWhite,
                selectedContainerColor = Color.White.copy(alpha = 0.22f),
                selectedLabelColor = PureWhite
            ),
            border = null,
            modifier = Modifier.semantics {
                contentDescription = "Filter by mood or genre, currently ${selected?.label ?: "Off"}"
            }
        )

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            if (catalog == null) {
                DropdownMenuItem(
                    text = { Text("Loading…", color = MutedGrey) },
                    enabled = false,
                    onClick = {}
                )
            } else {
                DropdownMenuItem(
                    text = { Text("Off", color = MutedGrey) },
                    onClick = {
                        expanded = false
                        onSelect(null)
                    }
                )
                if (catalog.moods.isNotEmpty()) {
                    DropdownMenuItem(
                        text = { Text("Moods", color = MutedGrey, fontWeight = FontWeight.SemiBold) },
                        enabled = false,
                        onClick = {}
                    )
                    catalog.moods.forEach { item ->
                        DropdownMenuItem(
                            text = { Text(item.label, color = PureWhite) },
                            onClick = {
                                expanded = false
                                onSelect(item)
                            }
                        )
                    }
                }
                if (catalog.genres.isNotEmpty()) {
                    DropdownMenuItem(
                        text = { Text("Genres", color = MutedGrey, fontWeight = FontWeight.SemiBold) },
                        enabled = false,
                        onClick = {}
                    )
                    catalog.genres.forEach { item ->
                        DropdownMenuItem(
                            text = { Text(item.label, color = PureWhite) },
                            onClick = {
                                expanded = false
                                onSelect(item)
                            }
                        )
                    }
                }
            }
        }
    }
}
