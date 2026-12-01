package com.afalphy.music.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.afalphy.music.model.SongSortOption
import com.afalphy.music.ui.theme.AppleMusicRed

@Composable
fun SongSortDropdownMenu(
    expanded: Boolean,
    currentOption: SongSortOption,
    sortAscending: Boolean,
    onDismiss: () -> Unit,
    onSelectSort: (SongSortOption, Boolean) -> Unit
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss
    ) {
        Text(
            text = "Sort By",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
        )
        SongSortOption.entries.forEach { option ->
            val isSelected = option == currentOption
            DropdownMenuItem(
                text = {
                    Text(
                        text = option.title,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) AppleMusicRed else MaterialTheme.colorScheme.onSurface
                    )
                },
                trailingIcon = if (isSelected) {
                    {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Selected",
                            tint = AppleMusicRed,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else null,
                onClick = {
                    if (option != currentOption) {
                        val newAscending = option.nextAscendingAfterSwitchingFrom(currentOption, sortAscending)
                        onSelectSort(option, newAscending)
                    }
                    onDismiss()
                }
            )
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

        Text(
            text = "Order",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
        )
        OrderMenuItem(
            label = "Ascending",
            icon = Icons.Default.ArrowUpward,
            selected = sortAscending,
            onClick = {
                if (!sortAscending) {
                    onSelectSort(currentOption, true)
                }
                onDismiss()
            }
        )
        OrderMenuItem(
            label = "Descending",
            icon = Icons.Default.ArrowDownward,
            selected = !sortAscending,
            onClick = {
                if (sortAscending) {
                    onSelectSort(currentOption, false)
                }
                onDismiss()
            }
        )
    }
}

@Composable
private fun OrderMenuItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    DropdownMenuItem(
        text = {
            Text(
                text = label,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) AppleMusicRed else MaterialTheme.colorScheme.onSurface
            )
        },
        trailingIcon = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) AppleMusicRed else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Box(
                    modifier = Modifier.size(18.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (selected) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Selected",
                            tint = AppleMusicRed,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        },
        onClick = onClick
    )
}
