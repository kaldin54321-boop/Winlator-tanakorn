package com.winlator

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Environment
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import com.winlator.contentdialog.ContentDialog
import com.winlator.core.AppUtils
import com.winlator.core.Callback
import com.winlator.core.FileUtils
import com.winlator.core.HttpUtils
import com.winlator.inputcontrols.ControlsIconStyle
import com.winlator.inputcontrols.ControlsProfile
import com.winlator.inputcontrols.ExternalController
import com.winlator.inputcontrols.IconPackManager
import com.winlator.inputcontrols.InputControlsManager
import com.winlator.ui.theme.WinlatorTheme
import com.winlator.widget.InputControlsView
import com.winlator.widget.SeekBar
import org.json.JSONException
import org.json.JSONObject
import java.util.ArrayList
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Input-controls profile screen rebuilt in Compose.
 *
 * SAFETY: this screen only manages profiles/settings. The on-screen controls
 * editor (`ControlsEditorActivity` + `InputControlsView`) and all DInput/XInput
 * routing (`winhandler`, `xserver`, `xenvironment`) are deliberately untouched;
 * the custom SeekBars are hosted as legacy widgets so their value mappings and
 * save behavior stay bit-identical.
 */
class InputControlsFragment @JvmOverloads constructor(
    private val selectedProfileId: Int = 0,
) : Fragment() {
    private lateinit var manager: InputControlsManager
    private lateinit var preferences: SharedPreferences

    private var currentProfile: ControlsProfile? by mutableStateOf(null)
    private var importProfileCallback: Callback<ControlsProfile>? = null

    private val profilesState = mutableStateOf<List<ControlsProfile>>(emptyList())
    private val controllersState = mutableStateOf<List<ExternalController>>(emptyList())
    private val disableMouseChecked = mutableStateOf(false)
    private val vibrationChecked = mutableStateOf(false)
    private val iconPackText = mutableStateOf<String?>(null)
    private val iconStyle = mutableStateOf(ControlsIconStyle.FUSION)

    private var cursorSpeedBar: SeekBar? = null
    private var overlayOpacityBar: SeekBar? = null

    private val profileImportLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            handleImportedProfiles(uris)
        }

    private val iconPackImportLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) handleIconPackImport(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(false)
        manager = InputControlsManager(requireContext())
        preferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        iconStyle.value = ControlsIconStyle.fromKey(preferences.getString(ControlsIconStyle.PREF_KEY, null))
        currentProfile = if (selectedProfileId > 0) manager.getProfile(selectedProfileId) else null
        loadProfileSpinner()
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
                    val profiles = profilesState.value
                    val profileIndex = profiles.indexOfFirst { it === currentProfile }
                    InputControlsScreen(
                        profiles = profiles,
                        selectedProfileIndex = if (profileIndex >= 0) profileIndex + 1 else 0,
                        controllers = controllersState.value,
                        disableMouseChecked = disableMouseChecked.value,
                        vibrationChecked = vibrationChecked.value,
                        iconPackText = iconPackText.value,
                        iconStyle = iconStyle.value,
                        onProfileSelected = ::onProfileSelected,
                        onCursorBarCreated = ::onCursorBarCreated,
                        onOverlayBarCreated = ::onOverlayBarCreated,
                        onDisableMouseChange = ::onDisableMouseChange,
                        onVibrationChange = ::onVibrationChange,
                        onIconStyleChange = ::onIconStyleChange,
                        onAddProfile = ::addProfile,
                        onEditProfile = ::editProfile,
                        onDuplicateProfile = ::duplicateProfile,
                        onRemoveProfile = ::removeProfile,
                        onOpenProfileFile = ::openProfileFile,
                        onDownloadProfileList = ::downloadProfileList,
                        onExportProfile = ::exportProfile,
                        onOpenControlsEditor = ::openControlsEditor,
                        onOpenIconPacks = ::openIconPacks,
                        onImportIconPack = ::importIconPack,
                        onControllerClick = ::openControllerBindings,
                        onRemoveController = ::removeController,
                    )
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        (activity as? AppCompatActivity)?.supportActionBar?.setTitle(R.string.input_controls)
        updateLayout()
        refreshIconPackCount()
    }

    override fun onStart() {
        super.onStart()
        updateLayout()
        refreshIconPackCount()
    }

    // ------------------------------------------------------- legacy widgets

    private fun onProfileSelected(index: Int) {
        val profiles = profilesState.value
        currentProfile = if (index > 0 && index - 1 < profiles.size) profiles[index - 1] else null
        updateLayout()
    }

    private fun onCursorBarCreated(bar: SeekBar) {
        cursorSpeedBar = bar
        bar.setStep(1f)
        bar.setMinValue(10f)
        bar.setMaxValue(250f)
        bar.suffix = "%"
        bar.setOnValueChangeListener(object : SeekBar.OnValueChangeListener {
            override fun onValueChangeListener(seekBar: SeekBar, value: Float) {
                currentProfile?.let { profile ->
                    profile.cursorSpeed = value / 100.0f
                    profile.save()
                }
            }
        })
        val profile = currentProfile
        bar.value = if (profile != null) profile.cursorSpeed * 100f else 100f
    }

    private fun onOverlayBarCreated(bar: SeekBar) {
        overlayOpacityBar = bar
        bar.setStep(5f)
        bar.setMinValue(10f)
        bar.setMaxValue(100f)
        bar.suffix = "%"
        bar.setOnValueChangeListener(object : SeekBar.OnValueChangeListener {
            override fun onValueChangeListener(seekBar: SeekBar, value: Float) {
                preferences.edit().putFloat("overlay_opacity", value / 100.0f).apply()
            }
        })
        bar.value = preferences.getFloat("overlay_opacity", InputControlsView.DEFAULT_OVERLAY_OPACITY) * 100f
    }

    private fun loadProfileSpinner() {
        profilesState.value = manager.profiles
    }

    private fun updateLayout() {
        val profile = currentProfile
        if (profile != null) {
            cursorSpeedBar?.value = profile.cursorSpeed * 100f
            disableMouseChecked.value = profile.isDisableMouseInput
            vibrationChecked.value = profile.isVibration
        }
        else {
            cursorSpeedBar?.value = 100f
            disableMouseChecked.value = false
            vibrationChecked.value = false
        }
        reloadExternalControllers()
    }

    private fun onDisableMouseChange(isChecked: Boolean) {
        disableMouseChecked.value = isChecked
        currentProfile?.let { profile ->
            profile.setDisableMouseInput(isChecked)
            profile.save()
        }
    }

    private fun onVibrationChange(isChecked: Boolean) {
        vibrationChecked.value = isChecked
        currentProfile?.let { profile ->
            profile.setVibration(isChecked)
            profile.save()
        }
    }

    private fun onIconStyleChange(style: ControlsIconStyle) {
        iconStyle.value = style
        preferences.edit().putString(ControlsIconStyle.PREF_KEY, style.key()).apply()
    }

    private fun reloadExternalControllers() {
        val connectedControllers = ExternalController.getControllers()
        val controllers: ArrayList<ExternalController> =
            currentProfile?.loadControllers() ?: ArrayList()
        for (controller in connectedControllers) {
            if (!controllers.contains(controller)) controllers.add(controller)
        }
        controllersState.value = controllers
    }

    private fun refreshIconPackCount() {
        val context = context ?: return
        try {
            val packs = IconPackManager.getPacks(context)
            var totalIcons = 0
            for (pack in packs) totalIcons += pack.iconCount
            iconPackText.value = if (packs.isEmpty()) {
                context.getString(R.string.no_icon_packs)
            }
            else {
                context.getString(R.string.icon_pack_count, packs.size, totalIcons)
            }
        }
        catch (e: Exception) {
            iconPackText.value = context.getString(R.string.no_icon_packs)
        }
    }

    // ------------------------------------------------------------ profile ops

    private fun addProfile() {
        val context = context ?: return
        ContentDialog.prompt(context, R.string.profile_name, null) { name ->
            currentProfile = manager.createProfile(name)
            loadProfileSpinner()
            updateLayout()
        }
    }

    private fun editProfile() {
        val context = context ?: return
        val profile = currentProfile
        if (profile != null) {
            ContentDialog.prompt(context, R.string.profile_name, profile.name) { name ->
                profile.name = name
                profile.save()
                loadProfileSpinner()
            }
        }
        else AppUtils.showToast(context, R.string.no_profile_selected)
    }

    private fun duplicateProfile() {
        val context = context ?: return
        val profile = currentProfile
        if (profile != null) {
            ContentDialog.confirm(context, R.string.do_you_want_to_duplicate_this_profile) {
                currentProfile = manager.duplicateProfile(profile)
                loadProfileSpinner()
                updateLayout()
            }
        }
        else AppUtils.showToast(context, R.string.no_profile_selected)
    }

    private fun removeProfile() {
        val context = context ?: return
        val profile = currentProfile
        if (profile != null) {
            ContentDialog.confirm(context, R.string.do_you_want_to_remove_this_profile) {
                manager.removeProfile(profile)
                currentProfile = null
                loadProfileSpinner()
                updateLayout()
            }
        }
        else AppUtils.showToast(context, R.string.no_profile_selected)
    }

    private fun exportProfile() {
        val context = context ?: return
        val profile = currentProfile
        if (profile != null) {
            val exportedFile = manager.exportProfile(profile)
            if (exportedFile != null) {
                val path = exportedFile.path.substring(exportedFile.path.indexOf(Environment.DIRECTORY_DOWNLOADS))
                AppUtils.showToast(context, context.getString(R.string.profile_exported_to) + " " + path)
            }
        }
        else AppUtils.showToast(context, R.string.no_profile_selected)
    }

    private fun openControlsEditor() {
        val context = context ?: return
        val profile = currentProfile
        if (profile != null) {
            val intent = Intent(context, ControlsEditorActivity::class.java)
            intent.putExtra("profile_id", profile.id)
            startActivity(intent)
        }
        else AppUtils.showToast(context, R.string.no_profile_selected)
    }

    private fun openIconPacks() {
        val context = context ?: return
        startActivity(Intent(context, IconPacksActivity::class.java))
    }

    private fun importIconPack() {
        iconPackImportLauncher.launch(arrayOf("*/*"))
    }

    private fun openControllerBindings(controller: ExternalController) {
        val context = context ?: return
        val profile = currentProfile
        if (profile != null) {
            val intent = Intent(context, ExternalControllerBindingsActivity::class.java)
            intent.putExtra("profile_id", profile.id)
            intent.putExtra("controller_id", controller.id)
            startActivity(intent)
        }
        else AppUtils.showToast(context, R.string.no_profile_selected)
    }

    private fun removeController(controller: ExternalController) {
        val context = context ?: return
        ContentDialog.confirm(context, R.string.do_you_want_to_remove_this_controller) {
            currentProfile?.let { profile ->
                profile.removeController(controller)
                profile.save()
                reloadExternalControllers()
            }
        }
    }

    // ---------------------------------------------------------------- import

    private fun openProfileFile() {
        importProfileCallback = Callback { importedProfile ->
            currentProfile = importedProfile
            loadProfileSpinner()
            updateLayout()
        }
        profileImportLauncher.launch(arrayOf("*/*"))
    }

    private fun handleImportedProfiles(uris: List<android.net.Uri>) {
        val context = context ?: return
        var lastImported: ControlsProfile? = null
        var failed = 0
        for (uri in uris) {
            try {
                val importedProfile = manager.importProfile(JSONObject(FileUtils.readString(context, uri)))
                if (importedProfile != null) lastImported = importedProfile else failed++
            }
            catch (e: Exception) {
                failed++
            }
        }

        if (lastImported != null) importProfileCallback?.call(lastImported)
        if (failed > 0) {
            var message = context.getString(R.string.unable_to_import_profile)
            if (uris.size > 1) message += " (" + failed + "/" + uris.size + ")"
            AppUtils.showToast(context, message)
        }
        importProfileCallback = null
    }

    private fun handleIconPackImport(uri: android.net.Uri) {
        val context = context ?: return
        try {
            val imported = IconPackManager.importPack(context, uri, null)
            if (imported != null) {
                AppUtils.showToast(context, context.getString(R.string.icon_pack_imported, imported.name))
            }
            else {
                AppUtils.showToast(context, R.string.unable_to_import_icon_pack)
            }
        }
        catch (e: Exception) {
            AppUtils.showToast(context, R.string.unable_to_import_icon_pack)
        }
        refreshIconPackCount()
    }

    private fun downloadSelectedProfiles(items: Array<String>, positions: ArrayList<Int>) {
        val activity = activity as? MainActivity ?: return
        activity.preloaderDialog.show(R.string.downloading_file)
        currentProfile = null
        val processedItemCount = AtomicInteger()

        for (position in positions) {
            HttpUtils.download(String.format(INPUT_CONTROLS_URL, items[position])) { content ->
                try {
                    if (content != null) manager.importProfile(JSONObject(content))
                }
                catch (e: JSONException) {
                }
                if (processedItemCount.incrementAndGet() == positions.size) {
                    activity.runOnUiThread {
                        activity.preloaderDialog.close()
                        loadProfileSpinner()
                        updateLayout()
                    }
                }
            }
        }
    }

    private fun downloadProfileList() {
        val activity = activity as? MainActivity ?: return
        activity.preloaderDialog.show(R.string.loading)
        HttpUtils.download(String.format(INPUT_CONTROLS_URL, "index.txt")) { content ->
            activity.runOnUiThread {
                activity.preloaderDialog.close()
                if (content != null) {
                    val items = content.split("\n").toTypedArray()
                    ContentDialog.showSelectionList(activity, R.string.import_profile, items, true) { positions ->
                        if (positions.isNotEmpty()) {
                            ContentDialog.confirm(activity, R.string.do_you_want_to_download_the_selected_profiles) {
                                downloadSelectedProfiles(items, positions)
                            }
                        }
                    }
                }
                else AppUtils.showToast(activity, R.string.a_network_error_occurred)
            }
        }
    }

    companion object {
        private const val INPUT_CONTROLS_URL = "https://raw.githubusercontent.com/brunodev85/winlator/main/input_controls/%s"
    }
}

// ------------------------------------------------------------- Compose UI

@Composable
private fun InputControlsScreen(
    profiles: List<ControlsProfile>,
    selectedProfileIndex: Int,
    controllers: List<ExternalController>,
    disableMouseChecked: Boolean,
    vibrationChecked: Boolean,
    iconPackText: String?,
    iconStyle: ControlsIconStyle,
    onProfileSelected: (Int) -> Unit,
    onCursorBarCreated: (SeekBar) -> Unit,
    onOverlayBarCreated: (SeekBar) -> Unit,
    onDisableMouseChange: (Boolean) -> Unit,
    onVibrationChange: (Boolean) -> Unit,
    onIconStyleChange: (ControlsIconStyle) -> Unit,
    onAddProfile: () -> Unit,
    onEditProfile: () -> Unit,
    onDuplicateProfile: () -> Unit,
    onRemoveProfile: () -> Unit,
    onOpenProfileFile: () -> Unit,
    onDownloadProfileList: () -> Unit,
    onExportProfile: () -> Unit,
    onOpenControlsEditor: () -> Unit,
    onOpenIconPacks: () -> Unit,
    onImportIconPack: () -> Unit,
    onControllerClick: (ExternalController) -> Unit,
    onRemoveController: (ExternalController) -> Unit,
) {
    var importMenuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        Text(
            text = stringResource(R.string.profile),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            var profileMenuExpanded by remember { mutableStateOf(false) }
            Box(modifier = Modifier.weight(1f)) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { profileMenuExpanded = true },
                ) {
                    Row(
                        modifier = Modifier
                            .height(44.dp)
                            .padding(start = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (selectedProfileIndex > 0 && selectedProfileIndex - 1 < profiles.size) {
                                profiles[selectedProfileIndex - 1].name
                            }
                            else {
                                "-- " + stringResource(R.string.select_profile) + " --"
                            },
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(
                            imageVector = Icons.Filled.ArrowDropDown,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                DropdownMenu(expanded = profileMenuExpanded, onDismissRequest = { profileMenuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text("-- " + stringResource(R.string.select_profile) + " --") },
                        onClick = {
                            profileMenuExpanded = false
                            onProfileSelected(0)
                        },
                    )
                    profiles.forEachIndexed { index, profile ->
                        DropdownMenuItem(
                            text = { Text(profile.name) },
                            onClick = {
                                profileMenuExpanded = false
                                onProfileSelected(index + 1)
                            },
                        )
                    }
                }
            }
            CompactIconButton(Icons.Filled.Add, MaterialTheme.colorScheme.primary, onAddProfile)
            CompactIconButton(Icons.Filled.Edit, MaterialTheme.colorScheme.onSurfaceVariant, onEditProfile)
            CompactIconButton(Icons.Filled.ContentCopy, MaterialTheme.colorScheme.onSurfaceVariant, onDuplicateProfile)
            CompactIconButton(Icons.Filled.Delete, MaterialTheme.colorScheme.onSurfaceVariant, onRemoveProfile)
        }

        Spacer(Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.cursor_speed),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LegacyInputSeekBar(onCreated = onCursorBarCreated)

        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.overlay_opacity),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LegacyInputSeekBar(onCreated = onOverlayBarCreated)

        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.control_style),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ControlsIconStyle.values().forEach { style ->
                val label = stringResource(
                    when (style) {
                        ControlsIconStyle.FUSION -> R.string.control_style_fusion
                        ControlsIconStyle.GLASS -> R.string.control_style_glass
                        ControlsIconStyle.NEON -> R.string.control_style_neon
                    }
                )
                if (style == iconStyle) {
                    Button(onClick = { onIconStyleChange(style) }, modifier = Modifier.weight(1f)) {
                        Text(label)
                    }
                }
                else {
                    OutlinedButton(onClick = { onIconStyleChange(style) }, modifier = Modifier.weight(1f)) {
                        Text(label)
                    }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            Checkbox(checked = disableMouseChecked, onCheckedChange = onDisableMouseChange)
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.disable_mouse_input),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = vibrationChecked, onCheckedChange = onVibrationChange)
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.enable_vibration),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        Spacer(Modifier.height(8.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(modifier = Modifier.weight(1f)) {
                OutlinedButton(
                    onClick = { importMenuExpanded = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.import_profile))
                }
                DropdownMenu(expanded = importMenuExpanded, onDismissRequest = { importMenuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.open_file)) },
                        leadingIcon = { Icon(Icons.Filled.FolderOpen, contentDescription = null) },
                        onClick = {
                            importMenuExpanded = false
                            onOpenProfileFile()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.download_file)) },
                        leadingIcon = { Icon(Icons.Filled.Download, contentDescription = null) },
                        onClick = {
                            importMenuExpanded = false
                            onDownloadProfileList()
                        },
                    )
                }
            }
            Box(modifier = Modifier.weight(1f)) {
                OutlinedButton(onClick = onExportProfile, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.export_profile))
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Button(
            onClick = onOpenControlsEditor,
            modifier = Modifier
                .width(240.dp)
                .align(Alignment.CenterHorizontally),
        ) {
            Text(stringResource(R.string.controls_editor))
        }

        Spacer(Modifier.height(18.dp))
        Text(
            text = stringResource(R.string.icon_packs),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(6.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(8.dp))
        Text(
            text = iconPackText ?: stringResource(R.string.no_icon_packs),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onOpenIconPacks, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.manage_icon_packs))
            }
            OutlinedButton(onClick = onImportIconPack, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.import_icon_pack))
            }
        }

        Spacer(Modifier.height(18.dp))
        Text(
            text = stringResource(R.string.external_controllers),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(6.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(8.dp))

        if (controllers.isEmpty()) {
            Text(
                text = stringResource(R.string.no_items_to_display),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 24.dp),
            )
        }
        else {
            controllers.forEach { controller ->
                ExternalControllerRow(
                    controller = controller,
                    onClick = { onControllerClick(controller) },
                    onRemove = { onRemoveController(controller) },
                )
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** Compact 36dp action button (avoids the 48dp IconButton pitch that left large gaps). */
@Composable
private fun CompactIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun LegacyInputSeekBar(onCreated: (SeekBar) -> Unit) {
    AndroidView(
        modifier = Modifier.fillMaxWidth(),
        factory = { ctx -> SeekBar(ctx).also(onCreated) },
    )
}

@Composable
private fun ExternalControllerRow(
    controller: ExternalController,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    val context = LocalContext.current
    val bindingCount = controller.controllerBindingCount
    val bindingsText = stringResource(R.string.bindings).lowercase(Locale.ENGLISH)
    val tintColor = remember(controller.isConnected) {
        AppUtils.getThemeColor(context, if (controller.isConnected) R.attr.colorAccent else R.attr.colorError)
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clickable(onClick = onClick)
                .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                // Tint the legacy gamepad drawable like the original list item did.
                androidx.compose.foundation.Image(
                    painter = painterResource(R.drawable.icon_gamepad),
                    contentDescription = null,
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color(tintColor)),
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = controller.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "$bindingCount $bindingsText",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (bindingCount > 0) {
                IconButton(onClick = onRemove) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = stringResource(R.string.remove),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
