package com.winlator

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Spinner
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import com.winlator.container.Container
import com.winlator.container.ContainerManager
import com.winlator.core.AppUtils
import com.winlator.core.Callback
import com.winlator.core.FileUtils
import com.winlator.core.PreloaderDialog
import com.winlator.core.TarCompressorUtils
import com.winlator.saves.Save
import com.winlator.saves.SaveManager
import com.winlator.ui.theme.WinlatorTheme
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Save-game manager rebuilt in Compose.
 *
 * All filesystem/archive work (import, export, share, transfer, unregister)
 * keeps the exact behaviour of the original implementation; only the list and
 * its item menu are Compose. The options menu stays on the AppCompat toolbar so
 * [MainActivity] can keep handling "Add Save".
 */
class SavesFragment : Fragment() {
    private lateinit var saveManager: SaveManager
    private lateinit var containerManager: ContainerManager
    private val savesState = mutableStateOf<List<Save>>(emptyList())

    private val importArchiveLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) importSave(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(true)
        containerManager = ContainerManager(requireContext())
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
                    val saves by savesState
                    SavesScreen(
                        saves = saves,
                        onEdit = { save -> (activity as? MainActivity)?.showSaveEditDialog(save) },
                        onTransfer = ::showContainerSelectionDialog,
                        onExport = { save -> exportSave(save, false) },
                        onShare = { save -> exportSave(save, true) },
                        onUnregister = { save ->
                            saveManager.removeSave(save)
                            loadSavesList()
                        },
                    )
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        (activity as? AppCompatActivity)?.supportActionBar?.setTitle(R.string.saves)
        saveManager = SaveManager(requireContext())
        loadSavesList()
    }

    override fun onCreateOptionsMenu(menu: Menu, menuInflater: MenuInflater) {
        menuInflater.inflate(R.menu.saves_menu, menu)
    }

    override fun onOptionsItemSelected(menuItem: MenuItem): Boolean {
        return when (menuItem.itemId) {
            R.id.saves_menu_add -> {
                (activity as? MainActivity)?.showSaveSettingsDialog(null)
                true
            }
            R.id.saves_menu_import -> {
                importArchiveLauncher.launch(arrayOf("*/*"))
                true
            }
            else -> super.onOptionsItemSelected(menuItem)
        }
    }

    fun refreshSavesList() {
        loadSavesList()
    }

    private fun loadSavesList() {
        savesState.value = saveManager.saves
    }

    private fun showContainerSelectionDialog(
        onContainerSelected: Callback<Container>,
        onCancel: Runnable,
    ) {
        val dialogView = LayoutInflater.from(requireContext())
            .inflate(R.layout.container_selection_dialog, null)
        val spinner = dialogView.findViewById<Spinner>(R.id.spinner_container_selection)

        val containers = containerManager.containers
        val adapter = ArrayAdapter<String>(requireContext(), R.layout.spinner_item)
        adapter.setDropDownViewResource(R.layout.spinner_dropdown_item)
        for (container in containers) adapter.add(container.name)
        spinner.adapter = adapter

        com.winlator.widget.ControllerAlertDialogBuilder(requireContext())
            .setTitle(R.string.import_save)
            .setView(dialogView)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val selectedPosition = spinner.selectedItemPosition
                if (selectedPosition >= 0 && selectedPosition < containers.size) {
                    onContainerSelected.call(containers[selectedPosition])
                }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> onCancel.run() }
            .create()
            .show()
    }

    private fun showContainerSelectionDialog(save: Save) {
        val dialogView = LayoutInflater.from(requireContext())
            .inflate(R.layout.container_selection_dialog, null)
        val spinner = dialogView.findViewById<Spinner>(R.id.spinner_container_selection)

        val containers = containerManager.containers
        val adapter = ArrayAdapter<String>(requireContext(), R.layout.spinner_item)
        adapter.setDropDownViewResource(R.layout.spinner_dropdown_item)
        for (container in containers) adapter.add(container.name)
        spinner.adapter = adapter

        com.winlator.widget.ControllerAlertDialogBuilder(requireContext())
            .setTitle(R.string.save_transfer)
            .setView(dialogView)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val selectedPosition = spinner.selectedItemPosition
                if (selectedPosition < 0 || selectedPosition >= containers.size) return@setPositiveButton
                val selectedContainer = containers[selectedPosition]
                try {
                    saveManager.transferSave(save, selectedContainer)
                    loadSavesList()
                    AppUtils.showToast(context, R.string.transfer_complete)
                }
                catch (e: IOException) {
                    AppUtils.showToast(context, R.string.transfer_failed)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun importSave(archiveUri: Uri) {
        val preloaderDialog = PreloaderDialog(activity)
        preloaderDialog.showOnUiThread(R.string.importing_save)

        Thread {
            val ctx = context
            if (ctx == null) {
                preloaderDialog.closeOnUiThread()
                return@Thread
            }
            val tempDir = File(ctx.cacheDir, "import_temp")
            try {
                if (tempDir.exists()) FileUtils.delete(tempDir)
                if (!tempDir.mkdirs()) {
                    AppUtils.showToast(ctx, R.string.import_failed)
                    preloaderDialog.closeOnUiThread()
                    return@Thread
                }

                if (!TarCompressorUtils.extract(TarCompressorUtils.Type.XZ, ctx, archiveUri, tempDir)) {
                    AppUtils.showToast(ctx, R.string.import_failed)
                    preloaderDialog.closeOnUiThread()
                    return@Thread
                }

                val extractedFiles = tempDir.listFiles()
                if (extractedFiles == null || extractedFiles.size != 1 || !extractedFiles[0].isDirectory) {
                    AppUtils.showToast(ctx, R.string.import_failed)
                    preloaderDialog.closeOnUiThread()
                    return@Thread
                }

                val extractedDir = extractedFiles[0]
                val jsonFiles = extractedDir.listFiles { _, name -> name.endsWith(".json") }
                if (jsonFiles == null || jsonFiles.size != 1) {
                    AppUtils.showToast(ctx, R.string.import_failed)
                    preloaderDialog.closeOnUiThread()
                    return@Thread
                }

                val saveData = JSONObject(FileUtils.readString(jsonFiles[0]))
                val title = saveData.getString("Title")
                val savePath = saveData.getString("Path")

                activity?.runOnUiThread {
                    showContainerSelectionDialog(
                        Callback { selectedContainer ->
                            try {
                                if (copyImportedSave(ctx, extractedDir, title, savePath, selectedContainer)) {
                                    AppUtils.showToast(ctx, R.string.import_save_success)
                                    loadSavesList()
                                }
                                else AppUtils.showToast(ctx, R.string.import_failed)
                            }
                            catch (e: Exception) {
                                AppUtils.showToast(ctx, R.string.import_failed)
                            }
                            finally {
                                FileUtils.delete(tempDir)
                                preloaderDialog.closeOnUiThread()
                            }
                        },
                        Runnable {
                            FileUtils.delete(tempDir)
                            preloaderDialog.closeOnUiThread()
                        },
                    )
                }
            }
            catch (e: Exception) {
                AppUtils.showToast(ctx, R.string.import_failed)
                FileUtils.delete(tempDir)
                preloaderDialog.closeOnUiThread()
            }
        }.start()
    }

    /** Copies an extracted save archive into the selected container; returns success. */
    private fun copyImportedSave(
        ctx: Context,
        extractedDir: File,
        title: String,
        savePath: String,
        selectedContainer: Container,
    ): Boolean {
        val destRootDir = File(selectedContainer.rootDir, ".wine/drive_c")
        val driveCIndex = savePath.indexOf("drive_c")
        val relativeSavePath = if (driveCIndex != -1) {
            savePath.substring(driveCIndex + "drive_c/".length)
        }
        else savePath
        val destSaveDir = File(destRootDir, relativeSavePath)

        val parentDir = destSaveDir.parentFile ?: return false
        if (!parentDir.exists() && !parentDir.mkdirs()) return false

        val saveDirectoryToCopy = File(extractedDir, File(savePath).name)
        if (!FileUtils.copy(saveDirectoryToCopy, destSaveDir)) return false

        saveManager.addSave(title, destSaveDir.absolutePath, selectedContainer)
        return true
    }

    private fun exportSave(save: Save, shareAfterExport: Boolean) {
        val preloaderDialog = PreloaderDialog(activity)
        preloaderDialog.showOnUiThread(R.string.exporting_save)

        Thread {
            val ctx = context
            try {
                if (ctx == null) return@Thread
                val saveDirectory = File(save.path)
                if (!saveDirectory.exists() || !saveDirectory.isDirectory) {
                    AppUtils.showToast(ctx, R.string.export_failed)
                    return@Thread
                }

                val saveJsonFile = saveManager.getSaveJsonFile(save)
                if (!saveJsonFile.exists()) {
                    AppUtils.showToast(ctx, R.string.export_failed)
                    return@Thread
                }

                val exportDirectory = getExportDirectory()
                if (!exportDirectory.exists() && !exportDirectory.mkdirs()) {
                    AppUtils.showToast(ctx, R.string.export_failed)
                    return@Thread
                }

                val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
                val archiveName = "${save.title}_$timestamp.tar.xz"
                val exportFile = File(exportDirectory, archiveName)
                val tempExportDir = File(exportDirectory, "temp_${save.title}_$timestamp")

                if (!tempExportDir.exists() && !tempExportDir.mkdirs()) {
                    AppUtils.showToast(ctx, R.string.export_failed)
                    return@Thread
                }

                val copiedJsonFile = File(tempExportDir, saveJsonFile.name)
                if (!FileUtils.copy(saveJsonFile, copiedJsonFile)) {
                    AppUtils.showToast(ctx, R.string.export_failed)
                    return@Thread
                }

                val copiedSaveDirectory = File(tempExportDir, saveDirectory.name)
                if (!FileUtils.copy(saveDirectory, copiedSaveDirectory)) {
                    AppUtils.showToast(ctx, R.string.export_failed)
                    return@Thread
                }

                TarCompressorUtils.compress(TarCompressorUtils.Type.XZ, tempExportDir, exportFile, 3)
                FileUtils.delete(tempExportDir)

                AppUtils.showToast(ctx, R.string.export_complete)
                makeFileVisible(ctx, exportFile)

                if (shareAfterExport) shareExportedFile(ctx, exportFile)
            }
            catch (e: Exception) {
                if (ctx != null) AppUtils.showToast(ctx, R.string.export_failed)
            }
            finally {
                preloaderDialog.closeOnUiThread()
            }
        }.start()
    }

    private fun getExportDirectory(): File {
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return File(downloadsDir, "Winlator/Saves")
    }

    private fun makeFileVisible(ctx: Context, file: File) {
        MediaScannerConnection.scanFile(ctx, arrayOf(file.absolutePath), null) { _, _ -> }
        file.setReadable(true, false)
        file.setWritable(true, false)
    }

    private fun shareExportedFile(ctx: Context, exportFile: File) {
        val shareIntent = Intent(Intent.ACTION_SEND)
        shareIntent.type = "application/octet-stream"
        val fileUri = FileProvider.getUriForFile(ctx, "com.winlator.FileProvider", exportFile)
        shareIntent.putExtra(Intent.EXTRA_STREAM, fileUri)
        shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(shareIntent, ctx.getString(R.string.share)))
    }
}

@Composable
private fun SavesScreen(
    saves: List<Save>,
    onEdit: (Save) -> Unit,
    onTransfer: (Save) -> Unit,
    onExport: (Save) -> Unit,
    onShare: (Save) -> Unit,
    onUnregister: (Save) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        if (saves.isEmpty()) {
            EmptySaves()
        }
        else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(saves, key = { it.file.absolutePath }) { save ->
                    SaveCard(
                        save = save,
                        onEdit = { onEdit(save) },
                        onTransfer = { onTransfer(save) },
                        onExport = { onExport(save) },
                        onShare = { onShare(save) },
                        onUnregister = { onUnregister(save) },
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptySaves() {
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
                imageVector = Icons.Filled.Save,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(42.dp),
            )
        }
        Spacer(Modifier.height(18.dp))
        Text(
            text = stringResource(R.string.no_items_to_display_saves),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun SaveCard(
    save: Save,
    onEdit: () -> Unit,
    onTransfer: () -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onUnregister: () -> Unit,
) {
    var menuExpanded by mutableStateOf(false)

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
                    imageVector = Icons.Filled.Save,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = save.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = save.container?.name ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = stringResource(R.string.more_options),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.edit)) },
                        leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                        onClick = { menuExpanded = false; onEdit() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.transfer)) },
                        leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) },
                        onClick = { menuExpanded = false; onTransfer() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.export)) },
                        leadingIcon = { Icon(Icons.Filled.Download, contentDescription = null) },
                        onClick = { menuExpanded = false; onExport() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.share)) },
                        leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
                        onClick = { menuExpanded = false; onShare() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.unregister)) },
                        leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                        onClick = { menuExpanded = false; onUnregister() },
                    )
                }
            }
        }
    }
}
