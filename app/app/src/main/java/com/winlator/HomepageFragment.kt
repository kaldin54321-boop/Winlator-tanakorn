package com.winlator

import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.fragment.app.Fragment
import com.winlator.container.ContainerManager
import com.winlator.container.Shortcut
import com.winlator.ui.ControllerDialogKeys
import com.winlator.ui.MainUiState
import com.winlator.ui.theme.WinlatorTheme
import java.util.concurrent.Executors

private data class HomeAction(
    val menuId: Int,
    @StringRes val label: Int,
    val icon: ImageVector,
)

/** A container ranked by the most recent ``lastPlayed`` of its shortcuts
 *  (same signal as the recent-games shelf, but aggregated per container and
 *  without playtime). */
private data class LastUsedContainer(
    val id: Int,
    val name: String,
    val lastUsedMs: Long,
    val shortcutCount: Int,
    val lastGameName: String,
)

/** A shortcut that was launched at least once (``lastPlayed``/``playTimeMs`` are
 *  written by ``XServerDisplayActivity`` into the shortcut's Extra Data). */
private data class RecentGame(
    val name: String,
    val containerId: Int,
    val containerName: String,
    val shortcutPath: String,
    val lastPlayedMs: Long,
    val playTimeMs: Long,
    val cover: Bitmap?,
    val icon: Bitmap?,
)

private val homeActions = listOf(
    HomeAction(R.id.menu_item_containers, R.string.containers, Icons.Filled.FolderOpen),
    HomeAction(R.id.menu_item_shortcuts, R.string.shortcuts, Icons.AutoMirrored.Filled.OpenInNew),
    HomeAction(R.id.menu_item_stores, R.string.game_stores, Icons.Filled.Storefront),
    HomeAction(R.id.menu_item_contents, R.string.contents_manager, Icons.Filled.Inventory2),
    HomeAction(R.id.menu_item_input_controls, R.string.input_controls, Icons.Filled.SportsEsports),
    HomeAction(R.id.menu_item_saves, R.string.save_game_manager, Icons.Filled.Save),
    HomeAction(R.id.menu_item_box64_rc, R.string.box64_rc_file, Icons.Filled.Memory),
    HomeAction(R.id.menu_item_device, R.string.device, Icons.Filled.Smartphone),
    HomeAction(R.id.menu_item_social_hub, R.string.social_hub, Icons.Filled.Public),
    HomeAction(R.id.menu_item_appearance, R.string.theme, Icons.Filled.Palette),
    HomeAction(R.id.menu_item_settings, R.string.settings, Icons.Filled.Settings),
)

/**
 * App home screen (main-menu landing page), fully Compose and driven by the
 * live [WinlatorTheme] colour scheme like every other rebuilt screen.
 * Tapping a quick action routes through the same drawer navigation as the
 * main menu ([MainActivity.selectDrawerMenuItem]).
 */
class HomepageFragment : Fragment() {

    private val recentGamesState = mutableStateOf<List<RecentGame>>(emptyList())
    private val lastContainersState = mutableStateOf<List<LastUsedContainer>>(emptyList())

    // Container-shortcuts picker dialog: null = closed, else the shortcuts of
    // the selected container (covers are filled in asynchronously).
    private val containerShortcutsState = mutableStateOf<List<RecentGame>?>(null)
    private val selectedContainerNameState = mutableStateOf("")
    private var selectedContainerId = -1

    // Every shortcut from the last load, kept so the picker can list a
    // container's games without re-scanning the containers.
    @Volatile
    private var allShortcuts: List<Shortcut> = emptyList()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                WinlatorTheme {
                    HomepageScreen(
                        recentGames = recentGamesState.value,
                        lastContainers = lastContainersState.value,
                        containerShortcuts = containerShortcutsState.value,
                        selectedContainerName = selectedContainerNameState.value,
                        onOpenContainer = ::openContainerShortcuts,
                        onDismissContainerShortcuts = { containerShortcutsState.value = null },
                        onLaunchGame = { game ->
                            containerShortcutsState.value = null
                            launchRecentGame(game)
                        },
                        onNavigate = { menuId ->
                            (activity as? MainActivity)?.selectDrawerMenuItem(menuId)
                        },
                        onAbout = {
                            (activity as? MainActivity)?.showAboutDialog()
                        },
                    )
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        (activity as? AppCompatActivity)?.supportActionBar?.setTitle(R.string.home)
    }

    override fun onResume() {
        super.onResume()
        loadRecentGames()
    }

    /** Loads the most recently launched shortcuts (and the most recently used
     *  containers) off the main thread: constructing a Shortcut decodes its
     *  icon (and may extract one from the executable), so this must not run
     *  during composition. */
    private fun loadRecentGames() {
        if (!isAdded) return
        val context = requireContext()
        recentExecutor.execute {
            var recent: List<RecentGame> = emptyList()
            var containers: List<LastUsedContainer> = emptyList()
            try {
                val shortcuts = ContainerManager(context).loadShortcuts(null)
                    .filter { !it.file.isDirectory }
                allShortcuts = shortcuts

                fun lastPlayedOf(shortcut: Shortcut): Long =
                    shortcut.getExtra("lastPlayed", "0").toLongOrNull() ?: 0L

                // Rank by the cheap extra data first; only the shortcuts that
                // actually end up on the shelf decode their cover art.
                recent = shortcuts
                    .filter { lastPlayedOf(it) > 0L }
                    .sortedByDescending { lastPlayedOf(it) }
                    .take(MAX_RECENT_GAMES)
                    .map { shortcut ->
                        RecentGame(
                            name = shortcut.name,
                            containerId = shortcut.container.id,
                            containerName = shortcut.container.name,
                            shortcutPath = shortcut.file.path,
                            lastPlayedMs = lastPlayedOf(shortcut),
                            playTimeMs = shortcut.getExtra("playTimeMs", "0").toLongOrNull() ?: 0L,
                            cover = shortcut.cover,
                            icon = shortcut.icon,
                        )
                    }

                // Same lastPlayed signal as the shelf above, aggregated per
                // container (its most recent shortcut decides) — playtime is
                // intentionally not involved here.
                containers = shortcuts
                    .groupBy { it.container.id }
                    .values
                    .mapNotNull { group ->
                        val lastShortcut = group.maxByOrNull { lastPlayedOf(it) } ?: return@mapNotNull null
                        val lastUsedMs = lastPlayedOf(lastShortcut)
                        if (lastUsedMs <= 0L) return@mapNotNull null
                        LastUsedContainer(
                            id = lastShortcut.container.id,
                            name = lastShortcut.container.name,
                            lastUsedMs = lastUsedMs,
                            shortcutCount = group.size,
                            lastGameName = lastShortcut.name,
                        )
                    }
                    .sortedByDescending { it.lastUsedMs }
                    .take(MAX_LAST_USED_CONTAINERS)
            }
            catch (e: Exception) {
                // keep the empty defaults
            }
            activity?.runOnUiThread {
                if (isAdded) {
                    recentGamesState.value = recent
                    lastContainersState.value = containers
                }
            }
        }
    }

    /** Opens the picker listing one container's shortcuts (played ones first,
     *  most recent first, then the rest alphabetically) so a game can be
     *  launched straight from the homepage. Covers load in the background and
     *  fill in without reopening the dialog. */
    private fun openContainerShortcuts(container: LastUsedContainer) {
        selectedContainerId = container.id
        selectedContainerNameState.value = container.name
        val picked = allShortcuts
            .filter { it.container.id == container.id }
            .sortedWith(
                compareByDescending<Shortcut> { it.getExtra("lastPlayed", "0").toLongOrNull() ?: 0L }
                    .thenBy { it.name.lowercase() },
            )
        containerShortcutsState.value = picked.map { shortcut -> shortcut.toRecentGame(includeCover = false) }

        recentExecutor.execute {
            val withCovers = picked.map { shortcut -> shortcut.toRecentGame(includeCover = true) }
            activity?.runOnUiThread {
                if (isAdded && selectedContainerId == container.id && containerShortcutsState.value != null) {
                    containerShortcutsState.value = withCovers
                }
            }
        }
    }

    private fun Shortcut.toRecentGame(includeCover: Boolean): RecentGame = RecentGame(
        name = name,
        containerId = container.id,
        containerName = container.name,
        shortcutPath = file.path,
        lastPlayedMs = getExtra("lastPlayed", "0").toLongOrNull() ?: 0L,
        playTimeMs = getExtra("playTimeMs", "0").toLongOrNull() ?: 0L,
        cover = if (includeCover) cover else null,
        icon = icon,
    )

    private fun launchRecentGame(game: RecentGame) {
        val activity = activity as? AppCompatActivity ?: return
        if (XrActivity.isEnabled(activity)) {
            XrActivity.openIntent(activity, game.containerId, game.shortcutPath)
            return
        }
        val intent = Intent(activity, XServerDisplayActivity::class.java)
        intent.putExtra("container_id", game.containerId)
        intent.putExtra("shortcut_path", game.shortcutPath)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        activity.startActivity(intent)
    }

    companion object {
        private const val MAX_RECENT_GAMES = 9
        private const val MAX_LAST_USED_CONTAINERS = 3

        // Shared so re-creating the homepage doesn't leak a thread per visit.
        private val recentExecutor = Executors.newSingleThreadExecutor()
    }
}

@Composable
private fun HomepageScreen(
    recentGames: List<RecentGame>,
    lastContainers: List<LastUsedContainer>,
    containerShortcuts: List<RecentGame>?,
    selectedContainerName: String,
    onOpenContainer: (LastUsedContainer) -> Unit,
    onDismissContainerShortcuts: () -> Unit,
    onLaunchGame: (RecentGame) -> Unit,
    onNavigate: (Int) -> Unit,
    onAbout: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val storage by MainUiState.storage.collectAsState()
    val versionName = androidx.compose.runtime.remember {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
        }
        catch (e: Exception) {
            ""
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = colors.surface,
                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    colors.primary.copy(alpha = 0.22f),
                                    colors.surface,
                                ),
                            ),
                        )
                        .padding(20.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(colors.primary.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            painter = painterResource(R.mipmap.ic_launcher_foreground),
                            contentDescription = null,
                            modifier = Modifier.size(52.dp),
                        )
                    }
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurface,
                        )
                        if (versionName.isNotEmpty()) {
                            Text(
                                text = stringResource(R.string.version) + " " + versionName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = stringResource(R.string.drawer_tagline),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (recentGames.isNotEmpty()) {
            item {
                RecentGameHero(game = recentGames.first(), onLaunch = { onLaunchGame(recentGames.first()) })
            }
        }

        if (recentGames.size > 1) {
            item {
                Text(
                    text = stringResource(R.string.recently_played),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.onBackground,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            item {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(recentGames.drop(1)) { game ->
                        RecentGameShelfItem(game = game, onLaunch = { onLaunchGame(game) })
                    }
                }
            }
        }

        if (lastContainers.isNotEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.last_used_containers),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.onBackground,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            items(lastContainers, key = { it.id }) { container ->
                LastUsedContainerCard(container = container, onClick = { onOpenContainer(container) })
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = colors.surface,
                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.device_storage),
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.onSurface,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = "${storage.usedPercent}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.primary,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { (storage.usedPercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        color = colors.primary,
                        trackColor = colors.surfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = Formatter.formatFileSize(context, storage.usedBytes) + " / " +
                            Formatter.formatFileSize(context, storage.totalBytes),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            Text(
                text = stringResource(R.string.homepage_quick_actions),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = colors.onBackground,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        items(homeActions.chunked(2)) { rowActions ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                rowActions.forEach { action ->
                    HomeActionCard(
                        label = stringResource(action.label),
                        icon = action.icon,
                        modifier = Modifier.weight(1f),
                        onClick = { onNavigate(action.menuId) },
                    )
                }
                if (rowActions.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        item {
            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.6f))
        }

        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Info,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.about),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = onAbout) {
                    Text(stringResource(R.string.about))
                }
            }
        }

        item {
            Spacer(Modifier.height(12.dp))
        }
    }

    if (containerShortcuts != null) {
        ContainerShortcutsDialog(
            containerName = selectedContainerName,
            shortcuts = containerShortcuts,
            onDismiss = onDismissContainerShortcuts,
            onLaunch = onLaunchGame,
        )
    }
}

@Composable
private fun HomeActionCard(label: String, icon: ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.55f)),
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 16.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(colors.primary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                maxLines = 2,
            )
        }
    }
}

private fun formatPlayDuration(playTimeMs: Long): String {
    val totalMinutes = playTimeMs / 60_000L
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return when {
        hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
        hours > 0 -> "${hours}h"
        minutes > 0 -> "${minutes}m"
        else -> "<1m"
    }
}

@Composable
private fun RecentGameHero(game: RecentGame, onLaunch: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val lastPlayedText = DateUtils.getRelativeTimeSpanString(
        game.lastPlayedMs,
        System.currentTimeMillis(),
        DateUtils.MINUTE_IN_MILLIS,
    ).toString()

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = colors.surface,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onLaunch),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .background(colors.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    game.cover != null -> Image(
                        bitmap = game.cover.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                    game.icon != null -> Image(
                        bitmap = game.icon.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(36.dp),
                        contentScale = ContentScale.Fit,
                    )
                    else -> Icon(
                        imageVector = Icons.Filled.SportsEsports,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(72.dp),
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = colors.primary,
                    contentColor = colors.onPrimary,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.continue_playing),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = game.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = game.containerName,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Button(onClick = onLaunch) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.play))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (game.playTimeMs > 0) {
                        stringResource(R.string.last_played, lastPlayedText) + " • " +
                            stringResource(R.string.total_playtime, formatPlayDuration(game.playTimeMs))
                    }
                    else {
                        stringResource(R.string.last_played, lastPlayedText)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RecentGameShelfItem(game: RecentGame, onLaunch: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .width(132.dp)
            .clickable(onClick = onLaunch),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(88.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(colors.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            when {
                game.cover != null -> Image(
                    bitmap = game.cover.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
                game.icon != null -> Image(
                    bitmap = game.icon.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp),
                    contentScale = ContentScale.Fit,
                )
                else -> Icon(
                    imageVector = Icons.Filled.SportsEsports,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(36.dp),
                )
            }
            Surface(
                shape = CircleShape,
                color = colors.surface.copy(alpha = 0.85f),
                contentColor = colors.primary,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier
                        .size(28.dp)
                        .padding(6.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = game.name,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = if (game.playTimeMs > 0) {
                formatPlayDuration(game.playTimeMs) + " • " + game.containerName
            }
            else {
                game.containerName
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LastUsedContainerCard(container: LastUsedContainer, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val lastUsedText = DateUtils.getRelativeTimeSpanString(
        container.lastUsedMs,
        System.currentTimeMillis(),
        DateUtils.MINUTE_IN_MILLIS,
    ).toString()

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surface,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.primary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.FolderOpen,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = container.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.last_used, lastUsedText) + " • " +
                        stringResource(R.string.shortcuts_count, container.shortcutCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = container.lastGameName,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun ContainerShortcutsDialog(
    containerName: String,
    shortcuts: List<RecentGame>,
    onDismiss: () -> Unit,
    onLaunch: (RecentGame) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss) {
        ControllerDialogKeys()
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = colors.surface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = containerName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = null,
                            tint = colors.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                LazyColumn(
                    modifier = Modifier.heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(shortcuts, key = { it.shortcutPath }) { shortcut ->
                        ContainerShortcutRow(shortcut = shortcut, onClick = { onLaunch(shortcut) })
                    }
                }
            }
        }
    }
}

@Composable
private fun ContainerShortcutRow(shortcut: RecentGame, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val subtitle = if (shortcut.lastPlayedMs > 0) {
        stringResource(
            R.string.last_played,
            DateUtils.getRelativeTimeSpanString(
                shortcut.lastPlayedMs,
                System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS,
            ).toString(),
        )
    }
    else {
        shortcut.containerName
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            when {
                shortcut.cover != null -> Image(
                    bitmap = shortcut.cover.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
                shortcut.icon != null -> Image(
                    bitmap = shortcut.icon.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                    contentScale = ContentScale.Fit,
                )
                else -> Icon(
                    imageVector = Icons.Filled.FolderOpen,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = shortcut.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.Filled.PlayArrow,
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.size(22.dp),
        )
    }
}

