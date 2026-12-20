package com.winlator

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Spinner
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import com.winlator.box64.Box64EditPresetDialog
import com.winlator.box64.Box64Preset
import com.winlator.box64.Box64PresetManager
import com.winlator.contentdialog.ContentDialog
import com.winlator.contentdialog.GamepadPlayerConfigDialog
import com.winlator.contentdialog.SoundFontTestDialog
import com.winlator.core.AppUtils
import com.winlator.core.ArrayUtils
import com.winlator.core.DefaultVersion
import com.winlator.core.FileUtils
import com.winlator.core.GeneralComponents
import com.winlator.core.LocaleHelper
import com.winlator.core.PreloaderDialog
import com.winlator.music.AddRadioStationDialog
import com.winlator.music.CountryUtils
import com.winlator.music.MusicLibrary
import com.winlator.music.RadioStation
import com.winlator.music.RadioStationStore
import com.winlator.ui.theme.WinlatorTheme
import com.winlator.widget.ColorPickerView
import com.winlator.widget.LogView
import com.winlator.widget.SeekBar
import com.winlator.winhandler.GamepadHandler
import com.winlator.xenvironment.RootFSInstaller
import org.json.JSONArray
import org.json.JSONException
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Settings screen rebuilt in Compose.
 *
 * The layout — including every dropdown, now a Compose dropdown field fed by
 * the same underlying data APIs the old spinner helpers used — is Compose.
 * Only the custom SeekBar and ColorPickerView stay alive inside [AndroidView]
 * so their exact value mapping is preserved. Every SharedPreferences key,
 * type and default value is preserved.
 */
class SettingsFragment : Fragment() {
    private lateinit var preferences: SharedPreferences
    private var midiDeviceCallbackRegistered = false
    private val radioCountryCodes = ArrayList<String>()

    // Compose dropdown state (replaces the former AndroidView spinners).
    private val soundFontItems = mutableStateOf<List<String>>(emptyList())
    private val soundFontSelected = mutableStateOf("")
    private val midiItems = mutableStateOf<List<String>>(emptyList())
    private val midiSelectedIndex = mutableStateOf(1)
    private val box64PresetItems = mutableStateOf<List<Box64Preset>>(emptyList())
    private val box64PresetSelectedId = mutableStateOf(Box64Preset.DEFAULT)
    private val box64LogsEntries = mutableStateOf<List<String>>(emptyList())
    private val box64LogsSelected = mutableStateOf(0)
    private val gamepadModels = mutableStateOf<List<GamepadHandler.GamepadModel>>(emptyList())
    private val gamepadModelSelectedIndex = mutableStateOf(0)
    private val radioCountries = mutableStateOf<List<CountryUtils.Country>>(emptyList())
    private val radioCountrySelectedIndex = mutableStateOf(0)
    private val languageEntries = mutableStateOf<List<String>>(emptyList())
    private val languageSelectedIndex = mutableStateOf(0)

    // Legacy widget handles hosted through AndroidView.
    private var cursorSpeedBar: SeekBar? = null
    private var cursorSizeBar: SeekBar? = null
    private var cursorColorPicker: ColorPickerView? = null

    // Each anchor keeps the tag consumed by GamepadPlayerConfigDialog.
    private lateinit var gamepadPlayerAnchors: Array<View>
    private var defaultLogPath = ""

    private var oldLCIndex = 0

    private val moveCursorToTouchpoint = mutableStateOf(false)
    private val capturePointerOnExternalMouse = mutableStateOf(true)
    private val openAndroidBrowserFromWine = mutableStateOf(true)
    private val useAndroidClipboardOnWine = mutableStateOf(false)
    private val enableBackgroundWakelock = mutableStateOf(false)
    private val saveMemOnRunFromSteam = mutableStateOf(true)
    private val enableWineDebug = mutableStateOf(false)
    private val useXr = mutableStateOf(true)
    private val saveLogsToFile = mutableStateOf(false)
    private val logFileText = mutableStateOf("")
    private val wineDebugChannels = mutableStateListOf<String>()
    private val radioStations = mutableStateListOf<RadioStation>()
    private val musicTrackCount = mutableStateOf(0)

    private val importMusicFilesLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            onMusicFilesPicked(uris)
        }

    private val importMusicFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            onMusicFolderPicked(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        (activity as? AppCompatActivity)?.supportActionBar?.setTitle(R.string.settings)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val context = requireContext()
        preferences = PreferenceManager.getDefaultSharedPreferences(context)

        gamepadPlayerAnchors = Array(4) { View(context) }
        for (i in 0 until 4) {
            gamepadPlayerAnchors[i].tag = preferences.getString("gamepad_player$i", "")
        }

        moveCursorToTouchpoint.value = preferences.getBoolean("move_cursor_to_touchpoint", false)
        capturePointerOnExternalMouse.value = preferences.getBoolean("capture_pointer_on_external_mouse", true)
        openAndroidBrowserFromWine.value = preferences.getBoolean("open_android_browser_from_wine", true)
        useAndroidClipboardOnWine.value = preferences.getBoolean("use_android_clipboard_on_wine", false)
        enableBackgroundWakelock.value = preferences.getBoolean("enable_background_wakelock", false)
        saveMemOnRunFromSteam.value = preferences.getBoolean("save_mem_on_run_from_steam", true)
        enableWineDebug.value = preferences.getBoolean("enable_wine_debug", false)
        useXr.value = preferences.getBoolean("use_xr", true)
        saveLogsToFile.value = preferences.getBoolean("save_logs_to_file", false)
        defaultLogPath = LogView.getLogFile().path
        logFileText.value = preferences.getString("log_file", defaultLogPath) ?: defaultLogPath

        val channels = preferences.getString("wine_debug_channels", DEFAULT_WINE_DEBUG_CHANNELS) ?: DEFAULT_WINE_DEBUG_CHANNELS
        wineDebugChannels.clear()
        wineDebugChannels.addAll(splitChannels(channels))

        // Dropdown/list data loads off the main thread (same executor +
        // main-handler pattern as the music import): these used to run
        // synchronously inside onCreateView and delayed the first frame
        // on weak devices. State assignments happen back on the UI thread
        // with the same values/selections as the synchronous versions.
        loadSettingsDataAsync()
        refreshBox64Presets()
        loadMidiDevices(preferences.getString("midi_input_device", "auto") ?: "auto")
        box64LogsEntries.value = context.resources.getStringArray(R.array.box64_logs).toList()
        box64LogsSelected.value = preferences.getInt("box64_logs", 0)
            .coerceIn(0, maxOf(0, box64LogsEntries.value.size - 1))
        languageEntries.value = context.resources.getStringArray(R.array.language_entries).toList()
        languageSelectedIndex.value = LocaleHelper.getLocaleIndex(context)
            .coerceIn(0, maxOf(0, languageEntries.value.size - 1))
        oldLCIndex = languageSelectedIndex.value

        return ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                WinlatorTheme {
                    SettingsScreen()
                }
            }
        }
    }

    /** Mirrors java.lang.String.split(",") (trailing empty entries dropped). */
    private fun splitChannels(value: String): List<String> {
        if (value.isEmpty()) return listOf("")
        val parts = value.split(",").toMutableList()
        while (parts.isNotEmpty() && parts.last().isEmpty()) parts.removeAt(parts.size - 1)
        return parts
    }

    // ------------------------------------------------------------ music library

    private fun onMusicFilesPicked(uris: List<Uri>) {
        val context = context ?: return
        if (uris.isEmpty()) {
            AppUtils.showToast(context, R.string.no_music_files_found)
            return
        }
        for (uri in uris) takePersistableRead(uri, context)
        runMusicImport(Callable { MusicLibrary.get(context).importUris(uris) })
    }

    private fun onMusicFolderPicked(treeUri: Uri?) {
        val context = context ?: return
        if (treeUri == null) return
        takePersistableRead(treeUri, context)
        runMusicImport(Callable { MusicLibrary.get(context).importTree(treeUri) })
    }

    private fun takePersistableRead(uri: Uri, context: Context) {
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (ignored: Exception) {
        }
    }

    private fun runMusicImport(task: Callable<Int>) {
        val context = context ?: return
        val activity = activity ?: return

        val dialog = PreloaderDialog(activity)
        dialog.show(R.string.importing_music)
        val handler = Handler(Looper.getMainLooper())
        val executor = Executors.newSingleThreadExecutor()

        executor.execute {
            val result = try {
                task.call()
            } catch (e: Exception) {
                -1
            }
            handler.post {
                dialog.close()
                loadMusicLibrarySummary()
                when {
                    result < 0 -> AppUtils.showToast(context, R.string.unable_to_import_music)
                    result == 0 -> AppUtils.showToast(context, R.string.no_music_files_found)
                    else -> AppUtils.showToast(context, context.getString(R.string.music_import_complete, result))
                }
            }
            executor.shutdown()
        }
    }

    private fun loadMusicLibrarySummary() {
        val context = context ?: return
        musicTrackCount.value = MusicLibrary.get(context).trackCount
    }

    private fun confirmRemoveAllMusic() {
        val context = context ?: return
        if (MusicLibrary.get(context).trackCount == 0) {
            AppUtils.showToast(context, R.string.no_music_imported)
            return
        }
        ContentDialog.confirm(context, R.string.remove_all_music_confirm) {
            MusicLibrary.get(context).clearAll()
            loadMusicLibrarySummary()
        }
    }

    // ------------------------------------------------------------ radio stations

    private fun loadRadioCountries() {
        val context = context ?: return
        val countries = CountryUtils.getCountries()
        radioCountries.value = countries
        radioCountryCodes.clear()
        for (country in countries) radioCountryCodes.add(country.code)

        val selectedCode = CountryUtils.getSelectedCountry(context)
        var selectedPosition = 0
        for (i in radioCountryCodes.indices) {
            if (radioCountryCodes[i] == selectedCode) {
                selectedPosition = i
                break
            }
        }
        radioCountrySelectedIndex.value = selectedPosition
    }

    private fun loadSettingsDataAsync() {
        val context = context ?: return
        val handler = Handler(Looper.getMainLooper())
        val executor = Executors.newSingleThreadExecutor()
        executor.execute {
            try {
                val countries = CountryUtils.getCountries()
                val selectedCountryCode = CountryUtils.getSelectedCountry(context)
                val gamepadModelsList = GamepadHandler.loadGamepadModels(context)
                val soundFontNames = ArrayList<String>()
                soundFontNames.addAll(GeneralComponents.getBuiltinComponentNames(GeneralComponents.Type.SOUNDFONT))
                soundFontNames.addAll(GeneralComponents.getInstalledComponentNames(GeneralComponents.Type.SOUNDFONT, context))
                val savedSoundFont = preferences.getString("soundfont", null)
                val stations = RadioStationStore.getStations(context)
                val trackCount = MusicLibrary.get(context).trackCount

                handler.post {
                    if (!isAdded) return@post
                    radioCountries.value = countries
                    radioCountryCodes.clear()
                    for (country in countries) radioCountryCodes.add(country.code)
                    var countryPosition = 0
                    for (i in radioCountryCodes.indices) {
                        if (radioCountryCodes[i] == selectedCountryCode) {
                            countryPosition = i
                            break
                        }
                    }
                    radioCountrySelectedIndex.value = countryPosition

                    gamepadModels.value = gamepadModelsList
                    val selectedModel = preferences.getString("gamepad_model", "") ?: ""
                    var modelPosition = 0
                    for (i in gamepadModelsList.indices) {
                        if (gamepadModelsList[i].identifier() == selectedModel) {
                            modelPosition = i
                            break
                        }
                    }
                    gamepadModelSelectedIndex.value = modelPosition

                    soundFontItems.value = soundFontNames
                    soundFontSelected.value = when {
                        savedSoundFont != null && soundFontNames.contains(savedSoundFont) -> savedSoundFont
                        soundFontNames.contains(DefaultVersion.SOUNDFONT) -> DefaultVersion.SOUNDFONT
                        else -> soundFontNames.firstOrNull() ?: ""
                    }

                    radioStations.clear()
                    radioStations.addAll(stations)
                    musicTrackCount.value = trackCount
                }
            }
            catch (ignored: Exception) {
            }
            executor.shutdown()
        }
    }

    private fun loadCustomRadioStations() {
        val context = context ?: return
        radioStations.clear()
        radioStations.addAll(RadioStationStore.getStations(context))
    }

    // ------------------------------------------------------------ gamepad

    private fun loadGamepadModelsList() {
        val context = context ?: return
        val models = GamepadHandler.loadGamepadModels(context)
        gamepadModels.value = models

        val selectedModel = preferences.getString("gamepad_model", "") ?: ""
        var selectedPosition = 0
        for (i in models.indices) {
            if (models[i].identifier() == selectedModel) {
                selectedPosition = i
                break
            }
        }
        gamepadModelSelectedIndex.value = selectedPosition
    }

    private fun loadSoundFonts() {
        val context = context ?: return
        val items = ArrayList<String>()
        items.addAll(GeneralComponents.getBuiltinComponentNames(GeneralComponents.Type.SOUNDFONT))
        items.addAll(GeneralComponents.getInstalledComponentNames(GeneralComponents.Type.SOUNDFONT, context))
        // SOUNDFONT is not a versioned type, so the helper's version sort never applies.
        soundFontItems.value = items

        val saved = preferences.getString("soundfont", null)
        soundFontSelected.value = when {
            saved != null && items.contains(saved) -> saved
            items.contains(DefaultVersion.SOUNDFONT) -> DefaultVersion.SOUNDFONT
            else -> items.firstOrNull() ?: ""
        }
    }

    private fun putGamepadPlayerConfigs(editor: SharedPreferences.Editor) {
        for (i in gamepadPlayerAnchors.indices) {
            val config = gamepadPlayerAnchors[i].tag?.toString() ?: ""
            val key = "gamepad_player$i"
            if (config.isNotEmpty()) {
                editor.putString(key, config)
            } else {
                editor.remove(key)
            }
        }
    }

    // ------------------------------------------------------------ box64 preset

    private fun refreshBox64Presets() {
        val context = context ?: return
        val presets = Box64PresetManager.getPresets(context)
        box64PresetItems.value = presets

        val prefId = preferences.getString("box64_preset", Box64Preset.DEFAULT) ?: Box64Preset.DEFAULT
        box64PresetSelectedId.value = if (presets.any { it.id == prefId }) {
            prefId
        }
        else {
            presets.firstOrNull()?.id ?: Box64Preset.DEFAULT
        }
    }

    // ------------------------------------------------------------ MIDI

    private fun currentMidiSelectedValue(): String {
        return when (midiSelectedIndex.value) {
            0 -> "none"
            1 -> "auto"
            else -> midiItems.value.getOrElse(midiSelectedIndex.value) { "auto" }
        }
    }

    private fun loadMidiDevices(selectedValue: String) {
        val context = context ?: return
        val mm = context.getSystemService(Context.MIDI_SERVICE) as MidiManager
        val infos = mm.devices

        if (!midiDeviceCallbackRegistered) {
            midiDeviceCallbackRegistered = true
            mm.registerDeviceCallback(object : MidiManager.DeviceCallback() {
                override fun onDeviceAdded(device: MidiDeviceInfo) {
                    loadMidiDevices(currentMidiSelectedValue())
                }

                override fun onDeviceRemoved(device: MidiDeviceInfo) {
                    loadMidiDevices(currentMidiSelectedValue())
                }
            }, Handler(Looper.getMainLooper()))
        }

        val items = ArrayList<String>()
        items.add(context.getString(R.string.none))
        items.add(context.getString(R.string.auto))

        for (info in infos) {
            if (info.outputPortCount > 0) {
                val properties = info.properties
                items.add(properties.getString(MidiDeviceInfo.PROPERTY_NAME) ?: "MIDI")
            }
        }

        midiItems.value = items
        midiSelectedIndex.value = when {
            selectedValue == "none" -> 0
            selectedValue == "auto" -> 1
            else -> {
                val index = items.indexOf(selectedValue)
                if (index >= 0) index else 1
            }
        }
    }

    // ------------------------------------------------------------ confirm

    private fun confirmSettings() {
        val activity = activity ?: return
        val editor = preferences.edit()
        editor.putString("soundfont", soundFontSelected.value)
        editor.putString("box64_preset", box64PresetSelectedId.value.ifBlank { Box64Preset.DEFAULT })
        editor.putBoolean("move_cursor_to_touchpoint", moveCursorToTouchpoint.value)
        editor.putBoolean("capture_pointer_on_external_mouse", capturePointerOnExternalMouse.value)
        editor.putFloat("cursor_speed", (cursorSpeedBar?.value ?: 100f) / 100.0f)
        editor.putFloat("cursor_scale", (cursorSizeBar?.value ?: 100f) / 100.0f)
        editor.putInt("cursor_color", cursorColorPicker?.color ?: 0xffffff)
        editor.putBoolean("enable_wine_debug", enableWineDebug.value)
        editor.putBoolean("use_xr", useXr.value)
        editor.putInt("box64_logs", box64LogsSelected.value)
        editor.putBoolean("save_logs_to_file", saveLogsToFile.value)
        editor.putBoolean("open_android_browser_from_wine", openAndroidBrowserFromWine.value)
        editor.putBoolean("use_android_clipboard_on_wine", useAndroidClipboardOnWine.value)
        editor.putBoolean("enable_background_wakelock", enableBackgroundWakelock.value)
        editor.putBoolean("save_mem_on_run_from_steam", saveMemOnRunFromSteam.value)
        putGamepadPlayerConfigs(editor)

        val gamepadModel = gamepadModels.value.getOrElse(gamepadModelSelectedIndex.value) { null }
        if (gamepadModel != null && gamepadModel.vendorId > 1 && gamepadModel.productId > 1) {
            editor.putString("gamepad_model", gamepadModel.identifier())
        } else {
            editor.remove("gamepad_model")
        }

        val newLCIndex = languageSelectedIndex.value
        editor.putInt("lc_index", newLCIndex)
        val restartApp = oldLCIndex != newLCIndex

        val midiInputDevicePosition = midiSelectedIndex.value
        editor.putString(
            "midi_input_device",
            when (midiInputDevicePosition) {
                0 -> "none"
                1 -> "auto"
                else -> midiItems.value.getOrElse(midiInputDevicePosition) { "auto" }
            },
        )

        val radioCountryPosition = radioCountrySelectedIndex.value
        if (radioCountryPosition >= 0 && radioCountryPosition < radioCountryCodes.size) {
            editor.putString(CountryUtils.PREF_COUNTRY, radioCountryCodes[radioCountryPosition])
        }

        val logPath = logFileText.value.trim()
        if (logPath != defaultLogPath && logPath.isNotEmpty()) {
            editor.putString("log_file", logPath)
        } else {
            editor.remove("log_file")
        }

        if (wineDebugChannels.isNotEmpty()) {
            editor.putString("wine_debug_channels", wineDebugChannels.joinToString(","))
        } else if (preferences.contains("wine_debug_channels")) {
            editor.remove("wine_debug_channels")
        }

        if (editor.commit()) {
            if (!restartApp && activity is MainActivity) {
                activity.navigateToMenuItem(R.id.menu_item_containers)
            } else {
                AppUtils.restartActivity(activity)
            }
        }
    }

    // ------------------------------------------------------------ Compose UI

    @Composable
    private fun SettingsScreen() {
        val context = LocalContext.current

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 8.dp, bottom = 96.dp),
            ) {
                // ------------------------------------------------------- mouse
                SettingsSection(stringResource(R.string.mouse)) {
                    SettingLabel(stringResource(R.string.cursor_speed))
                    LegacySeekBar { bar ->
                        cursorSpeedBar = bar
                        bar.setStep(1f)
                        bar.setMinValue(10f)
                        bar.setMaxValue(200f)
                        bar.suffix = "%"
                        bar.value = preferences.getFloat("cursor_speed", 1.0f) * 100
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            SettingLabel(stringResource(R.string.cursor_size))
                            LegacySeekBar { bar ->
                                cursorSizeBar = bar
                                bar.setStep(5f)
                                bar.setMinValue(100f)
                                bar.setMaxValue(200f)
                                bar.suffix = "%"
                                bar.value = preferences.getFloat("cursor_scale", 1.0f) * 100
                            }
                        }
                        Column {
                            SettingLabel(stringResource(R.string.color))
                            AndroidView(
                                modifier = Modifier
                                    .width(84.dp)
                                    .height(48.dp),
                                factory = { ctx ->
                                    ColorPickerView(ctx).apply {
                                        setPalette(
                                            0xffffff, 0x000000, 0x651fff, 0xffea00,
                                            0xff9100, 0xf50057, 0x00b0ff, 0x1de9b6,
                                        )
                                        setColor(preferences.getInt("cursor_color", 0xffffff))
                                        cursorColorPicker = this
                                    }
                                },
                            )
                        }
                    }

                    SectionDivider()
                    SettingsCheckbox(
                        text = stringResource(R.string.move_cursor_to_touchpoint),
                        checked = moveCursorToTouchpoint.value,
                    ) { moveCursorToTouchpoint.value = it }
                    SettingsCheckbox(
                        text = stringResource(R.string.capture_pointer_on_external_mouse),
                        checked = capturePointerOnExternalMouse.value,
                    ) { capturePointerOnExternalMouse.value = it }
                }

                // ----------------------------------------------- game controllers
                SettingsSection(stringResource(R.string.game_controllers)) {
                    SettingLabel(stringResource(R.string.gamepad_model))
                    SettingsDropdownField(
                        selectedText = gamepadModels.value.getOrElse(gamepadModelSelectedIndex.value) { null }?.toString() ?: "",
                        items = gamepadModels.value.map { it.toString() },
                    ) { gamepadModelSelectedIndex.value = it }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.player),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.width(8.dp))
                        for (i in 0 until 4) {
                            IconButton(
                                onClick = {
                                    GamepadPlayerConfigDialog(gamepadPlayerAnchors[i], i.toByte()).show()
                                },
                            ) {
                                Image(
                                    painter = painterResource(
                                        when (i) {
                                            0 -> R.drawable.gamepad_player_1
                                            1 -> R.drawable.gamepad_player_2
                                            2 -> R.drawable.gamepad_player_3
                                            else -> R.drawable.gamepad_player_4
                                        },
                                    ),
                                    colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                                    contentDescription = null,
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                        }
                        Spacer(Modifier.width(4.dp))
                        IconButton(
                            onClick = {
                                ContentDialog.confirm(context, R.string.do_you_want_to_reset_configurations) {
                                    for (anchor in gamepadPlayerAnchors) anchor.tag = ""
                                }
                            },
                        ) {
                            Image(
                                painter = painterResource(R.drawable.icon_reset),
                                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                                contentDescription = null,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                }

                // ------------------------------------------------------- sound
                SettingsSection(stringResource(R.string.sound)) {
                    SettingLabel(stringResource(R.string.midi_input_device))
                    SettingsDropdownField(
                        selectedText = midiItems.value.getOrElse(midiSelectedIndex.value) { "" },
                        items = midiItems.value,
                    ) { midiSelectedIndex.value = it }

                    SettingLabel(stringResource(R.string.midi_soundfont))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SettingsDropdownField(
                            selectedText = soundFontSelected.value,
                            items = soundFontItems.value,
                            modifier = Modifier.weight(1f),
                        ) { index ->
                            soundFontSelected.value = soundFontItems.value.getOrElse(index) { "" }
                        }
                        IconButton(
                            onClick = {
                                SoundFontTestDialog(context, soundFontSelected.value).show()
                            },
                        ) {
                            Image(
                                painter = painterResource(R.drawable.icon_piano),
                                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                                contentDescription = null,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                }

                // -------------------------------------------- music and radio
                SettingsSection(stringResource(R.string.music_and_radio)) {
                    Text(
                        text = if (musicTrackCount.value == 0) {
                            stringResource(R.string.no_music_imported)
                        } else {
                            stringResource(R.string.music_library_summary, musicTrackCount.value)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )

                    OutlinedButton(
                        onClick = { importMusicFilesLauncher.launch(MUSIC_MIME_TYPES) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.import_music_files))
                    }
                    OutlinedButton(
                        onClick = { importMusicFolderLauncher.launch(null) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.import_music_folder))
                    }
                    OutlinedButton(
                        onClick = { confirmRemoveAllMusic() },
                        enabled = musicTrackCount.value > 0,
                        modifier = Modifier
                            .fillMaxWidth()
                            .alpha(if (musicTrackCount.value > 0) 1f else 0.4f),
                    ) {
                        Text(stringResource(R.string.remove_all_music))
                    }

                    SectionDivider()
                    SettingLabel(stringResource(R.string.radio_country))
                    SettingsDropdownField(
                        selectedText = radioCountries.value.getOrElse(radioCountrySelectedIndex.value) { null }?.toString() ?: "",
                        items = radioCountries.value.map { it.toString() },
                    ) { radioCountrySelectedIndex.value = it }

                    SectionDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.custom_radio_stations),
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                AddRadioStationDialog(context) { loadCustomRadioStations() }.show()
                            },
                        ) {
                            Image(
                                painter = painterResource(R.drawable.icon_add),
                                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                                contentDescription = stringResource(R.string.add_radio_station),
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }

                    if (radioStations.isEmpty()) {
                        Text(
                            text = stringResource(R.string.no_items_to_display),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(8.dp),
                        )
                    } else {
                        for (station in radioStations) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Image(
                                    painter = painterResource(R.drawable.icon_radio),
                                    colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                                    contentDescription = stringResource(R.string.radio),
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = station.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                    )
                                    Text(
                                        text = station.url,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        RadioStationStore.removeStation(context, station.url)
                                        loadCustomRadioStations()
                                    },
                                ) {
                                    Image(
                                        painter = painterResource(R.drawable.icon_remove2),
                                        colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                                        contentDescription = stringResource(R.string.remove),
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // ------------------------------------------------------- system
                SettingsSection(stringResource(R.string.system)) {
                    SettingLabel(stringResource(R.string.language))
                    SettingsDropdownField(
                        selectedText = languageEntries.value.getOrElse(languageSelectedIndex.value) { "" },
                        items = languageEntries.value,
                    ) { languageSelectedIndex.value = it }

                    SettingsCheckbox(
                        text = stringResource(R.string.open_android_browser_from_wine),
                        checked = openAndroidBrowserFromWine.value,
                    ) { openAndroidBrowserFromWine.value = it }
                    SettingsCheckbox(
                        text = stringResource(R.string.use_android_clipboard_on_Wine),
                        checked = useAndroidClipboardOnWine.value,
                    ) { useAndroidClipboardOnWine.value = it }
                    SettingsCheckbox(
                        text = stringResource(R.string.enable_background_wakelock),
                        checked = enableBackgroundWakelock.value,
                    ) { enableBackgroundWakelock.value = it }
                    Text(
                        text = stringResource(R.string.enable_background_wakelock_tooltip),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 12.dp),
                    )
                    SettingsCheckbox(
                        text = stringResource(R.string.save_mem_on_run_from_steam),
                        checked = saveMemOnRunFromSteam.value,
                    ) { saveMemOnRunFromSteam.value = it }
                }

                // ------------------------------------------------------- advanced
                SettingsSection(stringResource(R.string.advanced)) {
                    SettingLabel(stringResource(R.string.box64_preset))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SettingsDropdownField(
                            selectedText = box64PresetItems.value.firstOrNull { it.id == box64PresetSelectedId.value }?.toString() ?: "",
                            items = box64PresetItems.value.map { it.toString() },
                            modifier = Modifier.weight(1f),
                        ) { index ->
                            box64PresetSelectedId.value = box64PresetItems.value.getOrElse(index) { null }?.id ?: Box64Preset.DEFAULT
                        }
                        CompactPainterButton(R.drawable.icon_add) {
                            Box64EditPresetDialog(context, null).apply {
                                setOnConfirmCallback { refreshBox64Presets() }
                            }.show()
                        }
                        CompactPainterButton(R.drawable.icon_edit) {
                            Box64EditPresetDialog(
                                context,
                                box64PresetSelectedId.value,
                            ).apply {
                                setOnConfirmCallback { refreshBox64Presets() }
                            }.show()
                        }
                        CompactPainterButton(R.drawable.icon_duplicate) {
                            Box64PresetManager.duplicatePreset(context, box64PresetSelectedId.value)
                            refreshBox64Presets()
                            box64PresetSelectedId.value = box64PresetItems.value.lastOrNull()?.id ?: box64PresetSelectedId.value
                        }
                        CompactPainterButton(R.drawable.icon_remove) {
                            val presetId = box64PresetSelectedId.value
                            if (!presetId.startsWith(Box64Preset.CUSTOM)) {
                                AppUtils.showToast(context, R.string.you_cannot_remove_this_preset)
                                return@CompactPainterButton
                            }
                            ContentDialog.confirm(context, R.string.do_you_want_to_remove_this_preset) {
                                Box64PresetManager.removePreset(context, presetId)
                                refreshBox64Presets()
                            }
                        }
                    }

                    SectionDivider()
                    SettingsCheckbox(
                        text = stringResource(R.string.enable_wine_debug),
                        checked = enableWineDebug.value,
                    ) { enableWineDebug.value = it }
                    WineDebugChannels()
                    if (XrActivity.isSupported()) {
                        SectionDivider()
                        SettingsCheckbox(
                            text = stringResource(R.string.use_xr),
                            checked = useXr.value,
                        ) { useXr.value = it }
                    }

                    SectionDivider()
                    SettingLabel(stringResource(R.string.box64_logs))
                    SettingsDropdownField(
                        selectedText = box64LogsEntries.value.getOrElse(box64LogsSelected.value) { "" },
                        items = box64LogsEntries.value,
                    ) { box64LogsSelected.value = it }
                    SettingsCheckbox(
                        text = stringResource(R.string.save_logs_to_file),
                        checked = saveLogsToFile.value,
                    ) { saveLogsToFile.value = it }
                    if (saveLogsToFile.value) {
                        OutlinedTextField(
                            value = logFileText.value,
                            onValueChange = { logFileText.value = it },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    SectionDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        OutlinedButton(
                            onClick = {
                                ContentDialog.confirm(context, R.string.do_you_want_to_reinstall_system_files) {
                                    RootFSInstaller.install(activity as MainActivity)
                                }
                            },
                        ) {
                            Text(stringResource(R.string.reinstall_system_files))
                        }
                    }
                }
            }

            FloatingActionButton(
                onClick = { confirmSettings() },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Image(
                    painter = painterResource(R.drawable.icon_confirm),
                    colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onPrimary),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }

    @Composable
    private fun WineDebugChannels() {
        val context = LocalContext.current
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = {
                    var jsonArray: JSONArray? = null
                    try {
                        jsonArray = JSONArray(FileUtils.readString(context, "wine_debug_channels.json"))
                    } catch (e: JSONException) {
                    }
                    val items = ArrayUtils.toStringArray(jsonArray ?: JSONArray())
                    ContentDialog.showSelectionList(context, R.string.wine_debug_channel, items, true) { positions ->
                        for (position in positions) {
                            if (!wineDebugChannels.contains(items[position])) {
                                wineDebugChannels.add(items[position])
                            }
                        }
                    }
                },
            ) {
                Image(
                    painter = painterResource(R.drawable.icon_add),
                    colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                )
            }
            IconButton(
                onClick = {
                    wineDebugChannels.clear()
                    wineDebugChannels.addAll(DEFAULT_WINE_DEBUG_CHANNELS.split(","))
                },
            ) {
                Image(
                    painter = painterResource(R.drawable.icon_reset),
                    colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                )
            }
            wineDebugChannels.forEachIndexed { index, channel ->
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 10.dp),
                    ) {
                        Text(channel, style = MaterialTheme.typography.labelLarge)
                        IconButton(onClick = { wineDebugChannels.removeAt(index) }) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.width(6.dp))
            }
        }
    }

    companion object {
        const val DEFAULT_WINE_DEBUG_CHANNELS = "warn,err,fixme"
        const val APP_THEME_LIGHT = 0
        const val APP_THEME_DARK = 1
        const val APP_THEME_SYSTEM = 2

        private val MUSIC_MIME_TYPES = arrayOf(
            "audio/mpeg", "audio/mp3", "audio/x-mp3", "audio/mpeg3", "audio/x-mpeg",
            "audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave",
            "audio/mp4", "audio/m4a", "audio/x-m4a",
        )

        @JvmStatic
        fun resetPreferenceVersions(activity: AppCompatActivity) {
            val preferences = PreferenceManager.getDefaultSharedPreferences(activity)
            val editor = preferences.edit()
            editor.putString("box64_version", DefaultVersion.BOX64)
            editor.remove("current_box64_version")
            editor.remove("current_graphics_driver")
            editor.apply()
        }
    }
}

// ------------------------------------------------------------- Compose helpers

@Composable
private fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(6.dp))
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun SettingLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
private fun SectionDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun SettingsCheckbox(text: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Spacer(Modifier.width(8.dp))
        Text(text = text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Hosts the legacy custom SeekBar so its value/step mapping stays untouched. */
@Composable
private fun LegacySeekBar(onCreated: (SeekBar) -> Unit) {
    AndroidView(
        modifier = Modifier.fillMaxWidth(),
        factory = { ctx -> SeekBar(ctx).also(onCreated) },
    )
}

/** Compact 36dp action button (avoids the 48dp IconButton pitch that left large gaps). */
@Composable
private fun CompactPainterButton(iconRes: Int, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = null,
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
            modifier = Modifier.size(22.dp),
        )
    }
}

/** Compose dropdown field replacing the legacy Android Spinner. */
@Composable
private fun SettingsDropdownField(
    selectedText: String,
    items: List<String>,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit,
) {
    com.winlator.ui.AppDropdownField(
        selectedText = selectedText,
        items = items,
        modifier = modifier,
        onSelect = onSelect,
    )
}
