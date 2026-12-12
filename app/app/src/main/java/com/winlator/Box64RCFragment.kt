package com.winlator

import android.os.Bundle
import android.os.Environment
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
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
import com.winlator.box64.rc.RCField
import com.winlator.box64.rc.RCFile
import com.winlator.box64.rc.RCGroup
import com.winlator.box64.rc.RCItem
import com.winlator.box64.rc.RCManager
import com.winlator.contentdialog.ContentDialog
import com.winlator.contentdialog.ImportGroupDialog
import com.winlator.core.AppUtils
import com.winlator.core.Callback
import com.winlator.core.FileUtils
import com.winlator.ui.theme.WinlatorTheme
import org.json.JSONObject

private const val FILTER_ALL = 0
private const val FILTER_ONLY_ENABLED = 1
private const val FILTER_ONLY_DISABLED = 2

/**
 * Box64 RC profile manager rebuilt in Compose (profile bar, filter, group list
 * and the group editor). Only the presentation changed: RCManager/RCFile/
 * RCGroup/RCItem keep owning all persistence and the variable maps.
 */
class Box64RCFragment : Fragment() {
    private lateinit var manager: RCManager
    private val currentRCFile = mutableStateOf<RCFile?>(null)
    private val rcFiles = mutableStateOf<List<RCFile>>(emptyList())
    private val groups = mutableStateOf<List<RCGroup>>(emptyList())
    private val filterText = mutableStateOf("")
    private val filterMode = mutableStateOf(FILTER_ALL)
    private var resumedFromGroupFragment = false

    private val importRCFileLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            val ctx = context ?: return@registerForActivityResult
            try {
                var importedProfile = RCManager.loadRCFile(ctx, JSONObject(FileUtils.readString(ctx, uri)))
                if (importedProfile != null) {
                    importedProfile = manager.duplicateRCFile(importedProfile)
                    currentRCFile.value = importedProfile
                    reloadRCFileList()
                    loadRCGroupList()
                }
            }
            catch (e: Exception) {
                AppUtils.showToast(ctx, R.string.unable_to_import_profile)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(false)
        manager = RCManager(requireContext())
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
                    Box64RCScreen(
                        selectedProfileName = currentRCFile.value?.name,
                        profiles = rcFiles.value,
                        filterText = filterText.value,
                        filterMode = filterMode.value,
                        groups = groups.value,
                        onSelectProfile = { file ->
                            currentRCFile.value = file
                            loadRCGroupList()
                        },
                        onCreateFile = ::createRCFile,
                        onOpenFile = ::openRCFile,
                        onEditProfile = ::editRCFile,
                        onDuplicateProfile = ::duplicateRCFile,
                        onExportProfile = ::exportRCFile,
                        onRemoveProfile = ::removeRCFile,
                        onFilterTextChange = { text ->
                            filterText.value = text
                            loadRCGroupList()
                        },
                        onFilterModeChange = { mode ->
                            filterMode.value = mode
                            loadRCGroupList()
                        },
                        onOpenGroup = ::openGroup,
                        onToggleGroup = { group, enabled ->
                            group.setEnabled(enabled)
                            loadRCGroupList()
                        },
                        onDuplicateGroup = ::duplicateGroup,
                        onRemoveGroup = ::removeGroup,
                        onNewGroup = ::createGroup,
                        onImportGroup = ::importGroup,
                    )
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        (activity as? AppCompatActivity)?.supportActionBar?.setTitle(R.string.box64_rc_file)
        reloadRCFileList()
        loadRCGroupList()
    }

    override fun onResume() {
        super.onResume()
        if (resumedFromGroupFragment) {
            loadRCGroupList()
            resumedFromGroupFragment = false
        }
    }

    override fun onStop() {
        super.onStop()
        manager.saveAllRCFiles()
    }

    private fun reloadRCFileList() {
        rcFiles.value = manager.rcFiles
    }

    private fun loadRCGroupList() {
        val file = currentRCFile.value
        groups.value = file?.groups?.filter { passFilter(it) } ?: emptyList()
    }

    private fun passFilter(group: RCGroup): Boolean {
        if (!group.groupName.contains(filterText.value)) return false
        return when (filterMode.value) {
            FILTER_ALL -> true
            FILTER_ONLY_ENABLED -> group.isEnabled
            FILTER_ONLY_DISABLED -> !group.isEnabled
            else -> true
        }
    }

    private fun createRCFile() {
        ContentDialog.prompt(context, R.string.profile_name, null) { name ->
            currentRCFile.value = manager.createRCFile(name)
            reloadRCFileList()
            loadRCGroupList()
        }
    }

    private fun openRCFile() {
        importRCFileLauncher.launch(arrayOf("*/*"))
    }

    private fun editRCFile() {
        val file = currentRCFile.value
        if (file == null) {
            AppUtils.showToast(context, R.string.no_profile_selected)
            return
        }
        if (file.id == RCManager.DEFAULT_RCFILE_ID) {
            ContentDialog.confirm(context, R.string.do_you_want_to_restore_default_profile) {
                manager.removeRCFile(file)
                manager.seedDefaultRCFile()
                manager.loadRCFiles()
                currentRCFile.value = manager.getRcfile(RCManager.DEFAULT_RCFILE_ID)
                reloadRCFileList()
                loadRCGroupList()
            }
            return
        }
        ContentDialog.prompt(context, R.string.profile_name, file.name) { name ->
            file.name = name
            file.save()
            reloadRCFileList()
        }
    }

    private fun duplicateRCFile() {
        val file = currentRCFile.value
        if (file == null) {
            AppUtils.showToast(context, R.string.no_profile_selected)
            return
        }
        ContentDialog.confirm(context, R.string.do_you_want_to_duplicate_this_profile) {
            manager.duplicateRCFile(file)
            reloadRCFileList()
        }
    }

    private fun exportRCFile() {
        val file = currentRCFile.value
        if (file == null) {
            AppUtils.showToast(context, R.string.no_profile_selected)
            return
        }
        val exportedFile = manager.exportRCFile(file) ?: return
        val fullPath = exportedFile.path
        val index = fullPath.indexOf(Environment.DIRECTORY_DOWNLOADS)
        val path = if (index >= 0) fullPath.substring(index) else fullPath
        AppUtils.showToast(context, getString(R.string.profile_exported_to) + " " + path)
    }

    private fun removeRCFile() {
        val file = currentRCFile.value
        if (file == null) {
            AppUtils.showToast(context, R.string.no_profile_selected)
            return
        }
        if (file.id == RCManager.DEFAULT_RCFILE_ID) {
            AppUtils.showToast(context, R.string.cannot_remove_default_profile)
            return
        }
        ContentDialog.confirm(context, R.string.do_you_want_to_remove_this_profile) {
            manager.removeRCFile(file)
            currentRCFile.value = null
            reloadRCFileList()
            loadRCGroupList()
        }
    }

    private fun createGroup() {
        val file = currentRCFile.value
        if (file == null) {
            AppUtils.showToast(context, R.string.no_profile_selected)
            return
        }
        ContentDialog.prompt(context, R.string.group_name, null) { name ->
            file.groups.add(RCGroup(name, "", true, null))
            loadRCGroupList()
        }
    }

    private fun importGroup() {
        val file = currentRCFile.value
        if (file == null) {
            AppUtils.showToast(context, R.string.no_profile_selected)
            return
        }
        ImportGroupDialog(requireView(), manager, Callback { group ->
            file.groups.add(group)
            loadRCGroupList()
        }).show()
    }

    private fun openGroup(group: RCGroup) {
        resumedFromGroupFragment = true
        parentFragmentManager.beginTransaction()
            .replace(R.id.FLFragmentContainer, RCGroupFragment(group))
            .addToBackStack(null)
            .commit()
    }

    private fun duplicateGroup(group: RCGroup) {
        val file = currentRCFile.value ?: return
        ContentDialog.confirm(context, R.string.do_you_want_to_duplicate_this_group) {
            val groupNew = RCGroup.copy(group)
            var i = 1
            var nameNew: String
            while (true) {
                nameNew = "${groupNew.groupName} ($i)"
                if (file.groups.none { it.groupName == nameNew }) break
                i++
            }
            groupNew.groupName = nameNew
            file.groups.add(groupNew)
            loadRCGroupList()
        }
    }

    private fun removeGroup(group: RCGroup) {
        val file = currentRCFile.value ?: return
        ContentDialog.confirm(context, R.string.do_you_want_to_remove_this_group) {
            file.groups.remove(group)
            loadRCGroupList()
        }
    }
}

/**
 * Group (profile section) editor rebuilt in Compose: process list with
 * expandable key/value editors backed directly by each [RCItem]'s varMap.
 */
class RCGroupFragment(private val group: RCGroup) : Fragment() {
    private val groupName = mutableStateOf(group.groupName)
    private val items = mutableStateOf<List<RCItem>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(false)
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
                    RCGroupScreen(
                        groupName = groupName.value,
                        onGroupNameChange = { groupName.value = it },
                        items = items.value,
                        onNewItem = ::createItem,
                        onEditItem = ::editItem,
                        onDuplicateItem = ::duplicateItem,
                        onRemoveItem = ::removeItem,
                    )
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        (activity as? AppCompatActivity)?.supportActionBar?.setTitle(R.string.group_edit)
        loadRCItemList()
    }

    override fun onStop() {
        super.onStop()
        val name = groupName.value
        if (name.isNotEmpty()) group.groupName = name
    }

    private fun loadRCItemList() {
        group.items.sort()
        items.value = group.items.toList()
    }

    private fun createItem() {
        ContentDialog.prompt(context, R.string.process_name, null) { name ->
            group.items.add(RCItem(name, "", null))
            loadRCItemList()
        }
    }

    private fun editItem(item: RCItem) {
        ContentDialog.prompt(context, R.string.process_name, item.processName) { name ->
            item.processName = name
            loadRCItemList()
        }
    }

    private fun duplicateItem(item: RCItem) {
        ContentDialog.confirm(context, R.string.do_you_want_to_duplicate_this_process) {
            var i = 1
            var processNameNew: String
            while (true) {
                processNameNew = "${item.processName} ($i)"
                if (group.items.none { it.processName == processNameNew }) break
                i++
            }
            val itemNew = RCItem.copy(item)
            itemNew.processName = processNameNew
            group.items.add(itemNew)
            loadRCItemList()
        }
    }

    private fun removeItem(item: RCItem) {
        ContentDialog.confirm(context, R.string.do_you_want_to_remove_this_process) {
            group.items.remove(item)
            loadRCItemList()
        }
    }
}

// ------------------------------------------------------------- main screen

@Composable
private fun Box64RCScreen(
    selectedProfileName: String?,
    profiles: List<RCFile>,
    filterText: String,
    filterMode: Int,
    groups: List<RCGroup>,
    onSelectProfile: (RCFile?) -> Unit,
    onCreateFile: () -> Unit,
    onOpenFile: () -> Unit,
    onEditProfile: () -> Unit,
    onDuplicateProfile: () -> Unit,
    onExportProfile: () -> Unit,
    onRemoveProfile: () -> Unit,
    onFilterTextChange: (String) -> Unit,
    onFilterModeChange: (Int) -> Unit,
    onOpenGroup: (RCGroup) -> Unit,
    onToggleGroup: (RCGroup, Boolean) -> Unit,
    onDuplicateGroup: (RCGroup) -> Unit,
    onRemoveGroup: (RCGroup) -> Unit,
    onNewGroup: () -> Unit,
    onImportGroup: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(16.dp),
    ) {
        Text(
            text = stringResource(R.string.profile),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))

        ProfileSelector(
            selectedProfileName = selectedProfileName,
            profiles = profiles,
            onSelectProfile = onSelectProfile,
        )

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            ProfileActions(
                modifier = Modifier.weight(1f),
                onCreateFile = onCreateFile,
                onOpenFile = onOpenFile,
                onEditProfile = onEditProfile,
                onDuplicateProfile = onDuplicateProfile,
                onExportProfile = onExportProfile,
                onRemoveProfile = onRemoveProfile,
            )
        }

        Spacer(Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.filter),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = filterText,
            onValueChange = onFilterTextChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text(stringResource(R.string.filter)) },
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = filterMode == FILTER_ALL,
                onClick = { onFilterModeChange(FILTER_ALL) },
                label = { Text(stringResource(R.string.all)) },
            )
            FilterChip(
                selected = filterMode == FILTER_ONLY_ENABLED,
                onClick = { onFilterModeChange(FILTER_ONLY_ENABLED) },
                label = { Text(stringResource(R.string.enabled)) },
            )
            FilterChip(
                selected = filterMode == FILTER_ONLY_DISABLED,
                onClick = { onFilterModeChange(FILTER_ONLY_DISABLED) },
                label = { Text(stringResource(R.string.disabled)) },
            )
        }

        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(groups) { group ->
                RCGroupCard(
                    group = group,
                    onOpen = { onOpenGroup(group) },
                    onToggle = { enabled -> onToggleGroup(group, enabled) },
                    onDuplicate = { onDuplicateGroup(group) },
                    onRemove = { onRemoveGroup(group) },
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onNewGroup, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.new_group))
            }
            OutlinedButton(onClick = onImportGroup, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.import_group))
            }
        }
    }
}

@Composable
private fun ProfileSelector(
    selectedProfileName: String?,
    profiles: List<RCFile>,
    onSelectProfile: (RCFile?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = selectedProfileName ?: "-- ${stringResource(R.string.select_profile)} --",
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("-- ${stringResource(R.string.select_profile)} --") },
                onClick = {
                    expanded = false
                    onSelectProfile(null)
                },
            )
            profiles.forEach { file ->
                DropdownMenuItem(
                    text = { Text(file.name) },
                    onClick = {
                        expanded = false
                        onSelectProfile(file)
                    },
                )
            }
        }
    }
}

@Composable
private fun ProfileActions(
    modifier: Modifier = Modifier,
    onCreateFile: () -> Unit,
    onOpenFile: () -> Unit,
    onEditProfile: () -> Unit,
    onDuplicateProfile: () -> Unit,
    onExportProfile: () -> Unit,
    onRemoveProfile: () -> Unit,
) {
    var addMenuExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box {
            IconButton(onClick = { addMenuExpanded = true }) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.new_file))
            }
            DropdownMenu(expanded = addMenuExpanded, onDismissRequest = { addMenuExpanded = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.new_file)) },
                    onClick = {
                        addMenuExpanded = false
                        onCreateFile()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.open_file)) },
                    onClick = {
                        addMenuExpanded = false
                        onOpenFile()
                    },
                )
            }
        }
        IconButton(onClick = onEditProfile) {
            Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.edit))
        }
        IconButton(onClick = onDuplicateProfile) {
            Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.duplicate))
        }
        IconButton(onClick = onExportProfile) {
            Icon(Icons.Filled.Download, contentDescription = stringResource(R.string.export))
        }
        IconButton(onClick = onRemoveProfile) {
            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.remove))
        }
    }
}

@Composable
private fun RCGroupCard(
    group: RCGroup,
    onOpen: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onDuplicate: () -> Unit,
    onRemove: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Settings,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = group.groupName,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onOpen),
            )
            Switch(checked = group.isEnabled, onCheckedChange = onToggle)
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        Icons.Filled.MoreVert,
                        contentDescription = stringResource(R.string.more_options),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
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
                }
            }
        }
    }
}

// ------------------------------------------------------------ group editor

private class VarEntryState(key: String, value: String) {
    var keyText by mutableStateOf(key)
    var valueText by mutableStateOf(value)
    var boundKey by mutableStateOf(key)
}

private class RCItemEditorState(item: RCItem) {
    var expanded by mutableStateOf(false)
    val vars = mutableStateListOf<VarEntryState>()

    init {
        item.varMap.forEach { (key, value) -> vars.add(VarEntryState(key, value)) }
    }
}

@Composable
private fun RCGroupScreen(
    groupName: String,
    onGroupNameChange: (String) -> Unit,
    items: List<RCItem>,
    onNewItem: () -> Unit,
    onEditItem: (RCItem) -> Unit,
    onDuplicateItem: (RCItem) -> Unit,
    onRemoveItem: (RCItem) -> Unit,
) {
    val editors = remember { mutableStateMapOf<RCItem, RCItemEditorState>() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(16.dp),
    ) {
        OutlinedTextField(
            value = groupName,
            onValueChange = onGroupNameChange,
            label = { Text(stringResource(R.string.profile)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(items, key = { System.identityHashCode(it) }) { item ->
                val editor = editors.getOrPut(item) { RCItemEditorState(item) }
                RCItemCard(
                    item = item,
                    editor = editor,
                    onEdit = { onEditItem(item) },
                    onDuplicate = { onDuplicateItem(item) },
                    onRemove = { onRemoveItem(item) },
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = onNewItem, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.new_item))
        }
    }
}

@Composable
private fun RCItemCard(
    item: RCItem,
    editor: RCItemEditorState,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onRemove: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            ) {
                Text(
                    text = item.processName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { editor.expanded = !editor.expanded }) {
                    Icon(
                        imageVector = if (editor.expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (editor.expanded) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.padding(horizontal = 8.dp),
                ) {
                    IconButton(onClick = { editor.vars.add(VarEntryState("", "")) }) {
                        Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.edit), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onDuplicate) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.duplicate), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onRemove) {
                        Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.remove), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                editor.vars.forEach { entry ->
                    VarRow(
                        item = item,
                        entry = entry,
                        onRemove = {
                            item.varMap.remove(entry.boundKey)
                            editor.vars.remove(entry)
                        },
                    )
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}

@Composable
private fun VarRow(item: RCItem, entry: VarEntryState, onRemove: () -> Unit) {
    val context = LocalContext.current
    var showFieldsMenu by remember { mutableStateOf(false) }
    var showValuesMenu by remember { mutableStateOf(false) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 8.dp),
    ) {
        Box {
            IconButton(onClick = { showFieldsMenu = true }) {
                Icon(Icons.Filled.Menu, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(expanded = showFieldsMenu, onDismissRequest = { showFieldsMenu = false }) {
                RCField.getEnabledField().forEach { name ->
                    DropdownMenuItem(
                        text = { Text(name) },
                        onClick = {
                            showFieldsMenu = false
                            if (item.varMap.containsKey(name)) {
                                AppUtils.showToast(context, R.string.variable_already_exists)
                            }
                            else applyVarKey(item, entry, name)
                        },
                    )
                }
            }
        }

        OutlinedTextField(
            value = entry.keyText,
            onValueChange = { applyVarKey(item, entry, it) },
            modifier = Modifier.weight(1.4f),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodySmall,
        )

        Box {
            IconButton(onClick = { showValuesMenu = true }) {
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(expanded = showValuesMenu, onDismissRequest = { showValuesMenu = false }) {
                val field = try {
                    RCField.valueOf(entry.boundKey)
                }
                catch (e: Exception) {
                    null
                }
                if (field != null && field.isEnabled) {
                    field.selections.forEach { selection ->
                        DropdownMenuItem(
                            text = { Text(selection) },
                            onClick = {
                                showValuesMenu = false
                                applyVarValue(item, entry, selection)
                            },
                        )
                    }
                }
            }
        }

        OutlinedTextField(
            value = entry.valueText,
            onValueChange = { applyVarValue(item, entry, it) },
            modifier = Modifier.weight(1f),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodySmall,
        )

        IconButton(onClick = onRemove) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.remove), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun applyVarKey(item: RCItem, entry: VarEntryState, raw: String) {
    val text = raw.replace(" ", "")
    entry.keyText = text
    if (text.isEmpty()) return
    if (item.varMap.containsKey(text)) {
        entry.keyText = entry.boundKey
        return
    }
    item.varMap.remove(entry.boundKey)
    entry.boundKey = text
    item.varMap[text] = entry.valueText
}

private fun applyVarValue(item: RCItem, entry: VarEntryState, text: String) {
    entry.valueText = text
    if (item.varMap.containsKey(entry.boundKey)) item.varMap[entry.boundKey] = text
}
