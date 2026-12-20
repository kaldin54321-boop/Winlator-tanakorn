package com.winlator

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import com.winlator.container.Container
import com.winlator.container.ContainerManager
import com.winlator.contentdialog.ContentDialog
import com.winlator.contentdialog.StorageInfoDialog
import com.winlator.core.PreloaderDialog
import com.winlator.core.WineInfo
import com.winlator.ui.theme.WinlatorTheme
import com.winlator.xenvironment.RootFS

/**
 * Container list rebuilt in Compose. Container creation/editing still goes
 * through the existing [ContainerDetailFragment] so all Wine/DX/input settings
 * keep their proven behaviour.
 */
class ContainersFragment : Fragment() {
    private lateinit var preloaderDialog: PreloaderDialog
    private lateinit var manager: ContainerManager
    private var containersState = mutableStateOf<List<Container>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(false)
        preloaderDialog = PreloaderDialog(requireActivity())
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                WinlatorTheme {
                    val containers by containersState
                    ContainersScreen(
                        containers = containers,
                        onAdd = ::openCreateContainer,
                        onRun = ::runContainer,
                        onEdit = { item ->
                            (activity as? MainActivity)?.showFragment(ContainerDetailFragment(item.id))
                        },
                        onFileManager = { item ->
                            (activity as? MainActivity)?.showFragment(ContainerFileManagerFragment(item.id))
                        },
                        onDuplicate = ::duplicateContainer,
                        onRemove = ::removeContainer,
                        onInfo = { item ->
                            activity?.let { StorageInfoDialog(it, item).show() }
                        },
                    )
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        refreshContainers()
    }

    override fun onResume() {
        super.onResume()
        (activity as? AppCompatActivity)?.supportActionBar?.setTitle(R.string.containers)
        refreshContainers()
    }

    private fun refreshContainers() {
        if (!isAdded) return
        manager = ContainerManager(requireContext())
        containersState.value = manager.containers.toList()
    }

    private fun openCreateContainer() {
        if (!RootFS.find(requireContext()).isValid) return
        parentFragmentManager.beginTransaction()
            .addToBackStack(null)
            .replace(R.id.FLFragmentContainer, ContainerDetailFragment())
            .commit()
    }

    private fun runContainer(container: Container) {
        val activity = requireActivity()
        if (XrActivity.isEnabled(activity)) {
            XrActivity.openIntent(activity, container.id, null)
        } else {
            startActivity(
                Intent(requireContext(), XServerDisplayActivity::class.java)
                    .putExtra("container_id", container.id),
            )
        }
    }

    private fun duplicateContainer(container: Container) {
        ContentDialog.confirm(requireContext(), R.string.do_you_want_to_duplicate_this_container) {
            preloaderDialog.show(R.string.duplicating_container)
            manager.duplicateContainerAsync(container) {
                preloaderDialog.close()
                refreshContainers()
            }
        }
    }

    private fun removeContainer(container: Container) {
        ContentDialog.confirm(requireContext(), R.string.do_you_want_to_remove_this_container) {
            preloaderDialog.show(R.string.removing_container)
            manager.removeContainerAsync(container) {
                preloaderDialog.close()
                refreshContainers()
            }
        }
    }

    companion object {
        @JvmStatic
        fun getWineLabel(context: Context, container: Container): String {
            val wineVersion = container.wineVersion
            if (WineInfo.isMainWineVersion(wineVersion)) {
                return "Wine ${WineInfo.MAIN_WINE_VERSION} (System)"
            }
            return try {
                val info = WineInfo.fromIdentifier(context, wineVersion)
                "Wine ${info.fullVersion()} (Custom)"
            }
            catch (e: Exception) {
                "Wine $wineVersion"
            }
        }

        @JvmStatic
        fun getContainerSubtitle(context: Context, container: Container): String {
            return getWineLabel(context, container) + "\n" + container.screenSize
        }
    }
}

@Composable
private fun ContainersScreen(
    containers: List<Container>,
    onAdd: () -> Unit,
    onRun: (Container) -> Unit,
    onEdit: (Container) -> Unit,
    onFileManager: (Container) -> Unit,
    onDuplicate: (Container) -> Unit,
    onRemove: (Container) -> Unit,
    onInfo: (Container) -> Unit,
) {
    val context = LocalContext.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        if (containers.isEmpty()) {
            EmptyContainers()
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 12.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(containers, key = { it.id }) { container ->
                    ContainerCard(
                        container = container,
                        subtitle = ContainersFragment.getContainerSubtitle(context, container),
                        onRun = { onRun(container) },
                        onEdit = { onEdit(container) },
                        onFileManager = { onFileManager(container) },
                        onDuplicate = { onDuplicate(container) },
                        onRemove = { onRemove(container) },
                        onInfo = { onInfo(container) },
                    )
                }
            }
        }

        FloatingActionButton(
            onClick = onAdd,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(20.dp),
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ) {
            Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.new_container))
        }
    }
}

@Composable
private fun EmptyContainers() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(84.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.FolderOpen,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(42.dp),
            )
        }
        Spacer(Modifier.height(18.dp))
        Text(
            text = stringResource(R.string.no_items_to_display),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.containers_empty_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ContainerCard(
    container: Container,
    subtitle: String,
    onRun: () -> Unit,
    onEdit: () -> Unit,
    onFileManager: () -> Unit,
    onDuplicate: () -> Unit,
    onRemove: () -> Unit,
    onInfo: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.FolderOpen,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = container.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onRun),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = stringResource(R.string.run),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onEdit),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = stringResource(R.string.edit),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            }
            Box {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { menuExpanded = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = stringResource(R.string.more_options),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.file_manager)) },
                        leadingIcon = { Icon(Icons.Filled.FolderOpen, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onFileManager()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.duplicate)) },
                        leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onDuplicate()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.remove)) },
                        leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onRemove()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.storage_info)) },
                        leadingIcon = { Icon(Icons.Filled.Info, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onInfo()
                        },
                    )
                }
            }
        }
    }
}
