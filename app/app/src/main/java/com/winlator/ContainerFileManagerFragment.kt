package com.winlator

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import com.winlator.container.Container
import com.winlator.container.ContainerManager
import com.winlator.container.FileInfo
import com.winlator.contentdialog.ContentDialog
import com.winlator.contentdialog.FileInfoDialog
import com.winlator.core.AppUtils
import com.winlator.core.FileUtils
import com.winlator.core.PreloaderDialog
import com.winlator.core.StringUtils
import com.winlator.core.UnitUtils
import com.winlator.core.WineUtils
import com.winlator.ui.theme.WinlatorTheme
import com.winlator.win32.MSIcon
import com.winlator.win32.MSLink
import com.winlator.win32.PEParser
import com.winlator.xenvironment.RootFS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.ArrayList
import java.util.Stack
import java.util.concurrent.Executors

private enum class FileViewStyle { LIST, GRID }

private enum class FileAction { Copy, Cut, Remove, Rename, Favorite, Info }

/**
 * Container file manager rebuilt in Compose.
 *
 * Replaces the last user of BaseFileManagerFragment. Folder navigation,
 * clipboard, paste, rename and delete keep the original semantics; icon
 * extraction (PE/MSIcon/MSLink) still runs off the main thread.
 */
class ContainerFileManagerFragment @JvmOverloads constructor(
    private val containerId: Int,
    private var startPath: String? = null,
) : Fragment() {
    private lateinit var manager: ContainerManager
    private lateinit var preloaderDialog: PreloaderDialog
    private lateinit var preferences: SharedPreferences
    private lateinit var container: Container

    private val folderStack = Stack<FileInfo>()
    private var clipboard: Clipboard? = null
    private val viewStyleState = mutableStateOf(FileViewStyle.GRID)
    private val filesState = mutableStateOf<List<FileInfo>>(emptyList())
    private val pasteVisible = mutableStateOf(false)

    private class Clipboard(val files: Array<File>, val cutMode: Boolean) {
        var targetDir: File? = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(true)
        preloaderDialog = PreloaderDialog(requireActivity())
        preferences = PreferenceManager.getDefaultSharedPreferences(requireActivity())
        manager = ContainerManager(requireActivity())
        container = manager.getContainerById(containerId)
        viewStyleState.value = loadViewStyle("container_file_manager_view_style")

        val path = startPath
        if (path != null) {
            setCurrentWorkingPath(WineUtils.unixToDOSPath(path, container))
            startPath = null
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        containerGroup: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                val context = androidx.compose.ui.platform.LocalContext.current
                WinlatorTheme {
                    ContainerFileManagerScreen(
                        files = filesState.value,
                        viewStyle = viewStyleState.value,
                        pasteVisible = pasteVisible.value,
                        canModify = folderStack.isNotEmpty(),
                        canFavorite = folderStack.isNotEmpty() && folderStack.peek().name != getString(R.string.favorites),
                        resolveIcon = ::getIconForFile,
                        onOpen = ::openFile,
                        onAction = ::handleFileAction,
                        onPaste = ::pasteFiles,
                    )
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        refreshContent()
    }

    fun refreshContent() {
        if (!isAdded) return
        val parent = if (folderStack.isNotEmpty()) folderStack.peek() else null
        filesState.value = manager.loadFiles(container, parent)
        updateActionBarTitle()
    }

    fun onOrientationChanged() {
        refreshContent()
    }

    fun onBackPressed(): Boolean {
        clearClipboard()
        return onOptionsMenuClicked()
    }

    fun onOptionsMenuClicked(): Boolean {
        if (folderStack.isEmpty()) return false
        folderStack.pop()
        refreshContent()
        return true
    }

    override fun onCreateOptionsMenu(menu: Menu, menuInflater: MenuInflater) {
        menuInflater.inflate(R.menu.container_file_manager_menu, menu)
        refreshViewStyleMenuItem(menu.findItem(R.id.menu_item_view_style))
    }

    override fun onOptionsItemSelected(menuItem: MenuItem): Boolean {
        return when (menuItem.itemId) {
            R.id.menu_item_home -> {
                folderStack.clear()
                refreshContent()
                true
            }
            R.id.menu_item_view_style -> {
                val next = if (viewStyleState.value == FileViewStyle.GRID) FileViewStyle.LIST else FileViewStyle.GRID
                viewStyleState.value = next
                preferences.edit().putString("container_file_manager_view_style", next.name).apply()
                refreshViewStyleMenuItem(menuItem)
                refreshContent()
                true
            }
            R.id.menu_item_new_folder -> {
                createFolder()
                true
            }
            else -> super.onOptionsItemSelected(menuItem)
        }
    }

    private fun refreshViewStyleMenuItem(menuItem: MenuItem?) {
        if (menuItem == null) return
        menuItem.setIcon(
            if (viewStyleState.value == FileViewStyle.LIST) R.drawable.icon_action_bar_grid
            else R.drawable.icon_action_bar_list,
        )
    }

    private fun loadViewStyle(preferenceKey: String): FileViewStyle {
        var value = preferences.getString(preferenceKey, "")
        var style = FileViewStyle.GRID
        if (value != null) {
            value = value.trim()
            for (candidate in FileViewStyle.values()) {
                if (candidate.name.equals(value, ignoreCase = true)) {
                    style = candidate
                    break
                }
            }
        }
        if (style.name != value) preferences.edit().putString(preferenceKey, style.name).apply()
        return style
    }

    private val gridSpanCount: Int
        get() = Math.max(2, (AppUtils.getScreenWidth() / UnitUtils.dpToPx(200f)).toInt())

    // ------------------------------------------------------------ navigation

    private fun setCurrentWorkingPath(dosPath: String) {
        var path = StringUtils.removeEndSlash(dosPath)
        val names = path.split("\\\\")
        var basePath = ""

        folderStack.clear()
        for (name in names) {
            if (name.isEmpty()) continue
            path = WineUtils.dosToUnixPath(basePath + name, container)
            if (basePath.isEmpty() && name.matches(Regex("[A-Za-z]:"))) {
                folderStack.push(FileInfo(container, name, path, FileInfo.Type.DRIVE))
            }
            else folderStack.push(FileInfo(container, path, FileInfo.Type.DIRECTORY))
            basePath += "$name\\"
        }
        updateActionBarTitle()
    }

    private fun getCurrentWorkingPath(): String {
        if (folderStack.isEmpty()) return ""
        val sb = StringBuilder()
        for (i in 0 until folderStack.size) {
            if (i > 0) sb.append("\\")
            sb.append(folderStack.elementAt(i).displayName)
        }
        if (folderStack.size == 1) sb.append("\\")
        return sb.toString()
    }

    private fun updateActionBarTitle() {
        val activity = activity as? AppCompatActivity ?: return
        val actionBar = activity.supportActionBar ?: return
        if (folderStack.isNotEmpty()) {
            actionBar.setHomeAsUpIndicator(R.drawable.icon_action_bar_back)
            actionBar.title = getCurrentWorkingPath()
        }
        else {
            actionBar.setHomeAsUpIndicator(R.drawable.icon_action_bar_menu)
            actionBar.title = container.name
        }
    }

    private fun openFile(file: FileInfo) {
        val activity = activity ?: return
        val linkInfo = file.linkinfo
        val isFile = if (linkInfo != null) !linkInfo.isDirectory else file.type == FileInfo.Type.FILE
        if (isFile) {
            val intent = Intent(activity, XServerDisplayActivity::class.java)
            intent.putExtra("container_id", container.id)
            intent.putExtra("exec_path", file.path)
            activity.startActivity(intent)
        }
        else {
            folderStack.push(file)
            refreshContent()
        }
    }

    // --------------------------------------------------------------- actions

    private fun handleFileAction(file: FileInfo, action: FileAction) {
        when (action) {
            FileAction.Copy -> instantiateClipboard(file, false)
            FileAction.Cut -> instantiateClipboard(file, true)
            FileAction.Remove -> {
                clearClipboard()
                ContentDialog.confirm(context, R.string.do_you_want_to_remove_this_file) {
                    removeFile(file.toFile())
                }
            }
            FileAction.Rename -> {
                clearClipboard()
                ContentDialog.prompt(context, R.string.rename, file.name) { newName ->
                    file.renameTo(newName)
                    refreshContent()
                }
            }
            FileAction.Favorite -> addFavorite(file)
            FileAction.Info -> context?.let { FileInfoDialog(it, file, container).show() }
        }
    }

    private fun instantiateClipboard(file: FileInfo, cutMode: Boolean) {
        clearClipboard()
        clipboard = Clipboard(arrayOf(File(file.path)), cutMode)
        pasteVisible.value = true
    }

    private fun clearClipboard() {
        if (clipboard != null) {
            clipboard = null
            pasteVisible.value = false
        }
    }

    private fun createFolder() {
        clearClipboard()
        if (folderStack.isEmpty()) return
        ContentDialog.prompt(context, R.string.new_folder, null) { name ->
            val file = File(folderStack.peek().toFile(), name)
            if (file.isDirectory) {
                AppUtils.showToast(context, R.string.there_already_file_with_that_name)
            }
            else {
                file.mkdir()
                refreshContent()
            }
        }
    }

    private fun addFavorite(file: FileInfo) {
        val context = context ?: return
        val favoritesDir = File(container.userDir, context.getString(R.string.favorites))
        val targetFile = File(favoritesDir, FileUtils.getBasename(file.name) + ".lnk")

        if (!targetFile.exists()) {
            val linkInfo = MSLink.LinkInfo()
            linkInfo.targetPath = WineUtils.unixToDOSPath(file.path, container)
            linkInfo.isDirectory = file.type == FileInfo.Type.DIRECTORY
            val success = MSLink.createFile(linkInfo, targetFile)
            if (success) AppUtils.showToast(context, R.string.file_added_to_favorites)
        }
    }

    private fun pasteFiles() {
        if (folderStack.isEmpty()) {
            clearClipboard()
            AppUtils.showToast(context, R.string.you_cannot_paste_files_here)
            return
        }
        val clip = clipboard ?: return
        val targetDir = folderStack.peek().toFile()
        clip.targetDir = targetDir

        val activity = activity ?: return
        for (file in clip.files) {
            if (File(targetDir, file.name).exists()) {
                AppUtils.showToast(activity, R.string.there_already_file_with_that_name)
                return
            }
        }

        preloaderDialog.show(R.string.copying_files)
        Executors.newSingleThreadExecutor().execute {
            for (originFile in clip.files) {
                if (originFile.exists()) {
                    val targetFile = File(targetDir, originFile.name)
                    if (FileUtils.copy(originFile, targetFile) && clip.cutMode) FileUtils.delete(originFile)
                }
            }
            activity.runOnUiThread {
                clearClipboard()
                refreshContent()
                preloaderDialog.close()
            }
        }
    }

    private fun removeFile(file: File) {
        preloaderDialog.show(R.string.removing_files)
        Executors.newSingleThreadExecutor().execute {
            FileUtils.delete(file)
            activity?.runOnUiThread {
                clearClipboard()
                refreshContent()
                preloaderDialog.close()
            }
        }
    }

    /** Returns a Bitmap or an icon resource id for the given entry. Runs off the main thread. */
    fun getIconForFile(file: FileInfo): Any {
        if (file.type == FileInfo.Type.DIRECTORY) {
            val context = requireContext()
            return when {
                file.path.endsWith(RootFS.USER + "/" + context.getString(R.string.documents)) -> R.drawable.container_folder_documents
                file.path.endsWith(RootFS.USER + "/" + context.getString(R.string.favorites)) -> R.drawable.container_folder_favorites
                else -> R.drawable.container_folder
            }
        }
        else if (file.type == FileInfo.Type.DRIVE) {
            return R.drawable.container_drive
        }

        val extension = FileUtils.getExtension(file.path)
        when (extension) {
            "exe" -> {
                val bitmap = PEParser.extractIcon(file.toFile())
                return bitmap ?: R.drawable.container_file_window
            }
            "bat" -> return R.drawable.container_file_window
            "ico" -> {
                val bitmap = MSIcon.decodeFile(file.toFile())
                if (bitmap != null) return bitmap
            }
            "dll" -> return R.drawable.container_file_library
            "lnk" -> {
                val linkInfo = file.linkinfo
                if (linkInfo != null) {
                    if (linkInfo.isDirectory) return R.drawable.container_folder
                    var targetPath = linkInfo.iconLocation ?: linkInfo.targetPath
                    targetPath = WineUtils.dosToUnixPath(targetPath, container)
                    val bitmap = if (targetPath.endsWith(".ico")) {
                        MSIcon.decodeFile(File(targetPath))
                    }
                    else {
                        PEParser.extractIcon(File(targetPath), linkInfo.iconIndex)
                    }
                    if (bitmap != null) return bitmap
                }
                return R.drawable.container_file_link
            }
        }
        return R.drawable.container_file
    }
}

// ------------------------------------------------------------- Compose UI

@Composable
private fun ContainerFileManagerScreen(
    files: List<FileInfo>,
    viewStyle: FileViewStyle,
    pasteVisible: Boolean,
    canModify: Boolean,
    canFavorite: Boolean,
    resolveIcon: (FileInfo) -> Any,
    onOpen: (FileInfo) -> Unit,
    onAction: (FileInfo, FileAction) -> Unit,
    onPaste: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        if (files.isEmpty()) {
            Text(
                text = stringResource(R.string.no_items_to_display),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        else if (viewStyle == FileViewStyle.GRID) {
            val spanCount = Math.max(2, (AppUtils.getScreenWidth() / UnitUtils.dpToPx(200f)).toInt())
            LazyVerticalGrid(
                columns = GridCells.Fixed(spanCount),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(8.dp, 8.dp, 8.dp, 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                gridItems(files, key = { it.path }) { file ->
                    FileGridItem(
                        file = file,
                        canModify = canModify,
                        canFavorite = canFavorite,
                        resolveIcon = resolveIcon,
                        onOpen = { onOpen(file) },
                        onAction = { action -> onAction(file, action) },
                    )
                }
            }
        }
        else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 4.dp, bottom = 96.dp),
            ) {
                items(files, key = { it.path }) { file ->
                    FileListItem(
                        file = file,
                        canModify = canModify,
                        canFavorite = canFavorite,
                        resolveIcon = resolveIcon,
                        onOpen = { onOpen(file) },
                        onAction = { action -> onAction(file, action) },
                    )
                }
            }
        }

        if (pasteVisible) {
            SmallFloatingActionButton(
                onClick = onPaste,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
            ) {
                Icon(Icons.Filled.ContentPaste, contentDescription = null)
            }
        }
    }
}

@Composable
private fun FileGridItem(
    file: FileInfo,
    canModify: Boolean,
    canFavorite: Boolean,
    resolveIcon: (FileInfo) -> Any,
    onOpen: () -> Unit,
    onAction: (FileAction) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 168.dp)
            .clickable(onClick = onOpen),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(12.dp),
        ) {
            FileIcon(file = file, resolveIcon = resolveIcon, size = 58.dp)
            Spacer(Modifier.height(8.dp))
            Text(
                text = itemTitle(file),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = itemSubtitle(file),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onOpen) {
                    Icon(
                        imageVector = if (isFileEntry(file)) Icons.Filled.PlayArrow else Icons.Filled.FolderOpen,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                FileActionMenu(canModify = canModify, canFavorite = canFavorite, onAction = onAction)
            }
        }
    }
}

@Composable
private fun FileListItem(
    file: FileInfo,
    canModify: Boolean,
    canFavorite: Boolean,
    resolveIcon: (FileInfo) -> Any,
    onOpen: () -> Unit,
    onAction: (FileAction) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
    ) {
        FileIcon(file = file, resolveIcon = resolveIcon, size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = itemTitle(file),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = itemSubtitle(file),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onOpen) {
            Icon(
                imageVector = if (isFileEntry(file)) Icons.Filled.PlayArrow else Icons.Filled.FolderOpen,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        FileActionMenu(canModify = canModify, canFavorite = canFavorite, onAction = onAction)
    }
}

@Composable
private fun FileIcon(file: FileInfo, resolveIcon: (FileInfo) -> Any, size: androidx.compose.ui.unit.Dp) {
    val icon by produceState<Any?>(initialValue = null, key1 = file.path) {
        value = withContext(Dispatchers.IO) { resolveIcon(file) }
    }
    Box(
        modifier = Modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        when (val loaded = icon) {
            is Bitmap -> androidx.compose.foundation.Image(
                bitmap = loaded.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
            is Int -> androidx.compose.foundation.Image(
                painter = painterResource(loaded),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
            else -> androidx.compose.foundation.Image(
                painter = painterResource(
                    if (file.type == FileInfo.Type.DIRECTORY) R.drawable.container_folder else R.drawable.container_file,
                ),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
        }
    }
}

@Composable
private fun FileActionMenu(canModify: Boolean, canFavorite: Boolean, onAction: (FileAction) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (canModify) {
                FileActionEntry(FileAction.Copy, R.string.copy, Icons.Filled.ContentCopy, onAction) { expanded = false }
                FileActionEntry(FileAction.Cut, R.string.cut, Icons.Filled.ContentCut, onAction) { expanded = false }
                FileActionEntry(FileAction.Rename, R.string.rename, Icons.Filled.Edit, onAction) { expanded = false }
                FileActionEntry(FileAction.Remove, R.string.remove, Icons.Filled.Delete, onAction) { expanded = false }
                if (canFavorite) {
                    FileActionEntry(FileAction.Favorite, R.string.add_to_favorites, Icons.Filled.FavoriteBorder, onAction) { expanded = false }
                }
            }
            FileActionEntry(FileAction.Info, R.string.information, Icons.Filled.Info, onAction) { expanded = false }
        }
    }
}

@Composable
private fun FileActionEntry(
    action: FileAction,
    labelRes: Int,
    icon: ImageVector,
    onAction: (FileAction) -> Unit,
    dismiss: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(stringResource(labelRes)) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        onClick = {
            dismiss()
            onAction(action)
        },
    )
}

private fun itemTitle(file: FileInfo): String {
    return if (file.type == FileInfo.Type.DRIVE) {
        "Drive (${file.name})"
    }
    else file.displayName
}

private fun itemSubtitle(file: FileInfo): String {
    val linkInfo = file.linkinfo
    val type = if (linkInfo != null && linkInfo.isDirectory) FileInfo.Type.DIRECTORY else file.type
    return when (type) {
        FileInfo.Type.DIRECTORY -> if (file.itemCount > 0) "${file.itemCount} items" else ""
        FileInfo.Type.FILE -> StringUtils.formatBytes(file.size)
        else -> ""
    }
}

private fun isFileEntry(file: FileInfo): Boolean {
    val linkInfo = file.linkinfo
    return if (linkInfo != null) !linkInfo.isDirectory else file.type == FileInfo.Type.FILE
}
