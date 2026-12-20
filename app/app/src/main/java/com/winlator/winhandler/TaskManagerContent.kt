package com.winlator.winhandler

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.winlator.R
import com.winlator.ui.theme.WinlatorTheme

/** One process row as displayed by the Compose UI. Produced by the existing
 *  WinHandler process enumeration in TaskManagerDialog (core untouched). */
class ProcessItem(
    val name: String,
    val pid: Int,
    val memory: String,
    val icon: Bitmap?,
    val processInfo: ProcessInfo,
)

/** Row actions, implemented by TaskManagerDialog using the original core. */
interface TaskManagerActions {
    fun onAffinity(item: ProcessItem)
    fun onBringToFront(item: ProcessItem)
    fun onEndProcess(item: ProcessItem)
}

/** Live UI state published by TaskManagerDialog's existing update core. */
class TaskManagerUiState {
    var cpuTitle by mutableStateOf("CPU")
    var cpuClock by mutableStateOf("")
    var cpuTemp by mutableStateOf("")
    var cpuDetails by mutableStateOf<List<String>>(emptyList())
    var memoryTitle by mutableStateOf("Memory")
    var memoryUsage by mutableStateOf("")
    var batteryTitle by mutableStateOf("Battery")
    var batteryPower by mutableStateOf("")
    var batteryTemp by mutableStateOf("")
    var batteryDetails by mutableStateOf<List<String>>(emptyList())
    var processes by mutableStateOf<List<ProcessItem>>(emptyList())
}

object TaskManagerContent {
    @JvmStatic
    fun initView(view: ComposeView, state: TaskManagerUiState, actions: TaskManagerActions) {
        view.setContent {
            // XServer task-manager dialog: no Christmas decoration.
            WinlatorTheme(christmasDecoration = false) {
                TaskManagerScreen(state, actions)
            }
        }
    }
}

@Composable
private fun TaskManagerScreen(state: TaskManagerUiState, actions: TaskManagerActions) {
    // Cap the content height to a share of the screen so the dialog itself
    // does not scroll: each pane scrolls independently (as in the legacy
    // layout), so the stat cards stay visible while browsing processes.
    val paneHeight = (LocalConfiguration.current.screenHeightDp * 0.55f).dp
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (maxWidth >= 560.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ProcessList(Modifier.weight(1f), state, actions, paneHeight - 36.dp)
                Column(
                    modifier = Modifier
                        .width(210.dp)
                        .height(paneHeight)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CpuCard(state)
                    MemoryCard(state)
                    BatteryCard(state)
                }
            }
        }
        else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CpuCard(state, Modifier.weight(1f))
                    MemoryCard(state, Modifier.weight(1f))
                    BatteryCard(state, Modifier.weight(1f))
                }
                ProcessList(Modifier.fillMaxWidth(), state, actions, paneHeight * 0.6f)
            }
        }
    }
}

@Composable
private fun CpuCard(state: TaskManagerUiState, modifier: Modifier = Modifier) {
    StatCard(
        modifier = modifier,
        title = state.cpuTitle,
        rows = listOf(
            R.drawable.icon_cpu to state.cpuClock,
            R.drawable.icon_temperature to state.cpuTemp,
        ),
        details = state.cpuDetails,
    )
}

@Composable
private fun MemoryCard(state: TaskManagerUiState, modifier: Modifier = Modifier) {
    StatCard(
        modifier = modifier,
        title = state.memoryTitle,
        rows = listOf(R.drawable.icon_memory to state.memoryUsage),
        details = emptyList(),
    )
}

@Composable
private fun BatteryCard(state: TaskManagerUiState, modifier: Modifier = Modifier) {
    StatCard(
        modifier = modifier,
        title = state.batteryTitle,
        rows = listOf(
            R.drawable.icon_power to state.batteryPower,
            R.drawable.icon_temperature to state.batteryTemp,
        ),
        details = state.batteryDetails,
    )
}

@Composable
private fun StatCard(
    modifier: Modifier = Modifier,
    title: String,
    rows: List<Pair<Int, String>>,
    details: List<String>,
) {
    val colors = MaterialTheme.colorScheme
    var menuExpanded by remember { mutableStateOf(false) }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Box(modifier = Modifier.padding(10.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = if (details.isNotEmpty()) 28.dp else 0.dp),
                )
                rows.forEach { (iconRes, value) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(iconRes),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(colors.onSurfaceVariant),
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = value,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (details.isNotEmpty()) {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(28.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    details.forEach { detail ->
                        DropdownMenuItem(
                            text = { Text(detail) },
                            onClick = { menuExpanded = false },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProcessList(modifier: Modifier, state: TaskManagerUiState, actions: TaskManagerActions, listHeight: Dp) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
        ) {
            Text(
                text = stringResource(R.string.processes),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = colors.onSurfaceVariant,
            )
            Spacer(Modifier.width(8.dp))
            Surface(shape = RoundedCornerShape(50), color = colors.primary.copy(alpha = 0.16f)) {
                Text(
                    text = state.processes.size.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.primary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
        if (state.processes.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 36.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.no_items_to_display),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        else {
            // Explicit remembered state: keeps the scroll position across the
            // once-per-second list refreshes (keyed items, same order).
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(listHeight),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(state.processes, key = { it.pid }) { item ->
                    ProcessRow(item, actions)
                }
            }
        }
    }
}

@Composable
private fun ProcessRow(item: ProcessItem, actions: TaskManagerActions) {
    val colors = MaterialTheme.colorScheme
    var menuExpanded by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = colors.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (item.icon != null) {
                    Image(
                        bitmap = item.icon.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                    )
                }
                else {
                    Image(
                        painter = painterResource(R.drawable.taskmgr_process),
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "PID ${item.pid}  •  ${item.memory}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant,
                    )
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.processor_affinity)) },
                        leadingIcon = {
                            Image(
                                painter = painterResource(R.drawable.icon_popup_menu_cpu),
                                contentDescription = null,
                                colorFilter = ColorFilter.tint(colors.primary),
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            actions.onAffinity(item)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.bring_to_front)) },
                        leadingIcon = {
                            Image(
                                painter = painterResource(R.drawable.icon_popup_menu_bring_to_front),
                                contentDescription = null,
                                colorFilter = ColorFilter.tint(colors.primary),
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            actions.onBringToFront(item)
                        },
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(R.string.end_process),
                                color = colors.error,
                            )
                        },
                        leadingIcon = {
                            Image(
                                painter = painterResource(R.drawable.icon_popup_menu_remove),
                                contentDescription = null,
                                colorFilter = ColorFilter.tint(colors.error),
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            actions.onEndProcess(item)
                        },
                    )
                }
            }
        }
    }
}
