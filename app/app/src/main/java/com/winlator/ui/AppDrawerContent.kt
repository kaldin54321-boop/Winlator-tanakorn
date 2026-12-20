package com.winlator.ui

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.winlator.R

private data class DrawerEntry(
    val id: Int,
    @StringRes val label: Int,
    val icon: ImageVector,
)

private val libraryEntries = listOf(
    DrawerEntry(R.id.menu_item_homepage, R.string.home, Icons.Filled.Home),
    DrawerEntry(R.id.menu_item_shortcuts, R.string.shortcuts, Icons.AutoMirrored.Filled.OpenInNew),
    DrawerEntry(R.id.menu_item_stores, R.string.game_stores, Icons.Filled.Storefront),
    DrawerEntry(R.id.menu_item_containers, R.string.containers, Icons.Filled.FolderOpen),
)

private val toolEntries = listOf(
    DrawerEntry(R.id.menu_item_contents, R.string.contents_manager, Icons.Filled.Inventory2),
    DrawerEntry(R.id.menu_item_input_controls, R.string.input_controls, Icons.Filled.SportsEsports),
    DrawerEntry(R.id.menu_item_saves, R.string.save_game_manager, Icons.Filled.Save),
    DrawerEntry(R.id.menu_item_box64_rc, R.string.box64_rc_file, Icons.Filled.Memory),
    DrawerEntry(R.id.menu_item_device, R.string.device, Icons.Filled.Smartphone),
    DrawerEntry(R.id.menu_item_social_hub, R.string.social_hub, Icons.Filled.Public),
    DrawerEntry(R.id.menu_item_appearance, R.string.theme, Icons.Filled.Palette),
)

private val systemEntries = listOf(
    DrawerEntry(R.id.menu_item_settings, R.string.settings, Icons.Filled.Settings),
)

@Composable
fun AppDrawerContent(
    selectedMenuId: Int,
    storage: StorageSnapshot,
    onSelect: (Int) -> Unit,
    onAbout: () -> Unit,
    focusRequest: Int = 0,
) {
    val focusRequesters = remember { mutableMapOf<Int, FocusRequester>() }

    // The controller opens the drawer with START / the hamburger; put focus on
    // the current section (or the first row) so D-pad navigation starts there.
    LaunchedEffect(focusRequest) {
        if (focusRequest > 0) {
            val requester = focusRequesters[selectedMenuId] ?: focusRequesters.values.firstOrNull()
            requester?.requestFocus()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(300.dp)
            .background(MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp),
        ) {
            SectionHeader(R.string.drawer_library)
            libraryEntries.forEach { DrawerItem(it, selectedMenuId, onSelect, focusRequesters) }
            SectionDivider()
            SectionHeader(R.string.drawer_tools)
            toolEntries.forEach { DrawerItem(it, selectedMenuId, onSelect, focusRequesters) }
            SectionDivider()
            SectionHeader(R.string.drawer_system)
            systemEntries.forEach { DrawerItem(it, selectedMenuId, onSelect, focusRequesters) }
            DrawerRow(
                label = stringResource(R.string.about),
                icon = Icons.Filled.Info,
                selected = false,
                onClick = onAbout,
                focusRequester = focusRequesters.getOrPut(R.id.menu_item_about) { FocusRequester() },
            )
            Spacer(Modifier.height(12.dp))
        }

        StorageFooter(storage)
    }
}

@Composable
private fun SectionHeader(@StringRes title: Int) {
    Text(
        text = stringResource(title).uppercase(),
        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.2.sp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun SectionDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

@Composable
private fun DrawerItem(
    entry: DrawerEntry,
    selectedMenuId: Int,
    onSelect: (Int) -> Unit,
    focusRequesters: MutableMap<Int, FocusRequester>,
) {
    DrawerRow(
        label = stringResource(entry.label),
        icon = entry.icon,
        selected = selectedMenuId == entry.id,
        onClick = { onSelect(entry.id) },
        focusRequester = focusRequesters.getOrPut(entry.id) { FocusRequester() },
    )
}

@Composable
private fun DrawerRow(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    focusRequester: FocusRequester,
) {
    val accent = MaterialTheme.colorScheme.primary
    val background = if (selected) accent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surface
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .focusRequester(focusRequester)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun StorageFooter(storage: StorageSnapshot) {
    val context = LocalContext.current
    val usedText = Formatter.formatFileSize(context, storage.usedBytes)
    val totalText = Formatter.formatFileSize(context, storage.totalBytes)
    val progress = (storage.usedPercent / 100f).coerceIn(0f, 1f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.device_storage),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "${storage.usedPercent}%",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "$usedText / $totalText",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
