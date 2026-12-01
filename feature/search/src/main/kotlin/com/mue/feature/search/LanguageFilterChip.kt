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
import androidx.compose.ui.unit.dp
import com.mue.core.design.MutedGrey
import com.mue.core.design.PureWhite
import com.mue.core.providers.LanguageFilter
import com.mue.core.providers.LanguageTag

@Composable
fun LanguageFilterChip(
    selected: LanguageFilter,
    onSelect: (LanguageFilter) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val isActive = selected != LanguageFilter.None
    val labelText = if (isActive) selected.displayName() else "Language"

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
                            onClick = { onSelect(LanguageFilter.None) },
                            modifier = Modifier.size(18.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear language filter",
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
                contentDescription = "Filter by language, currently ${selected.displayName()}"
            }
        )

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            DropdownMenuItem(
                text = { Text("Any", color = PureWhite) },
                onClick = {
                    expanded = false
                    onSelect(LanguageFilter.Any)
                }
            )
            DropdownMenuItem(
                text = { Text("Off", color = MutedGrey) },
                onClick = {
                    expanded = false
                    onSelect(LanguageFilter.None)
                }
            )
            LanguageTag.selectableTags.forEach { tag ->
                DropdownMenuItem(
                    text = { Text(tag.displayName, color = PureWhite) },
                    onClick = {
                        expanded = false
                        onSelect(LanguageFilter.Specific(tag))
                    }
                )
            }
        }
    }
}
