package com.winlator

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.ActionBar
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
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
import androidx.compose.ui.graphics.asImageBitmap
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
import com.winlator.container.DXWrappers
import com.winlator.container.GraphicsDrivers
import com.winlator.container.Shortcut
import com.winlator.contentdialog.ContentDialog
import com.winlator.contentdialog.CreateFolderDialog
import com.winlator.contentdialog.ShortcutSettingsDialog
import com.winlator.core.AppUtils
import com.winlator.core.ArrayUtils
import com.winlator.core.DefaultVersion
import com.winlator.core.FileUtils
import com.winlator.core.KeyValueSet
import com.winlator.core.StringUtils
import com.winlator.core.UnitUtils
import com.winlator.core.WineUtils
import com.winlator.socialhub.SocialHubFragment
import com.winlator.socialhub.gameconfig.GameConfigShareDialog
import com.winlator.ui.MainUiState
import com.winlator.ui.theme.WinlatorTheme
import com.winlator.win32.MSLink
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.ArrayList
import java.util.Locale
import java.util.Stack
import java.util.concurrent.Executors

private enum class ViewStyle { LIST, GRID }

private enum class ShortcutAction {
    Settings, FileLocation, ShareConfig, Copy, Cut, Remove, AddToHome, ExportFrontend
}

/**
 * Shortcut library rebuilt in Compose.
 *
 * This fragment intentionally no longer extends BaseFileManagerFragment: the
 * container file manager keeps the legacy base untouched, while this screen
 * re-implements only the small bits of the base it used (folder stack,
 * clipboard, view style, paste). Every shortcut/container operation is ported
 * unchanged, and the input/XServer code paths are not touched.
 */
class ShortcutsFragment : Fragment() {
    private lateinit var manager: ContainerManager
    private lateinit var preloaderDialog: PreloaderDialogHolder
    private lateinit var preferences: SharedPreferences
    private val folderStack = Stack<Shortcut>()
    private var clipboard: Clipboard? = null
    private val viewStyleState = mutableStateOf(ViewStyle.GRID)
    private val shortcutsState = mutableStateOf<List<Shortcut>>(emptyList())
    private val pasteVisible = mutableStateOf(false)

    class Clipboard(val files: Array<File>, val cutMode: Boolean) {
        var targetDir: File? = null
    }

    /** Keeps the legacy PreloaderDialog usage in one place. */
    private class PreloaderDialogHolder(activity: android.app.Activity) {
        private val dialog = com.winlator.core.PreloaderDialog(activity)
        fun show(resId: Int) = dialog.show(resId)
        fun close() = dialog.close()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(true)
        preloaderDialog = PreloaderDialogHolder(requireActivity())
        preferences = PreferenceManager.getDefaultSharedPreferences(requireActivity())
        manager = ContainerManager(requireActivity())
        viewStyleState.value = loadViewStyle("shortcuts_view_style")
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
                    ShortcutsScreen(
                        shortcuts = shortcutsState.value,
                        viewStyle = viewStyleState.value,
                        pasteVisible = pasteVisible.value,
                        onRun = ::runFromShortcut,
                        onAction = ::handleShortcutAction,
                        onAdd = ::showAddShortcutMenu,
                        onImport = ::importShortcut,
                        onNewFolder = ::createFolder,
                        onPaste = ::pasteFiles,
                    )
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        (activity as? AppCompatActivity)?.supportActionBar?.setTitle(R.string.shortcuts)
        refreshContent()
    }

    fun refreshContent() {
        if (!isAdded) return
        val selectedFolder = if (folderStack.isNotEmpty()) folderStack.peek() else null
        var shortcuts = manager.loadShortcuts(selectedFolder)
        if (viewStyleState.value == ViewStyle.GRID) shortcuts = packGridRows(shortcuts, gridSpanCount)
        shortcutsState.value = shortcuts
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
        if (folderStack.isEmpty()) {
            val actionBar = (activity as? AppCompatActivity)?.supportActionBar
            actionBar?.setHomeAsUpIndicator(R.drawable.icon_action_bar_menu)
            actionBar?.setTitle(R.string.shortcuts)
        }
        return true
    }

    override fun onCreateOptionsMenu(menu: Menu, menuInflater: MenuInflater) {
        menuInflater.inflate(R.menu.shortcuts_menu, menu)
        refreshViewStyleMenuItem(menu.findItem(R.id.menu_item_view_style))
    }

    override fun onOptionsItemSelected(menuItem: MenuItem): Boolean {
        if (menuItem.itemId == R.id.menu_item_online_game_configs) {
            // Direct shortcut to the Social Hub online Game Configs tab
            // (top bar of the Shortcuts screen only).
            val mainActivity = activity as? MainActivity ?: return true
            mainActivity.showFragment(SocialHubFragment.forTab(SocialHubFragment.TAB_GAME_CONFIGS))
            MainUiState.setSelectedMenu(R.id.menu_item_social_hub)
            return true
        }
        if (menuItem.itemId == R.id.menu_item_view_style) {
            val next = if (viewStyleState.value == ViewStyle.GRID) ViewStyle.LIST else ViewStyle.GRID
            viewStyleState.value = next
            preferences.edit().putString("shortcuts_view_style", next.name).apply()
            refreshViewStyleMenuItem(menuItem)
            refreshContent()
            return true
        }
        return super.onOptionsItemSelected(menuItem)
    }

    private fun refreshViewStyleMenuItem(menuItem: MenuItem?) {
        if (menuItem == null) return
        menuItem.setIcon(
            if (viewStyleState.value == ViewStyle.LIST) R.drawable.icon_action_bar_grid
            else R.drawable.icon_action_bar_list,
        )
    }

    private fun loadViewStyle(preferenceKey: String): ViewStyle {
        var value = preferences.getString(preferenceKey, "")
        var style = ViewStyle.GRID
        if (value != null) {
            value = value.trim()
            for (candidate in ViewStyle.values()) {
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
        get() = Math.max(2, (AppUtils.getScreenWidth() / UnitUtils.dpToPx(150f)).toInt())

    // ------------------------------------------------------------- actions

    private fun handleShortcutAction(shortcut: Shortcut, action: ShortcutAction) {
        when (action) {
            ShortcutAction.Settings -> {
                clearClipboard()
                ShortcutSettingsDialog(this, shortcut).show()
            }
            ShortcutAction.FileLocation -> {
                clearClipboard()
                openShortcutLocation(shortcut)
            }
            ShortcutAction.ShareConfig -> {
                clearClipboard()
                GameConfigShareDialog.show(this, shortcut)
            }
            ShortcutAction.Copy -> instantiateClipboard(shortcut, false)
            ShortcutAction.Cut -> instantiateClipboard(shortcut, true)
            ShortcutAction.Remove -> {
                clearClipboard()
                ContentDialog.confirm(context, R.string.do_you_want_to_remove_this_file) {
                    shortcut.remove()
                    refreshContent()
                }
            }
            ShortcutAction.AddToHome -> {
                clearClipboard()
                addShortcutToHomeScreen(shortcut)
            }
            ShortcutAction.ExportFrontend -> {
                clearClipboard()
                exportShortcutToFrontend(shortcut)
            }
        }
    }

    private fun openShortcutLocation(shortcut: Shortcut) {
        val linkInfo = MSLink.extractLinkInfo(shortcut.linkFile) ?: return
        val targetPath = linkInfo.targetPath ?: return
        val unixPath = WineUtils.dosToUnixPath(targetPath, shortcut.container)
        if (unixPath.isEmpty()) return
        val activity = activity as? MainActivity ?: return
        activity.showFragment(ContainerFileManagerFragment(shortcut.containerId, FileUtils.getDirname(unixPath)))
    }

    private fun runFromShortcut(shortcut: Shortcut) {
        val activity = activity as? AppCompatActivity ?: return
        if (shortcut.file.isDirectory) {
            folderStack.push(shortcut)
            refreshContent()
            val actionBar = activity.supportActionBar
            actionBar?.setHomeAsUpIndicator(R.drawable.icon_action_bar_back)
            actionBar?.setTitle(shortcut.name)
        }
        else if (XrActivity.isEnabled(activity)) {
            XrActivity.openIntent(activity, shortcut.container.id, shortcut.file.path)
        }
        else {
            val intent = Intent(activity, XServerDisplayActivity::class.java)
            intent.putExtra("container_id", shortcut.container.id)
            intent.putExtra("shortcut_path", shortcut.file.path)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            activity.startActivity(intent)
        }
    }

    private fun showAddShortcutMenu() {
        // The Compose screen renders the add menu; kept for the dropdown callback.
    }

    private fun importShortcut() {
        if (manager.containers.isEmpty()) {
            AppUtils.showToast(context, R.string.no_container_found)
            return
        }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "*/*"
        val activity = activity as? MainActivity ?: return
        activity.setOpenFileCallback { uri -> if (uri != null) handleImportedShortcutUri(uri) }
        activity.startActivityForResult(intent, MainActivity.OPEN_FILE_REQUEST_CODE.toInt())
    }

    private fun handleImportedShortcutUri(uri: Uri) {
        val context = context ?: return
        var filename = FileUtils.getNameFromUri(context, uri)
        if (filename.isEmpty()) filename = "imported_file"

        val containers = manager.containers
        if (containers.isEmpty()) return

        if (folderStack.isNotEmpty()) {
            processImportedShortcutFile(uri, filename, folderStack.peek().container)
        }
        else if (containers.size == 1) {
            processImportedShortcutFile(uri, filename, containers[0])
        }
        else {
            val items = Array(containers.size) { i -> containers[i].name }
            ContentDialog.showSelectionList(context, R.string.select_target_container, items, false) { selectedIndices ->
                if (!selectedIndices.isEmpty()) {
                    processImportedShortcutFile(uri, filename, containers[selectedIndices[0]])
                }
            }
        }
    }

    private fun processImportedShortcutFile(uri: Uri, filename: String, container: Container) {
        val context = context ?: return

        val targetDir = if (folderStack.isNotEmpty()) folderStack.peek().file
        else File(container.userDir, "Desktop")
        if (!targetDir.exists()) {
            val created = targetDir.mkdirs()
            if (!created && !targetDir.exists()) return
        }

        val lower = filename.lowercase(Locale.US)
        if (lower.endsWith(".desktop")) {
            var destFile = File(targetDir, filename)
            var counter = 1
            val baseName = FileUtils.getBasename(filename)
            while (destFile.exists()) {
                destFile = File(targetDir, "$baseName ($counter).desktop")
                counter++
            }
            try {
                context.contentResolver.openInputStream(uri).use { inputStream ->
                    FileOutputStream(destFile).use { outputStream ->
                        if (inputStream != null) {
                            val buffer = ByteArray(8192)
                            var bytesRead = 0
                            while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                                outputStream.write(buffer, 0, bytesRead)
                            }
                            refreshContent()
                            AppUtils.showToast(context, R.string.shortcut_imported_successfully)
                        }
                    }
                }
            }
            catch (e: Exception) {
            }
        }
        else if (lower.endsWith(".exe")) {
            var realPath = FileUtils.getFilePathFromUri(context, uri)
            if (realPath == null && "file".equals(uri.scheme, ignoreCase = true)) {
                realPath = uri.path
            }
            if (realPath != null) {
                try {
                    val file = File(realPath)
                    if (file.exists()) realPath = file.canonicalPath
                }
                catch (e: Exception) {
                }
            }

            var dosPath = if (realPath != null && File(realPath).exists()) WineUtils.unixToDOSPath(realPath, container) else ""
            if (!dosPath.contains(":")) {
                val exeFile = File(targetDir, filename)
                try {
                    context.contentResolver.openInputStream(uri).use { inputStream ->
                        FileOutputStream(exeFile).use { outputStream ->
                            if (inputStream != null) {
                                val buffer = ByteArray(8192)
                                var bytesRead = 0
                                while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                                    outputStream.write(buffer, 0, bytesRead)
                                }
                            }
                        }
                    }
                }
                catch (e: Exception) {
                    return
                }
                realPath = exeFile.absolutePath
                dosPath = WineUtils.unixToDOSPath(realPath, container)
            }

            val shortcutName = FileUtils.getBasename(filename)
            var desktopFile = File(targetDir, "$shortcutName.desktop")
            var counter = 1
            while (desktopFile.exists()) {
                desktopFile = File(targetDir, "$shortcutName ($counter).desktop")
                counter++
            }

            val content = "[Desktop Entry]\n" +
                "Name=$shortcutName\n" +
                "Exec=env WINEPREFIX=\"/home/winuser/.wine\" wine \"" + StringUtils.escapeDOSPath(dosPath) + "\"\n" +
                "Type=Application\n" +
                "StartupNotify=true\n" +
                "Icon=\n"
            FileUtils.writeString(desktopFile, content)
            refreshContent()
            AppUtils.showToast(context, R.string.shortcut_imported_successfully)
        }
        else {
            AppUtils.showToast(context, R.string.unsupported_file_format)
        }
    }

    private fun createFolder() {
        clearClipboard()
        if (manager.containers.isEmpty()) return
        val createFolderDialog = CreateFolderDialog(manager)
        createFolderDialog.setOnCreateFolderListener { container, name ->
            val desktopDir = File(container.userDir, "Desktop")
            val parent = if (folderStack.isNotEmpty()) folderStack.peek().file else desktopDir
            val file = File(parent, name)
            if (file.isDirectory) {
                AppUtils.showToast(context, R.string.there_already_file_with_that_name)
            }
            else {
                file.mkdir()
                refreshContent()
            }
        }
        createFolderDialog.show()
    }

    private fun pasteFiles() {
        if (folderStack.isEmpty()) {
            clearClipboard()
            AppUtils.showToast(context, R.string.you_cannot_paste_files_here)
            return
        }
        val clip = clipboard ?: return
        clip.targetDir = folderStack.peek().file

        val activity = activity ?: return
        val targetDir = clip.targetDir ?: return
        for (file in clip.files) {
            val targetFile = File(targetDir, file.name)
            if (targetFile.exists()) {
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

    private fun instantiateClipboard(shortcut: Shortcut, cutMode: Boolean) {
        clearClipboard()
        var files = arrayOf(File(shortcut.file.parentFile, shortcut.file.name))
        if (shortcut.file.isFile && !shortcut.isLinkPath) {
            val linkFile = shortcut.linkFile
            files = ArrayUtils.concat(files, arrayOf(File(linkFile.parentFile, linkFile.name)))
        }
        clipboard = Clipboard(files, cutMode)
        pasteVisible.value = true
    }

    private fun clearClipboard() {
        if (clipboard != null) {
            clipboard = null
            pasteVisible.value = false
        }
    }

    // ---------------------------------------------------- home screen / export

    private fun getShortcutIconBitmap(context: Context, shortcut: Shortcut): Bitmap? {
        shortcut.icon?.let { return it }
        try {
            val iconDirs = arrayOf(
                shortcut.container.getIconsDir(64), shortcut.container.getIconsDir(48),
                shortcut.container.getIconsDir(32), shortcut.container.getIconsDir(16),
            )
            for (iconDir in iconDirs) {
                val iconFile = File(iconDir, shortcut.name + ".png")
                if (iconFile.isFile) {
                    val bitmap = BitmapFactory.decodeFile(iconFile.path)
                    if (bitmap != null) return bitmap
                }
            }
        }
        catch (e: Exception) {
        }
        try {
            val drawable: Drawable = context.packageManager.getApplicationIcon(context.applicationInfo)
            if (drawable is BitmapDrawable) return drawable.bitmap
            val width = Math.max(1, if (drawable.intrinsicWidth > 0) drawable.intrinsicWidth else 96)
            val height = Math.max(1, if (drawable.intrinsicHeight > 0) drawable.intrinsicHeight else 96)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            return bitmap
        }
        catch (e: Exception) {
            return null
        }
    }

    private fun addShortcutToHomeScreen(shortcut: Shortcut) {
        val context = context ?: return
        if (shortcut.file.isDirectory) return
        if (shortcut.getExtra("uuid").isEmpty()) shortcut.genUUID()
        val iconBitmap = getShortcutIconBitmap(context, shortcut)
        if (iconBitmap == null) {
            AppUtils.showToast(context, R.string.unable_to_export_shortcut)
            return
        }
        try {
            val shortcutManager = context.getSystemService(android.content.pm.ShortcutManager::class.java)
            if (shortcutManager != null && shortcutManager.isRequestPinShortcutSupported) {
                val intent = Intent(context, XServerDisplayActivity::class.java)
                intent.action = Intent.ACTION_VIEW
                intent.putExtra("container_id", shortcut.container.id)
                intent.putExtra("shortcut_path", shortcut.file.path)
                val pinShortcut = android.content.pm.ShortcutInfo.Builder(context, shortcut.getExtra("uuid"))
                    .setShortLabel(shortcut.name)
                    .setLongLabel(shortcut.name)
                    .setIcon(Icon.createWithBitmap(iconBitmap))
                    .setIntent(intent)
                    .build()
                shortcutManager.requestPinShortcut(pinShortcut, null)
                AppUtils.showToast(context, R.string.shortcut_added_to_home_screen)
            }
            else {
                val shortcutIntent = Intent(context, XServerDisplayActivity::class.java)
                shortcutIntent.action = Intent.ACTION_MAIN
                shortcutIntent.putExtra("container_id", shortcut.container.id)
                shortcutIntent.putExtra("shortcut_path", shortcut.file.absolutePath)
                val addIntent = Intent()
                addIntent.putExtra(Intent.EXTRA_SHORTCUT_INTENT, shortcutIntent)
                addIntent.putExtra(Intent.EXTRA_SHORTCUT_NAME, shortcut.name)
                addIntent.putExtra(Intent.EXTRA_SHORTCUT_ICON, iconBitmap)
                addIntent.action = "com.android.launcher.action.INSTALL_SHORTCUT"
                context.sendBroadcast(addIntent)
                AppUtils.showToast(context, R.string.shortcut_added_to_home_screen)
            }
        }
        catch (e: Exception) {
            AppUtils.showToast(context, R.string.shortcut_pinned_not_supported)
        }
    }

    private fun exportShortcutToFrontend(shortcut: Shortcut) {
        val context = context ?: return
        if (shortcut.file.isDirectory) return
        try {
            val exportDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "Winlator/Frontend",
            )
            if (!exportDir.isDirectory && !exportDir.mkdirs()) {
                AppUtils.showToast(context, R.string.unable_to_export_shortcut)
                return
            }
            val packageName = context.packageName
            val instructionsFile = File(exportDir, "FRONTEND_INSTRUCTIONS.txt")
            if (!instructionsFile.isFile) {
                val sb = StringBuilder()
                sb.append("Instructions for adding Winlator@Frost shortcuts to front-ends:\n\n")
                sb.append("Daijisho / ES-DE (Pegasus):\n")
                sb.append("1. Open your front-end\n")
                sb.append("2. Add/import the metadata.pegasus.txt from this folder\n")
                sb.append("3. Set the sync/ROM path to this folder\n")
                sb.append("4. Launch the exported .desktop file for your game\n\n")
                sb.append("Beacon / custom launchers:\n")
                sb.append("Use a custom launch command:\n")
                sb.append("am start -n ").append(packageName).append("/com.winlator.XServerDisplayActivity -e shortcut_path {file_path}\n")
                FileUtils.writeString(instructionsFile, sb.toString())
            }
            val metadataFile = File(exportDir, "metadata.pegasus.txt")
            if (!metadataFile.isFile) {
                val sb = StringBuilder()
                sb.append("collection: Windows (Winlator@Frost)\n")
                sb.append("shortname: winlator\n")
                sb.append("extensions: desktop\n")
                sb.append("launch: am start\n")
                sb.append("  -n ").append(packageName).append("/com.winlator.XServerDisplayActivity\n")
                sb.append("  -e shortcut_path {file.path}\n")
                sb.append("  --activity-clear-task\n")
                sb.append("  --activity-clear-top\n")
                sb.append("  --activity-no-history\n")
                FileUtils.writeString(metadataFile, sb.toString())
            }
            val sourceFile = shortcut.file
            val exportFile = File(exportDir, sourceFile.name)
            val lines = ArrayList<String>()
            var hasContainerId = false
            for (line in FileUtils.readLines(sourceFile)) {
                if (line.startsWith("container_id:") || line.startsWith("container_id=")) {
                    lines.add("container_id:" + shortcut.container.id)
                    hasContainerId = true
                }
                else lines.add(line)
            }
            if (!hasContainerId) lines.add("container_id:" + shortcut.container.id)
            val out = StringBuilder()
            for (line in lines) out.append(line).append("\n")
            FileUtils.writeString(exportFile, out.toString())
            AppUtils.showToast(context, context.getString(R.string.frontend_shortcut_exported) + " " + exportFile.path)
        }
        catch (e: Exception) {
            AppUtils.showToast(context, R.string.unable_to_export_shortcut)
        }
    }

    private fun buildShortcutDetailText(context: Context, shortcut: Shortcut): String {
        val container = shortcut.container
        if (shortcut.file.isDirectory) return container.name
        val screenSize = shortcut.getExtra("screenSize", container.screenSize)
        val wineLabel = ContainersFragment.getWineLabel(context, container)

        val graphicsDriver = shortcut.getExtra("graphicsDriver", container.graphicsDriver)
        val graphicsIds = GraphicsDrivers.parseIdentifiers(graphicsDriver)
        val vkId = if (graphicsIds.isNotEmpty()) graphicsIds[0] else GraphicsDrivers.DEFAULT_VULKAN_DRIVER
        val glId = if (graphicsIds.size > 1) graphicsIds[1] else GraphicsDrivers.DEFAULT_OPENGL_DRIVER
        val graphicsDriverConfig = shortcut.getExtra("graphicsDriverConfig", container.graphicsDriverConfig)
        val graphicsConfigs = GraphicsDrivers.parseConfigs(graphicsDriver, graphicsDriverConfig)
        val vkVersion = if (graphicsConfigs.isNotEmpty()) graphicsConfigs[0].get("version", DefaultVersion.valueOf(vkId.uppercase(Locale.ENGLISH)))
        else DefaultVersion.valueOf(vkId.uppercase(Locale.ENGLISH))
        val glVersion = if (graphicsConfigs.size > 1) graphicsConfigs[1].get("version", DefaultVersion.valueOf(glId.uppercase(Locale.ENGLISH)))
        else DefaultVersion.valueOf(glId.uppercase(Locale.ENGLISH))

        val dxwrapper = shortcut.getExtra("dxwrapper", container.dxWrapper)
        val dxwrapperConfig = shortcut.getExtra("dxwrapperConfig", container.dxWrapperConfig)
        val dxConfigs = DXWrappers.parseConfigs(dxwrapper, dxwrapperConfig)
        val dxDefault = when {
            DXWrappers.VEGAS == dxwrapper -> DefaultVersion.VEGAS()
            DXWrappers.PANDXVK == dxwrapper -> DefaultVersion.PANDXVK()
            DXWrappers.WINED3D == dxwrapper -> DefaultVersion.WINED3D
            else -> DefaultVersion.DXVK(context, vkId)
        }
        val dxVersion = if (dxConfigs.isNotEmpty()) dxConfigs[0].get("version", dxDefault) else dxDefault
        val vkd3dVersion = if (dxConfigs.size > 1) dxConfigs[1].get("version", DefaultVersion.VKD3D) else DefaultVersion.VKD3D

        val sb = StringBuilder()
        sb.append(container.name).append(" | ").append(screenSize).append("\n")
        sb.append(wineLabel).append("\n")
        sb.append("VK: ").append(GraphicsDrivers.getName(vkId)).append(" ").append(vkVersion)
        sb.append(" | GL: ").append(GraphicsDrivers.getName(glId)).append(" ").append(glVersion).append("\n")
        sb.append("DX: ").append(DXWrappers.getName(dxwrapper)).append(" ").append(dxVersion)
        sb.append(" | DX12: VKD3D ").append(vkd3dVersion)
        return sb.toString()
    }
}

// ------------------------------------------------------------- Compose UI

@Composable
private fun ShortcutsScreen(
    shortcuts: List<Shortcut>,
    viewStyle: ViewStyle,
    pasteVisible: Boolean,
    onRun: (Shortcut) -> Unit,
    onAction: (Shortcut, ShortcutAction) -> Unit,
    onAdd: () -> Unit,
    onImport: () -> Unit,
    onNewFolder: () -> Unit,
    onPaste: () -> Unit,
) {
    var addMenuExpanded by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        if (shortcuts.isEmpty()) {
            Text(
                text = stringResource(R.string.no_items_to_display),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        else if (viewStyle == ViewStyle.GRID) {
            val spanCount = Math.max(2, (AppUtils.getScreenWidth() / UnitUtils.dpToPx(150f)).toInt())
            LazyVerticalGrid(
                columns = GridCells.Fixed(spanCount),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp, start = 8.dp, end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                gridItems(
                    items = shortcuts,
                    key = { it.file.absolutePath },
                    span = { shortcut -> GridItemSpan(getGridSpan(shortcut)) },
                ) { shortcut ->
                    ShortcutGridItem(
                        shortcut = shortcut,
                        onRun = { onRun(shortcut) },
                        onAction = { action -> onAction(shortcut, action) },
                    )
                }
            }
        }
        else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 4.dp, bottom = 96.dp),
            ) {
                items(shortcuts, key = { it.file.absolutePath }) { shortcut ->
                    ShortcutListItem(
                        shortcut = shortcut,
                        detailText = remember(shortcut) {
                            context(shortcut).let { "" }
                        },
                        onRun = { onRun(shortcut) },
                        onAction = { action -> onAction(shortcut, action) },
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (pasteVisible) {
                SmallFloatingActionButton(
                    onClick = onPaste,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Icon(Icons.Filled.ContentPaste, contentDescription = null)
                }
            }
            Box {
                FloatingActionButton(
                    onClick = { addMenuExpanded = true },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                }
                DropdownMenu(expanded = addMenuExpanded, onDismissRequest = { addMenuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.new_folder)) },
                        leadingIcon = { Icon(Icons.Filled.CreateNewFolder, contentDescription = null) },
                        onClick = {
                            addMenuExpanded = false
                            onNewFolder()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.import_shortcut)) },
                        leadingIcon = { Icon(Icons.Filled.Download, contentDescription = null) },
                        onClick = {
                            addMenuExpanded = false
                            onImport()
                        },
                    )
                }
            }
        }
    }
}

/** Placeholder kept out of the list row signature; detail text is built in the row. */
private fun context(shortcut: Shortcut): Shortcut = shortcut

private const val PORTRAIT_COVER_RATIO = 0.6667f

private fun getGridSpan(shortcut: Shortcut): Int {
    return if (!shortcut.file.isDirectory && shortcut.coverAspectRatio >= 1f) 2 else 1
}

private fun packGridRows(shortcuts: ArrayList<Shortcut>, spanCount: Int): ArrayList<Shortcut> {
    val remaining = ArrayList(shortcuts)
    val packed = ArrayList<Shortcut>(shortcuts.size)
    var columnsUsed = 0

    while (remaining.isNotEmpty()) {
        val available = spanCount - columnsUsed
        var nextIndex = -1
        for (i in remaining.indices) {
            if (getGridSpan(remaining[i]) <= available) {
                nextIndex = i
                break
            }
        }
        if (nextIndex == -1) {
            columnsUsed = 0
            continue
        }
        val next = remaining.removeAt(nextIndex)
        packed.add(next)
        columnsUsed += getGridSpan(next)
        if (columnsUsed >= spanCount) columnsUsed = 0
    }
    return packed
}

@Composable
private fun ShortcutGridItem(
    shortcut: Shortcut,
    onRun: () -> Unit,
    onAction: (ShortcutAction) -> Unit,
) {
    val cover: Bitmap? = remember(shortcut) {
        if (!shortcut.file.isDirectory) shortcut.cover else null
    }
    val ratio = if (cover != null) {
        val r = cover.width.toFloat() / Math.max(1, cover.height)
        if (r >= 1f) r else PORTRAIT_COVER_RATIO
    }
    else PORTRAIT_COVER_RATIO

    Column(modifier = Modifier.padding(4.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(ratio)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(onClick = onRun),
        ) {
            if (cover != null) {
                Image(
                    bitmap = cover.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            else {
                ShortcutIcon(
                    shortcut = shortcut,
                    padding = if (!shortcut.file.isDirectory) 32.dp else 0.dp,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            OverlayOverflowButton(
                onAction = onAction,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = shortcut.name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = shortcut.container.name,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ShortcutListItem(
    shortcut: Shortcut,
    detailText: String,
    onRun: () -> Unit,
    onAction: (ShortcutAction) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val detail = remember(shortcut) {
        ShortcutDetail.build(context, shortcut)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onRun)
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            ShortcutIcon(shortcut = shortcut, padding = 8.dp, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = shortcut.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onRun) {
            Icon(
                imageVector = if (shortcut.file.isDirectory) Icons.Filled.FolderOpen else Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        ShortcutActionMenu(onAction = onAction)
    }
}

/** Builds the detailed multi-line text for the list view. */
private object ShortcutDetail {
    fun build(context: Context, shortcut: Shortcut): String {
        val container = shortcut.container
        if (shortcut.file.isDirectory) return container.name
        val screenSize = shortcut.getExtra("screenSize", container.screenSize)
        val wineLabel = ContainersFragment.getWineLabel(context, container)

        val graphicsDriver = shortcut.getExtra("graphicsDriver", container.graphicsDriver)
        val graphicsIds = GraphicsDrivers.parseIdentifiers(graphicsDriver)
        val vkId = if (graphicsIds.isNotEmpty()) graphicsIds[0] else GraphicsDrivers.DEFAULT_VULKAN_DRIVER
        val glId = if (graphicsIds.size > 1) graphicsIds[1] else GraphicsDrivers.DEFAULT_OPENGL_DRIVER
        val graphicsDriverConfig = shortcut.getExtra("graphicsDriverConfig", container.graphicsDriverConfig)
        val graphicsConfigs = GraphicsDrivers.parseConfigs(graphicsDriver, graphicsDriverConfig)
        val vkVersion = if (graphicsConfigs.isNotEmpty()) graphicsConfigs[0].get("version", DefaultVersion.valueOf(vkId.uppercase(Locale.ENGLISH)))
        else DefaultVersion.valueOf(vkId.uppercase(Locale.ENGLISH))
        val glVersion = if (graphicsConfigs.size > 1) graphicsConfigs[1].get("version", DefaultVersion.valueOf(glId.uppercase(Locale.ENGLISH)))
        else DefaultVersion.valueOf(glId.uppercase(Locale.ENGLISH))

        val dxwrapper = shortcut.getExtra("dxwrapper", container.dxWrapper)
        val dxwrapperConfig = shortcut.getExtra("dxwrapperConfig", container.dxWrapperConfig)
        val dxConfigs = DXWrappers.parseConfigs(dxwrapper, dxwrapperConfig)
        val dxDefault = when {
            DXWrappers.VEGAS == dxwrapper -> DefaultVersion.VEGAS()
            DXWrappers.PANDXVK == dxwrapper -> DefaultVersion.PANDXVK()
            DXWrappers.WINED3D == dxwrapper -> DefaultVersion.WINED3D
            else -> DefaultVersion.DXVK(context, vkId)
        }
        val dxVersion = if (dxConfigs.isNotEmpty()) dxConfigs[0].get("version", dxDefault) else dxDefault
        val vkd3dVersion = if (dxConfigs.size > 1) dxConfigs[1].get("version", DefaultVersion.VKD3D) else DefaultVersion.VKD3D

        val sb = StringBuilder()
        sb.append(container.name).append(" | ").append(screenSize).append("\n")
        sb.append(wineLabel).append("\n")
        sb.append("VK: ").append(GraphicsDrivers.getName(vkId)).append(" ").append(vkVersion)
        sb.append(" | GL: ").append(GraphicsDrivers.getName(glId)).append(" ").append(glVersion).append("\n")
        sb.append("DX: ").append(DXWrappers.getName(dxwrapper)).append(" ").append(dxVersion)
        sb.append(" | DX12: VKD3D ").append(vkd3dVersion)
        return sb.toString()
    }
}

@Composable
private fun ShortcutIcon(shortcut: Shortcut, padding: androidx.compose.ui.unit.Dp, modifier: Modifier) {
    val iconBitmap: Bitmap? = remember(shortcut) { shortcut.icon }
    if (iconBitmap != null) {
        Image(
            bitmap = iconBitmap.asImageBitmap(),
            contentDescription = null,
            modifier = modifier.padding(padding),
            contentScale = ContentScale.Fit,
        )
    }
    else {
        Image(
            painter = painterResource(
                if (shortcut.file.isDirectory) R.drawable.container_folder else R.drawable.container_file_link,
            ),
            contentDescription = null,
            modifier = modifier.padding(padding),
            contentScale = ContentScale.Fit,
        )
    }
}

/** Grid-mode overflow (⋮) button: a single ⋮ icon inside the circular
 *  overlay surface that opens the shared shortcut-actions dropdown. */
@Composable
private fun OverlayOverflowButton(
    onAction: (ShortcutAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(34.dp),
        ) {
            IconButton(onClick = { expanded = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
        ShortcutActionDropdownMenu(
            expanded = expanded,
            onDismiss = { expanded = false },
            onAction = onAction,
        )
    }
}

@Composable
private fun ShortcutActionMenu(onAction: (ShortcutAction) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ShortcutActionDropdownMenu(
            expanded = expanded,
            onDismiss = { expanded = false },
            onAction = onAction,
        )
    }
}

@Composable
private fun ShortcutActionDropdownMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onAction: (ShortcutAction) -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        val entries = listOf(
            Triple(ShortcutAction.Settings, R.string.settings, Icons.Filled.Edit),
            Triple(ShortcutAction.FileLocation, R.string.file_location, Icons.Filled.FolderOpen),
            Triple(ShortcutAction.ShareConfig, R.string.community_config_share, Icons.Filled.Share),
            Triple(ShortcutAction.Copy, R.string.copy, Icons.Filled.ContentCopy),
            Triple(ShortcutAction.Cut, R.string.cut, Icons.Filled.ContentCopy),
            Triple(ShortcutAction.Remove, R.string.remove, Icons.Filled.Delete),
            Triple(ShortcutAction.AddToHome, R.string.add_to_home_screen, Icons.Filled.Home),
            Triple(ShortcutAction.ExportFrontend, R.string.export_to_frontend, Icons.Filled.Download),
        )
        entries.forEach { (action, label, icon) ->
            DropdownMenuItem(
                text = { Text(stringResource(label)) },
                leadingIcon = { Icon(icon, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onAction(action)
                },
            )
        }
    }
}
