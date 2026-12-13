package com.winlator

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.text.Html
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.Menu
import android.view.SubMenu
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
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
import androidx.compose.material3.Tab
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import com.winlator.box64.Box64Preset
import com.winlator.box64.Box64PresetManager
import com.winlator.box64.rc.RCManager
import com.winlator.container.Container
import com.winlator.container.ContainerManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.winlator.container.DXWrappers
import com.winlator.container.Drive
import com.winlator.container.GraphicsDriverPicker
import com.winlator.container.GraphicsDrivers
import com.winlator.container.HUDConfig
import com.winlator.contentdialog.AddEnvVarDialog
import com.winlator.contentdialog.AudioDriverConfigDialog
import com.winlator.contentdialog.ContentDialog
import com.winlator.contentdialog.DXVKConfigDialog
import com.winlator.contentdialog.HUDConfigDialog
import com.winlator.contentdialog.PanDXVKConfigDialog
import com.winlator.contentdialog.TurnipConfigDialog
import com.winlator.contentdialog.VKD3DConfigDialog
import com.winlator.contentdialog.VegasConfigDialog
import com.winlator.contentdialog.VirGLConfigDialog
import com.winlator.contentdialog.VortekConfigDialog
import com.winlator.contentdialog.WineD3DConfigDialog
import com.winlator.core.AppUtils
import com.winlator.core.Callback
import com.winlator.core.CpuPerformanceMode
import com.winlator.core.DefaultVersion
import com.winlator.core.EnvVars
import com.winlator.core.FileUtils
import com.winlator.core.GeneralComponents
import com.winlator.core.GPUHelper
import com.winlator.core.GuestMemory
import com.winlator.core.KeyValueSet
import com.winlator.core.PreloaderDialog
import com.winlator.core.StringUtils
import com.winlator.core.WineInfo
import com.winlator.core.WineInstaller
import com.winlator.core.WineLocales
import com.winlator.core.WineRegistryEditor
import com.winlator.core.WineThemeManager
import com.winlator.core.WineTimezones
import com.winlator.core.WineUtils
import com.winlator.ui.theme.WinlatorTheme
import com.winlator.widget.CPUListView
import com.winlator.widget.ColorPickerView
import com.winlator.widget.EnvVarsView
import com.winlator.widget.ImagePickerView
import com.winlator.widget.SeekBar
import com.winlator.win32.MSLogFont
import com.winlator.win32.WinVersions
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.util.ArrayList

/**
 * Container detail / editor screen rebuilt in Compose.
 *
 * The layout is Compose, but every widget whose exact value mapping is driven
 * by a legacy Java helper (Spinner adapters, the custom SeekBar / ColorPicker /
 * ImagePicker, EnvVarsView, CPUListView, the GraphicsDriver/DXWrapper pickers
 * and the TabContent view groups) stays a real Android View hosted through
 * [AndroidView]. All Container getters/setters and save semantics are the same
 * as before.
 */
class ContainerDetailFragment @JvmOverloads constructor(
    private val containerId: Int = 0,
) : Fragment() {

    interface OnContainerCreatedListener {
        fun onContainerCreated(container: Container?)
    }

    private var manager: ContainerManager? = null
    private var container: Container? = null
    private lateinit var preloaderDialog: PreloaderDialog
    private var openDirectoryCallback: Callback<String>? = null
    private var onContainerCreatedListener: OnContainerCreatedListener? = null
    private var creatingContainer = false
    private var confirmButtonVisible = true
    private val confirmButtonVisibleState = mutableStateOf(true)
    private lateinit var preferences: SharedPreferences
    private lateinit var wineInfos: ArrayList<WineInfo>

    // Values that used to live in XML widgets but are plain Compose controls now.
    private var nameText by mutableStateOf("")
    private var lcAllText by mutableStateOf("")
    private var timezoneText by mutableStateOf("")
    private var enableHUD by mutableStateOf(false)
    private var showQuickHUD by mutableStateOf(false)
    private var fullscreenStretched by mutableStateOf(false)
    private var selectedTab by mutableStateOf(0)
    private var desktopThemeLight by mutableStateOf(true)
    private var ramBoosterEnabled by mutableStateOf(false)
    private var ramBoosterToastEnabled by mutableStateOf(true)
    private var ramBoosterManualVisible by mutableStateOf(false)
    private var ramLimiterEnabled by mutableStateOf(false)
    private var ramLimiterDeviceRamText by mutableStateOf("")
    private var cpuAffinityManualVisible by mutableStateOf(false)

    // Legacy widget handles hosted through AndroidView.
    private var screenSizeContainer: View? = null
    private var sScreenSizeView: Spinner? = null
    private val screenSizeSelectedText = mutableStateOf("")
    private val screenSizeItems = mutableStateOf<List<String>>(emptyList())
    // Compose-driven custom-size fields (Star pattern): visibility follows the
    // selected index state instead of the legacy spinner listener, which never
    // fires reliably for the GONE data-holder spinner hosted in AndroidView.
    // Values are mirrored into the legacy EditTexts that getScreenSize reads.
    private val screenSizeSelectedIndex = mutableIntStateOf(0)
    private val customScreenWidth = mutableStateOf("")
    private val customScreenHeight = mutableStateOf("")
    private var etScreenWidthView: EditText? = null
    private var etScreenHeightView: EditText? = null
    private var sWineVersion: Spinner? = null

    // Graphics/DX picker Compose state (mirrors the legacy picker widgets).
    private val graphicsSlotItems = mutableStateListOf<List<String>>()
    private val graphicsSelectedNames = mutableStateListOf<String>()
    private val graphicsSlotConfigs = mutableStateListOf<String>()
    private val dxSlotItems = mutableStateListOf<List<String>>()
    private val dxSelectedNames = mutableStateListOf<String>()
    private val dxSlotConfigs = mutableStateListOf<String>()
    private var dxOldWrapper = ""
    private var sAudioDriver: Spinner? = null
    private var vAudioDriverConfig: View? = null
    private var currentHUDConfig = HUDConfig()
    private var sDesktopBackgroundType: Spinner? = null
    private var ipvDesktopBackgroundImage: ImagePickerView? = null
    private var cpvDesktopBackgroundColor: ColorPickerView? = null
    private var sSystemFont: Spinner? = null
    private var sbLogPixels: SeekBar? = null
    private var sMouseWarpOverride: Spinner? = null
    private var winComponentsTabView: View? = null
    private var envVarsView: EnvVarsView? = null
    private var drivesContainer: LinearLayout? = null
    private var drivesHostView: View? = null
    private var drivesEmptyTextView: TextView? = null
    private var driveItemAdder: ((Drive) -> Unit)? = null
    private var sBox64Preset: Spinner? = null
    private var sBox64Version: Spinner? = null
    private var sRCFile: Spinner? = null
    private var sStartupSelection: Spinner? = null
    private var sWinVersion: Spinner? = null
    private var cpuListView: CPUListView? = null
    private var cpuListViewWoW64: CPUListView? = null
    private var sCpuPerformanceMode: Spinner? = null
    private var sRamBoosterProfile: Spinner? = null
    private var sbRamBoosterCrisis: SeekBar? = null
    private var sbRamBoosterPreCrisis: SeekBar? = null
    private var sbRamBoosterCrisisIntensity: SeekBar? = null
    private var sbRamBoosterPreCrisisIntensity: SeekBar? = null
    private var sbRamLimiterLimit: SeekBar? = null
    private var currentRcfileId = 0

    private var oldGraphicsDriverConfig = ""
    private var selectedGraphicsDriver = ""
    private var oldDXWrapperConfig = ""
    private var selectedDXWrapper = ""

    fun setOnContainerCreatedListener(listener: OnContainerCreatedListener?) {
        onContainerCreatedListener = listener
    }

    fun setConfirmButtonVisible(visible: Boolean) {
        confirmButtonVisible = visible
        confirmButtonVisibleState.value = visible
    }

    fun isCreatingContainer(): Boolean = creatingContainer

    fun submitContainer(): Boolean {
        if (view == null || creatingContainer) return false
        confirmContainer()
        return true
    }

    fun isEditMode(): Boolean = container != null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(false)
        preloaderDialog = PreloaderDialog(requireActivity())
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == MainActivity.OPEN_DIRECTORY_REQUEST_CODE.toInt() && resultCode == Activity.RESULT_OK) {
            if (data != null) {
                val path = FileUtils.getFilePathFromUri(data.data)
                if (path != null && openDirectoryCallback != null) openDirectoryCallback!!.call(path)
            }
            openDirectoryCallback = null
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        (activity as? AppCompatActivity)?.supportActionBar?.setTitle(
            if (isEditMode()) R.string.edit_container else R.string.new_container,
        )
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        parent: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val context = requireContext()
        preferences = PreferenceManager.getDefaultSharedPreferences(context)
        manager = ContainerManager(context)
        container = if (containerId > 0) manager?.getContainerById(containerId) else null
        selectedTab = 0
        currentRcfileId = 0

        nameText = if (isEditMode()) {
            container!!.name
        } else {
            getString(R.string.container) + "-" + manager!!.getNextContainerId()
        }

        wineInfos = WineInstaller.getInstalledWineInfos(context)
        sWineVersion = createSpinner(context)
        if (wineInfos.size > 1) loadWineVersionSpinner(sWineVersion!!, wineInfos)

        setupScreenSize(context)

        oldGraphicsDriverConfig = if (isEditMode()) container!!.graphicsDriverConfig else ""
        selectedGraphicsDriver = if (isEditMode()) container!!.graphicsDriver else GraphicsDrivers.getDefaultDriver(context)
        initGraphicsPickerState(context, selectedGraphicsDriver, oldGraphicsDriverConfig)

        oldDXWrapperConfig = if (isEditMode()) container!!.getDXWrapperConfig() else ""
        selectedDXWrapper = if (isEditMode()) container!!.getDXWrapper() else Container.DEFAULT_DXWRAPPER
        initDXPickerState(context, selectedDXWrapper, oldDXWrapperConfig)

        sAudioDriver = createSpinner(context, R.array.audio_driver_entries)
        AppUtils.setSpinnerSelectionFromIdentifier(
            sAudioDriver!!,
            if (isEditMode()) container!!.audioDriver else Container.DEFAULT_AUDIO_DRIVER,
        )
        vAudioDriverConfig = ImageButton(context).apply {
            setImageResource(R.drawable.icon_audio_settings)
            setColorFilter(AppUtils.getThemeColor(context, R.attr.colorPrimaryVariant))
            background = selectableItemBackground(context)
            // The audio glyph is much denser than the display-settings glyph
            // used by the neighbouring gear buttons, so inset it a bit more
            // to match their perceived size.
            val padding = dpToPx(context, 9)
            setPadding(padding, padding, padding, padding)
            tag = if (isEditMode()) container!!.audioDriverConfig else ""
            setOnClickListener { v -> AudioDriverConfigDialog(v).show() }
        }

        currentHUDConfig = if (isEditMode()) HUDConfig(container!!.getHUDConfig()) else HUDConfig()
        enableHUD = isEditMode() && container!!.isShowHUD
        showQuickHUD = isEditMode() && container!!.isShowQuickHUD
        fullscreenStretched = isEditMode() && container!!.isFullscreenStretched

        lcAllText = if (isEditMode()) container!!.getLCAll() else WineLocales.getDeviceDefault()
        timezoneText = if (isEditMode()) container!!.timezone else WineTimezones.getDeviceDefault()

        setupWineConfigurationTab(context)
        setupWinComponentsTab(context)
        setupEnvVarsTab(context)
        setupDrivesTab(context)
        setupAdvancedTab(context)

        return ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                WinlatorTheme {
                    ContainerDetailScreen()
                }
            }
        }
    }

    // ------------------------------------------------------------ legacy setup

    private fun setupScreenSize(context: Context) {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val sScreenSize = createSpinner(context, R.array.screen_size_entries).apply {
            id = R.id.SScreenSize
            // Data holder behind the Compose dropdown field; the visible
            // selection UI is AppDropdownField (save logic reads this spinner).
            visibility = View.GONE
        }
        sScreenSizeView = sScreenSize
        screenSizeItems.value = context.resources.getStringArray(R.array.screen_size_entries).toList()
        root.addView(sScreenSize, LinearLayout.LayoutParams(0, dpToPx(context, 44), 1f))

        val customSize = LinearLayout(context).apply {
            id = R.id.LLCustomScreenSize
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        val etWidth = EditText(context).apply {
            id = R.id.ETScreenWidth
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.width)
            background = ContextCompat.getDrawable(context, R.drawable.edit_text_themed)
            setTextColor(AppUtils.getThemeColor(context, R.attr.colorPrimaryText))
            setHintTextColor(AppUtils.getThemeColor(context, R.attr.colorSecondaryText))
        }
        val etHeight = EditText(context).apply {
            id = R.id.ETScreenHeight
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.height)
            background = ContextCompat.getDrawable(context, R.drawable.edit_text_themed)
            setTextColor(AppUtils.getThemeColor(context, R.attr.colorPrimaryText))
            setHintTextColor(AppUtils.getThemeColor(context, R.attr.colorSecondaryText))
        }
        etScreenWidthView = etWidth
        etScreenHeightView = etHeight
        customSize.addView(etWidth, LinearLayout.LayoutParams(dpToPx(context, 78), dpToPx(context, 44)))
        customSize.addView(TextView(context).apply {
            text = "x"
            setTextColor(AppUtils.getThemeColor(context, R.attr.colorPrimaryText))
        })
        customSize.addView(etHeight, LinearLayout.LayoutParams(dpToPx(context, 78), dpToPx(context, 44)))
        root.addView(customSize)

        screenSizeContainer = root
        loadScreenSizeSpinner(root, if (isEditMode()) container!!.screenSize else Container.DEFAULT_SCREEN_SIZE)
        screenSizeSelectedText.value = sScreenSize.selectedItem?.toString() ?: ""
        screenSizeSelectedIndex.intValue = sScreenSize.selectedItemPosition
        customScreenWidth.value = etWidth.text.toString()
        customScreenHeight.value = etHeight.text.toString()
        // Compose state (above) owns custom-field visibility now; keep the
        // hosted legacy row hidden so it cannot duplicate the Compose fields.
        // (loadScreenSizeSpinner's listener only toggles that legacy row.)
        sScreenSize.onItemSelectedListener = null
        customSize.visibility = View.GONE
    }

    private fun initGraphicsPickerState(context: Context, selectedGraphicsDriver: String, graphicsDriverConfig: String) {
        val identifiers = GraphicsDrivers.parseIdentifiers(selectedGraphicsDriver)
        val configs = GraphicsDrivers.parseConfigs(selectedGraphicsDriver, graphicsDriverConfig)
        val apiNames = arrayOf("Vulkan", "OpenGL")
        graphicsSlotItems.clear()
        graphicsSelectedNames.clear()
        graphicsSlotConfigs.clear()
        for (i in apiNames.indices) {
            val items = GraphicsDrivers.getItems(context, apiNames[i]).toList()
            var selectedName = GraphicsDrivers.getName(identifiers[i])
            var cfg = configs[i]
            if (!items.contains(selectedName) && items.isNotEmpty()) {
                // Stored driver unavailable on this GPU: fall back like the legacy picker did.
                selectedName = items[0]
                cfg = KeyValueSet()
            }
            graphicsSlotItems.add(items)
            graphicsSelectedNames.add(selectedName)
            graphicsSlotConfigs.add(cfg.toString())
        }
    }

    private fun initDXPickerState(context: Context, selectedDXWrapperRaw: String, dxwrapperConfig: String) {
        val configs = DXWrappers.parseConfigs(selectedDXWrapperRaw, dxwrapperConfig)
        val selectedDXWrapper = DXWrappers.parseIdentifier(selectedDXWrapperRaw)
        dxSlotItems.clear()
        dxSelectedNames.clear()
        dxSlotConfigs.clear()

        val availableWrappers = ArrayList<String>()
        availableWrappers.add(DXWrappers.WINED3D)
        availableWrappers.add(DXWrappers.DXVK)
        if (GPUHelper.isAdrenoGpu(context)) availableWrappers.add(DXWrappers.VEGAS)
        if (GPUHelper.isMaliGpu(context)) availableWrappers.add(DXWrappers.PANDXVK)

        val selectionAvailable = availableWrappers.contains(selectedDXWrapper)
        dxSlotItems.add(availableWrappers.map { DXWrappers.getName(it) })
        dxSelectedNames.add(
            if (selectionAvailable) DXWrappers.getName(selectedDXWrapper)
            else DXWrappers.getName(Container.DEFAULT_DXWRAPPER),
        )
        dxSlotConfigs.add(if (selectionAvailable) configs[0].toString() else "")
        dxOldWrapper = if (selectionAvailable) selectedDXWrapper else Container.DEFAULT_DXWRAPPER

        dxSlotItems.add(listOf(DXWrappers.getName(DXWrappers.VKD3D)))
        dxSelectedNames.add(DXWrappers.getName(DXWrappers.VKD3D))
        dxSlotConfigs.add(configs[1].toString())
    }

    private fun openGraphicsConfigDialog(context: Context, slot: Int) {
        val identifier = StringUtils.parseIdentifier(graphicsSelectedNames[slot])
        val anchor = android.view.View(context).apply { tag = graphicsSlotConfigs[slot] }
        val dialog: android.app.Dialog = when (identifier) {
            GraphicsDrivers.TURNIP -> TurnipConfigDialog(anchor)
            GraphicsDrivers.VORTEK -> VortekConfigDialog(anchor)
            GraphicsDrivers.VIRGL -> VirGLConfigDialog(anchor)
            else -> return
        }
        dialog.setOnDismissListener { graphicsSlotConfigs[slot] = anchor.tag?.toString() ?: graphicsSlotConfigs[slot] }
        dialog.show()
    }

    private fun openDXConfigDialog(context: Context, slot: Int) {
        val dxwrapper = StringUtils.parseIdentifier(dxSelectedNames[slot])
        val graphicsDriver = StringUtils.parseIdentifier(graphicsSelectedNames[0])
        val anchor = android.view.View(context).apply { tag = dxSlotConfigs[slot] }
        val dialog: android.app.Dialog = when (dxwrapper) {
            DXWrappers.DXVK -> DXVKConfigDialog(graphicsDriver, anchor)
            DXWrappers.VEGAS -> VegasConfigDialog(graphicsDriver, anchor)
            DXWrappers.PANDXVK -> PanDXVKConfigDialog(graphicsDriver, anchor)
            DXWrappers.VKD3D -> VKD3DConfigDialog(anchor)
            DXWrappers.WINED3D -> WineD3DConfigDialog(anchor)
            else -> return
        }
        dialog.setOnDismissListener { dxSlotConfigs[slot] = anchor.tag?.toString() ?: dxSlotConfigs[slot] }
        dialog.show()
    }

    private fun setupWineConfigurationTab(context: Context) {
        val themeInfo = WineThemeManager.ThemeInfo(
            if (isEditMode()) container!!.desktopTheme else WineThemeManager.DEFAULT_DESKTOP_THEME,
        )
        desktopThemeLight = themeInfo.theme == WineThemeManager.Theme.LIGHT

        ipvDesktopBackgroundImage = ImagePickerView(context).apply { setSelectedSource(themeInfo.wallpaperId) }
        cpvDesktopBackgroundColor = ColorPickerView(context).apply { setColor(themeInfo.backgroundColor) }

        sDesktopBackgroundType = createSpinner(context, R.array.desktop_background_type_entries)
        sDesktopBackgroundType!!.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val type = WineThemeManager.BackgroundType.values()[position]
                ipvDesktopBackgroundImage?.visibility = View.GONE
                cpvDesktopBackgroundColor?.visibility = View.GONE

                if (type == WineThemeManager.BackgroundType.IMAGE) {
                    ipvDesktopBackgroundImage?.visibility = View.VISIBLE
                } else if (type == WineThemeManager.BackgroundType.COLOR) {
                    cpvDesktopBackgroundColor?.visibility = View.VISIBLE
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        sDesktopBackgroundType!!.setSelection(themeInfo.backgroundType.ordinal)

        ipvDesktopBackgroundImage?.visibility =
            if (themeInfo.backgroundType == WineThemeManager.BackgroundType.IMAGE) View.VISIBLE else View.GONE
        cpvDesktopBackgroundColor?.visibility =
            if (themeInfo.backgroundType == WineThemeManager.BackgroundType.COLOR) View.VISIBLE else View.GONE

        sSystemFont = createSpinner(context, R.array.system_font_entries)
        sbLogPixels = SeekBar(context).apply {
            setMinValue(96f)
            setMaxValue(240f)
            suffix = " dpi"
            setStep(24f)
        }
        sMouseWarpOverride = createSpinner(context)

        val containerDir = if (isEditMode()) container!!.rootDir else null
        val userRegFile = if (containerDir != null) File(containerDir, ".wine/user.reg") else File(".wine/user.reg")

        WineRegistryEditor(userRegFile).use { registryEditor ->
            val msLogFont =
                MSLogFont().fromByteArray(registryEditor.getHexValues("Control Panel\\Desktop\\WindowMetrics", "CaptionFont"))
            AppUtils.setSpinnerSelectionFromValue(sSystemFont!!, msLogFont.faceName)

            sbLogPixels!!.setValue(registryEditor.getDwordValue("Control Panel\\Desktop", "LogPixels", 96).toFloat())

            val mouseWarpOverrideList = listOf(
                context.getString(R.string.disable),
                context.getString(R.string.enable),
                context.getString(R.string.force),
            )
            sMouseWarpOverride!!.adapter =
                ArrayAdapter(context, R.layout.spinner_dropdown_item, mouseWarpOverrideList)
            AppUtils.setSpinnerSelectionFromValue(
                sMouseWarpOverride!!,
                registryEditor.getStringValue("Software\\Wine\\DirectInput", "MouseWarpOverride", "disable"),
            )
        }
    }

    private fun setupWinComponentsTab(context: Context) {
        val tabView = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            id = R.id.LLTabWinComponents
        }
        val directxSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            id = R.id.LLWinComponentsDirectX
        }
        val generalSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            id = R.id.LLWinComponentsGeneral
        }
        tabView.addView(createLabelView(context, R.string.directx))
        tabView.addView(directxSection)
        tabView.addView(createLabelView(context, R.string.general))
        tabView.addView(generalSection)
        winComponentsTabView = tabView

        createWinComponentsTab(tabView, if (isEditMode()) container!!.winComponents else Container.DEFAULT_WINCOMPONENTS)
    }

    private fun setupEnvVarsTab(context: Context) {
        val envVars = EnvVars(if (isEditMode()) container!!.envVars else Container.DEFAULT_ENV_VARS)
        // DXVK_HUD, TU_DEBUG, LC_ALL, TZ, and MESA_VK_WSI_PRESENT_MODE are managed
        // by their configuration dialogs or container settings, so do not show
        // them in the manual list.
        envVars.remove("DXVK_HUD")
        envVars.remove("TU_DEBUG")
        envVars.remove("LC_ALL")
        envVars.remove("TZ")
        envVars.remove("MESA_VK_WSI_PRESENT_MODE")
        val box64Keys = ArrayList<String>()
        for (key in envVars) {
            if (key.startsWith("BOX64_")) box64Keys.add(key)
        }
        for (key in box64Keys) envVars.remove(key)
        envVarsView = EnvVarsView(context).apply { setEnvVars(envVars) }
    }

    private fun setupDrivesTab(context: Context) {
        val drivesList = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val emptyTextView = TextView(context).apply {
            setText(R.string.no_items_to_display)
            gravity = Gravity.CENTER
            val padding = dpToPx(context, 16)
            setPadding(padding, padding, padding, padding)
            visibility = View.GONE
        }
        val hostView = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(drivesList)
            addView(emptyTextView)
        }
        drivesContainer = drivesList
        drivesHostView = hostView
        drivesEmptyTextView = emptyTextView

        val inflater = LayoutInflater.from(context)
        val drives = if (isEditMode()) container!!.drives else Container.DEFAULT_DRIVES
        val driveLetters = Array(Container.MAX_DRIVE_LETTERS.toInt()) { i ->
            (i + 68).toChar().toString() + ":"
        }

        val addItem: (Drive) -> Unit = { drive ->
            val itemView = inflater.inflate(R.layout.drive_list_item, drivesList, false)
            val spinner = itemView.findViewById<Spinner>(R.id.Spinner)
            spinner.adapter = ArrayAdapter(context, R.layout.spinner_dropdown_item, driveLetters)
            AppUtils.setSpinnerSelectionFromValue(spinner, drive.letter + ":")

            val editText = itemView.findViewById<EditText>(R.id.EditText)
            editText.setText(drive.path)

            itemView.findViewById<View>(R.id.BTSearch)
                .setOnClickListener { v -> showDriveSearchPopupMenu(v, drive, editText) }
            itemView.findViewById<View>(R.id.BTRemove).setOnClickListener {
                drivesList.removeView(itemView)
                if (drivesList.childCount == 0) emptyTextView.visibility = View.VISIBLE
            }
            drivesList.addView(itemView)
        }

        driveItemAdder = addItem
        for (drive in Container.drivesIterator(drives)) addItem(drive)
        if (drives.isEmpty()) emptyTextView.visibility = View.VISIBLE
    }

    private fun setupAdvancedTab(context: Context) {
        sBox64Preset = createSpinner(context)
        Box64PresetManager.loadSpinner(
            sBox64Preset!!,
            if (isEditMode()) container!!.box64Preset
            else preferences.getString("box64_preset", Box64Preset.DEFAULT) ?: Box64Preset.DEFAULT,
        )

        sBox64Version = createSpinner(context)
        val initialBox64Version =
            (if (isEditMode() && container!!.box64Version != null) container!!.box64Version
            else preferences.getString("box64_version", DefaultVersion.BOX64)) ?: DefaultVersion.BOX64
        GeneralComponents.loadSpinner(
            GeneralComponents.Type.BOX64,
            sBox64Version!!,
            initialBox64Version,
            DefaultVersion.BOX64,
        )

        sRCFile = createSpinner(context)
        RCManager.loadRCFileSpinner(
            RCManager(context),
            if (isEditMode()) container!!.getRCFileId() else RCManager.getSelectedRCFileId(context),
            sRCFile!!,
        ) { id -> currentRcfileId = id }

        sStartupSelection = createSpinner(context, R.array.startup_selection_entries)
        val oldStartupSelection: Byte = if (isEditMode()) container!!.startupSelection else (-1).toByte()
        sStartupSelection!!.setSelection(
            if (oldStartupSelection.toInt() != -1) oldStartupSelection.toInt()
            else Container.STARTUP_SELECTION_ESSENTIAL.toInt(),
        )

        sWinVersion = createSpinner(context).apply { tag = (-1).toByte() }

        cpuListView = CPUListView(context)
        cpuListViewWoW64 = CPUListView(context)
        cpuListView!!.setCheckedCPUList(
            if (isEditMode() && container!!.getRawCPUList() != null) container!!.getRawCPUList()
            else Container.getFallbackCPUList(),
        )
        cpuListViewWoW64!!.setCheckedCPUList(
            if (isEditMode() && container!!.getRawCPUListWoW64() != null) container!!.getRawCPUListWoW64()
            else Container.getFallbackCPUList(),
        )

        sCpuPerformanceMode = createSpinner(context, R.array.cpu_performance_mode_entries)
        val cpuPerformanceModeValues = resources.getStringArray(R.array.cpu_performance_mode_values)
        val initialCpuPerformanceMode = CpuPerformanceMode.normalize(
            if (isEditMode()) container!!.cpuPerformanceMode else CpuPerformanceMode.DEFAULT,
        )
        sCpuPerformanceMode!!.setSelection(cpuPerformanceModeValues.indexOf(initialCpuPerformanceMode), false)
        cpuAffinityManualVisible = CpuPerformanceMode.isManual(initialCpuPerformanceMode)
        sCpuPerformanceMode!!.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                cpuAffinityManualVisible = CpuPerformanceMode.isManual(cpuPerformanceModeValues[position])
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        ramBoosterEnabled = isEditMode() && container!!.isRamBoosterEnabled
        ramBoosterToastEnabled = !isEditMode() || container!!.isRamBoosterToastEnabled

        sRamBoosterProfile = createSpinner(context, R.array.ram_booster_profile_entries)
        AppUtils.setSpinnerSelectionFromValue(
            sRamBoosterProfile!!,
            if (isEditMode()) container!!.ramBoosterProfile else "smart",
        )
        ramBoosterManualVisible = sRamBoosterProfile!!.selectedItemPosition == 6
        sRamBoosterProfile!!.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                ramBoosterManualVisible = position == 6
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        sbRamBoosterCrisis = createSeekBar(context, 50f, 95f, 1f, "%")
        sbRamBoosterPreCrisis = createSeekBar(context, 50f, 95f, 1f, "%")
        sbRamBoosterCrisisIntensity = createSeekBar(context, 5f, 60f, 1f, "%")
        sbRamBoosterPreCrisisIntensity = createSeekBar(context, 5f, 40f, 1f, "%")
        sbRamBoosterCrisis!!.setValue(if (isEditMode()) container!!.ramBoosterCrisisThreshold.toFloat() else 90f)
        sbRamBoosterPreCrisis!!.setValue(if (isEditMode()) container!!.ramBoosterPreCrisisThreshold.toFloat() else 83f)
        sbRamBoosterCrisisIntensity!!.setValue(if (isEditMode()) container!!.ramBoosterCrisisIntensity.toFloat() else 45f)
        sbRamBoosterPreCrisisIntensity!!.setValue(if (isEditMode()) container!!.ramBoosterPreCrisisIntensity.toFloat() else 20f)

        ramLimiterEnabled = isEditMode() && container!!.isRamLimiterEnabled
        sbRamLimiterLimit = createSeekBar(context, 512f, 16384f, 64f, " MB")
        val physicalRamMB = (GuestMemory.readPhysicalRamBytes() / GuestMemory.MB).toInt()
        if (physicalRamMB > 0) {
            sbRamLimiterLimit!!.setMaxValue(maxOf(512, physicalRamMB).toFloat())
            ramLimiterDeviceRamText = getString(R.string.ram_limiter_device_ram, physicalRamMB)
        }
        sbRamLimiterLimit!!.setValue(
            (if (isEditMode()) container!!.ramLimiterLimitMB else Container.DEFAULT_RAM_LIMITER_MB).toFloat(),
        )
        sbRamLimiterLimit!!.isEnabled = ramLimiterEnabled
    }

    private fun loadWineVersionSpinner(sWineVersion: Spinner, wineInfos: ArrayList<WineInfo>) {
        val context = requireContext()
        sWineVersion.isEnabled = !isEditMode()
        sWineVersion.adapter = ArrayAdapter(context, R.layout.spinner_dropdown_item, wineInfos)
        if (isEditMode()) {
            AppUtils.setSpinnerSelectionFromValue(
                sWineVersion,
                WineInfo.fromIdentifier(context, container!!.wineVersion).toString(),
            )
        }
    }

    private fun addDrive() {
        val parent = drivesContainer ?: return
        if (parent.childCount >= Container.MAX_DRIVE_LETTERS.toInt()) return
        val nextDriveLetter = (parent.childCount + 68).toChar().toString()
        driveItemAdder?.invoke(Drive(nextDriveLetter, ""))
    }

    private fun showDriveSearchPopupMenu(anchorView: View, drive: Drive, editText: EditText) {
        val activity = requireActivity()

        val popupMenu = PopupMenu(activity, anchorView)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) popupMenu.setForceShowIcon(true)
        popupMenu.inflate(R.menu.drive_search_popup_menu)
        val menu: Menu = popupMenu.menu
        val subMenu: SubMenu = menu.findItem(R.id.menu_item_locations).subMenu!!
        val containers = manager!!.getContainers()
        for (i in containers.indices) {
            val item = containers[i]
            subMenu.add(0, 0, item.id, item.name + " (Drive C:)")
        }

        popupMenu.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.menu_item_open_directory -> {
                    openDirectoryCallback = object : Callback<String> {
                        override fun call(path: String) {
                            drive.path = path
                            editText.setText(path)
                        }
                    }

                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                    intent.putExtra(
                        DocumentsContract.EXTRA_INITIAL_URI,
                        Uri.fromFile(Environment.getExternalStorageDirectory()),
                    )
                    activity.startActivityFromFragment(
                        this@ContainerDetailFragment,
                        intent,
                        MainActivity.OPEN_DIRECTORY_REQUEST_CODE.toInt(),
                    )
                }

                R.id.menu_item_downloads -> {
                    drive.path = AppUtils.DIRECTORY_DOWNLOADS
                    editText.setText(AppUtils.DIRECTORY_DOWNLOADS)
                }

                R.id.menu_item_internal_storage -> {
                    drive.path = AppUtils.INTERNAL_STORAGE
                    editText.setText(AppUtils.INTERNAL_STORAGE)
                }

                else -> {
                    val targetContainer = manager!!.getContainerById(menuItem.order)
                    if (targetContainer != null) {
                        val path = targetContainer.rootDir.toString() + "/.wine/drive_c"
                        drive.path = path
                        editText.setText(path)
                    }
                }
            }
            true
        }

        popupMenu.show()
    }

    private fun showRamBoosterHelp(context: Context) {
        val dialog = ContentDialog(context, R.layout.ram_booster_help_dialog)
        dialog.setTitle(R.string.ram_booster)
        dialog.setIcon(R.drawable.icon_help)
        val textView = dialog.findViewById<TextView>(R.id.TVHelpContent)
        textView.text = Html.fromHtml(
            context.getString(R.string.ram_booster_help_content),
            Html.FROM_HTML_MODE_LEGACY,
        )
        dialog.setCancelVisible(false)
        dialog.show()
    }

    // ------------------------------------------------------------ save / confirm

    private fun saveWineRegistryKeys() {
        val currentContainer = container ?: return
        val userRegFile = File(currentContainer.rootDir, ".wine/user.reg")
        WineRegistryEditor(userRegFile).use { registryEditor ->
            WineUtils.setSystemFont(registryEditor, sSystemFont!!.selectedItem.toString())
            registryEditor.setDwordValue("Control Panel\\Desktop", "LogPixels", sbLogPixels!!.value.toInt())

            val mouseWarpOverrideValues = arrayOf("disable", "enable", "force")
            registryEditor.setStringValue(
                "Software\\Wine\\DirectInput",
                "MouseWarpOverride",
                mouseWarpOverrideValues[sMouseWarpOverride!!.selectedItemPosition],
            )

            registryEditor.setStringValue("Software\\Wine\\Direct3D", "shader_backend", "glsl")
            registryEditor.setStringValue("Software\\Wine\\Direct3D", "UseGLSL", "enabled")
        }

        val oldPosition = (sWinVersion!!.tag as Byte).toInt()
        if (oldPosition != -1) {
            val newPosition = sWinVersion!!.selectedItemPosition
            if (oldPosition != newPosition) WineUtils.setWinVersion(currentContainer, newPosition)
        }
    }

    private fun getDesktopTheme(): String {
        val type = WineThemeManager.BackgroundType.values()[sDesktopBackgroundType!!.selectedItemPosition]
        val theme = if (desktopThemeLight) WineThemeManager.Theme.LIGHT else WineThemeManager.Theme.DARK

        var desktopTheme = theme.toString() + "," + type + "," + cpvDesktopBackgroundColor!!.colorAsString
        if (type == WineThemeManager.BackgroundType.IMAGE) {
            var selectedSource = ipvDesktopBackgroundImage!!.selectedSource
            if (selectedSource == null || selectedSource.isEmpty()) selectedSource = WineThemeManager.DEFAULT_WALLPAPER_ID
            desktopTheme += "," + selectedSource
        }
        return desktopTheme
    }

    private fun confirmContainer() {
        if (creatingContainer) return
        val context = requireContext()

        try {
            val name = nameText
            val screenSize = getScreenSize(screenSizeContainer!!)
            val envVars = envVarsView!!.getEnvVars()
            val graphicsDriver = graphicsSelectedNames.joinToString(",") { StringUtils.parseIdentifier(it) }
            val dxwrapper = StringUtils.parseIdentifier(dxSelectedNames[0])
            val dxwrapperConfig = dxSlotConfigs.joinToString("|")
            val graphicsDriverConfig = graphicsSlotConfigs.joinToString("|")
            val audioDriverConfig = vAudioDriverConfig!!.tag.toString()
            val audioDriver = StringUtils.parseIdentifier(sAudioDriver!!.selectedItem)
            val wincomponents = getWinComponents(winComponentsTabView!!)
            val drives = getDrives()
            val showHUD = enableHUD
            val showQuickHUDValue = showQuickHUD
            val fullscreenStretchedValue = fullscreenStretched
            val cpuList = cpuListView!!.getCheckedCPUListAsString()
            val cpuListWoW64 = cpuListViewWoW64!!.getCheckedCPUListAsString()
            val cpuPerformanceMode =
                resources.getStringArray(R.array.cpu_performance_mode_values)[sCpuPerformanceMode!!.selectedItemPosition]
            val startupSelection = sStartupSelection!!.selectedItemPosition.toByte()
            val box64Preset = Box64PresetManager.getSpinnerSelectedId(sBox64Preset!!)
            val box64Version = StringUtils.parseIdentifier(sBox64Version!!.selectedItem)
            val desktopTheme = getDesktopTheme()
            val rcfileId = currentRcfileId
            val lcAll = lcAllText.trim().ifEmpty { Container.DEFAULT_LC_ALL }
            val timezone = timezoneText.trim().ifEmpty { Container.DEFAULT_TIMEZONE }
            val ramBoosterEnabledValue = ramBoosterEnabled
            val ramBoosterToastEnabledValue = ramBoosterToastEnabled
            val ramBoosterProfile =
                resources.getStringArray(R.array.ram_booster_profile_values)[sRamBoosterProfile!!.selectedItemPosition]
            val ramBoosterCrisis = Math.round(sbRamBoosterCrisis!!.value)
            val ramBoosterPreCrisis = Math.round(sbRamBoosterPreCrisis!!.value)
            val ramBoosterCrisisIntensity = Math.round(sbRamBoosterCrisisIntensity!!.value)
            val ramBoosterPreCrisisIntensity = Math.round(sbRamBoosterPreCrisisIntensity!!.value)
            val ramLimiterEnabledValue = ramLimiterEnabled
            val ramLimiterLimitMB = Math.round(sbRamLimiterLimit!!.value)

            if (isEditMode()) {
                container!!.setName(name)
                container!!.setScreenSize(screenSize)
                container!!.setEnvVars(envVars)
                container!!.setCPUList(cpuList)
                container!!.setCPUListWoW64(cpuListWoW64)
                container!!.setCpuPerformanceMode(cpuPerformanceMode)
                container!!.setGraphicsDriver(graphicsDriver)
                container!!.setDXWrapper(dxwrapper)
                container!!.setDXWrapperConfig(dxwrapperConfig)
                container!!.setGraphicsDriverConfig(graphicsDriverConfig)
                container!!.setAudioDriver(audioDriver)
                container!!.setAudioDriverConfig(audioDriverConfig)
                container!!.setWinComponents(wincomponents)
                container!!.setDrives(drives)
                container!!.setShowHUD(showHUD)
                container!!.setShowQuickHUD(showQuickHUDValue)
                container!!.setHUDConfig(currentHUDConfig)
                container!!.setFullscreenStretched(fullscreenStretchedValue)
                container!!.setStartupSelection(startupSelection)
                container!!.setBox64Preset(box64Preset)
                container!!.setBox64Version(box64Version)
                container!!.setRcfileId(rcfileId)
                container!!.setDesktopTheme(desktopTheme)
                container!!.setLCAll(lcAll)
                container!!.setTimezone(timezone)
                container!!.setRamBoosterEnabled(ramBoosterEnabledValue)
                container!!.setRamBoosterToastEnabled(ramBoosterToastEnabledValue)
                container!!.setRamBoosterProfile(ramBoosterProfile)
                container!!.setRamBoosterCrisisThreshold(ramBoosterCrisis)
                container!!.setRamBoosterPreCrisisThreshold(ramBoosterPreCrisis)
                container!!.setRamBoosterCrisisIntensity(ramBoosterCrisisIntensity)
                container!!.setRamBoosterPreCrisisIntensity(ramBoosterPreCrisisIntensity)
                container!!.setRamLimiterEnabled(ramLimiterEnabledValue)
                container!!.setRamLimiterLimitMB(ramLimiterLimitMB)
                container!!.saveData()

                saveWineRegistryKeys()

                val requireRestart = graphicsDriver == GraphicsDrivers.VORTEK &&
                    VortekConfigDialog.isRequireRestart(oldGraphicsDriverConfig, graphicsDriverConfig)
                if (requireRestart) {
                    ContentDialog.confirm(
                        context,
                        R.string.the_settings_have_been_changed_do_you_want_to_restart_the_app,
                    ) { AppUtils.restartApplication(context) }
                }

                if (onContainerCreatedListener != null) {
                    onContainerCreatedListener!!.onContainerCreated(container)
                } else {
                    requireActivity().onBackPressed()
                }
            } else {
                val data = JSONObject()
                data.put("name", name)
                data.put("screenSize", screenSize)
                data.put("envVars", envVars)
                data.put("cpuList", cpuList)
                data.put("cpuListWoW64", cpuListWoW64)
                data.put("cpuPerformanceMode", cpuPerformanceMode)
                data.put("graphicsDriver", graphicsDriver)
                data.put("dxwrapper", dxwrapper)
                data.put("dxwrapperConfig", dxwrapperConfig)
                data.put("graphicsDriverConfig", graphicsDriverConfig)
                data.put("audioDriver", audioDriver)
                data.put("audioDriverConfig", audioDriverConfig)
                data.put("wincomponents", wincomponents)
                data.put("drives", drives)
                data.put("showHUD", showHUD)
                data.put("showQuickHUD", showQuickHUDValue)
                data.put("hudConfig", currentHUDConfig.toJSONString())
                data.put("fullscreenStretched", fullscreenStretchedValue)
                data.put("startupSelection", startupSelection)
                data.put("box64Preset", box64Preset)
                data.put("box64Version", box64Version)
                data.put("rcfileId", rcfileId)
                data.put("desktopTheme", desktopTheme)
                data.put("lcAll", lcAll)
                data.put("timezone", timezone)
                data.put("ramBoosterEnabled", ramBoosterEnabledValue)
                data.put("ramBoosterToastEnabled", ramBoosterToastEnabledValue)
                data.put("ramBoosterProfile", ramBoosterProfile)
                data.put("ramBoosterCrisisThreshold", ramBoosterCrisis)
                data.put("ramBoosterPreCrisisThreshold", ramBoosterPreCrisis)
                data.put("ramBoosterCrisisIntensity", ramBoosterCrisisIntensity)
                data.put("ramBoosterPreCrisisIntensity", ramBoosterPreCrisisIntensity)
                data.put("ramLimiterEnabled", ramLimiterEnabledValue)
                data.put("ramLimiterLimitMB", ramLimiterLimitMB)

                if (wineInfos.size > 1) {
                    data.put("wineVersion", wineInfos[sWineVersion!!.selectedItemPosition].identifier())
                }

                preloaderDialog.show(R.string.creating_container)
                creatingContainer = true
                manager!!.createContainerAsync(data) { createdContainer ->
                    creatingContainer = false
                    if (createdContainer != null) {
                        container = createdContainer
                        saveWineRegistryKeys()
                    }
                    preloaderDialog.close()
                    if (onContainerCreatedListener != null) {
                        onContainerCreatedListener!!.onContainerCreated(createdContainer)
                    } else {
                        requireActivity().onBackPressed()
                    }
                }
            }
        } catch (e: JSONException) {
        }
    }

    private fun getDrives(): String {
        val parent = drivesContainer ?: return ""
        var drives = ""

        for (i in 0 until parent.childCount) {
            val child = parent.getChildAt(i)
            val spinner = child.findViewById<Spinner>(R.id.Spinner)
            val editText = child.findViewById<EditText>(R.id.EditText)
            val path = editText.text.toString().replace(":", "").trim()
            if (path.isNotEmpty()) drives += spinner.selectedItem.toString() + path
        }
        return drives
    }

    private fun selectTab(position: Int) {
        selectedTab = position
        val spinner = sWinVersion ?: return
        if (position == 4 && (spinner.tag as Byte).toInt() == -1) {
            WinVersions.loadSpinner(container, spinner)
        }
    }

    // ------------------------------------------------------------ Compose UI

    @Composable
    private fun ContainerDetailScreen() {
        val context = LocalContext.current

        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier.fillMaxSize(),
        ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = nameText,
                    onValueChange = { nameText = it },
                    label = { Text(stringResource(R.string.name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                FieldLabel(R.string.screen_size)
                com.winlator.ui.AppDropdownField(
                    selectedText = screenSizeSelectedText.value,
                    items = screenSizeItems.value,
                    modifier = Modifier.fillMaxWidth(),
                    onSelect = { index ->
                        sScreenSizeView?.setSelection(index)
                        screenSizeSelectedIndex.intValue = index
                        screenSizeSelectedText.value = screenSizeItems.value.getOrElse(index) { "" }
                    },
                )
                AndroidView(factory = { screenSizeContainer!! }, modifier = Modifier.fillMaxWidth())

                if (screenSizeSelectedIndex.intValue == 0) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = customScreenWidth.value,
                            onValueChange = { customScreenWidth.value = it; etScreenWidthView?.setText(it) },
                            label = { Text(stringResource(R.string.width)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = customScreenHeight.value,
                            onValueChange = { customScreenHeight.value = it; etScreenHeightView?.setText(it) },
                            label = { Text(stringResource(R.string.height)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                if (wineInfos.size > 1) {
                    FieldLabel(R.string.wine_version)
                    AndroidView(factory = { sWineVersion!! }, modifier = Modifier.spinnerModifier())
                }

                FieldLabel(R.string.graphics_driver)
                GraphicsPickerSection()

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.dxwrapper),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    LegacyHelpIcon { anchor ->
                        AppUtils.showHelpBox(context, anchor, R.string.dxwrapper_help_content)
                    }
                }
                DXPickerSection()

                FieldLabel(R.string.audio_driver)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AndroidView(factory = { sAudioDriver!! }, modifier = Modifier.weight(1f).height(44.dp))
                    AndroidView(factory = { vAudioDriverConfig!! }, modifier = Modifier.size(36.dp))
                }

                FieldLabel(R.string.wine_localization)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = lcAllText,
                        onValueChange = { lcAllText = it },
                        singleLine = true,
                        placeholder = { Text("en_US.UTF-8") },
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = {
                            WineLocales.showPickerDialog(context, lcAllText) { lcAllText = it }
                        },
                    ) {
                        Icon(Icons.Filled.List, contentDescription = stringResource(R.string.select_locale))
                    }
                }

                FieldLabel(R.string.timezone)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = timezoneText,
                        onValueChange = { timezoneText = it },
                        singleLine = true,
                        placeholder = { Text("Asia/Kuala_Lumpur") },
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = {
                            WineTimezones.showPickerDialog(context, timezoneText) { timezoneText = it }
                        },
                    ) {
                        Icon(Icons.Filled.List, contentDescription = stringResource(R.string.select_timezone))
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { enableHUD = !enableHUD },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = enableHUD, onCheckedChange = { enableHUD = it })
                        Text(stringResource(R.string.enable_hud))
                    }
                    IconButton(
                        onClick = {
                            HUDConfigDialog(context, currentHUDConfig) { newConfig ->
                                currentHUDConfig.setScale(newConfig.getScale())
                                currentHUDConfig.setTransparency(newConfig.getTransparency())
                                currentHUDConfig.setElements(newConfig.getElements())
                                currentHUDConfig.setHorizontal(newConfig.isHorizontal())
                            }.show()
                        },
                    ) {
                        Icon(Icons.Filled.Settings, contentDescription = null)
                    }
                }

                CheckRow(R.string.quick_hud, showQuickHUD) { showQuickHUD = it }
                CheckRow(R.string.fullscreen_stretched, fullscreenStretched) { fullscreenStretched = it }

                ScrollableTabRow(selectedTabIndex = selectedTab, edgePadding = 8.dp) {
                    val titles = intArrayOf(
                        R.string.wine_configuration,
                        R.string.win_components,
                        R.string.environment_variables,
                        R.string.drives,
                        R.string.advanced,
                    )
                    titles.forEachIndexed { index, titleRes ->
                        Tab(
                            selected = selectedTab == index,
                            onClick = { selectTab(index) },
                            text = { Text(stringResource(titleRes), maxLines = 1) },
                        )
                    }
                }

                TabPanel(selectedTab == 0) { WineConfigurationTab() }
                TabPanel(selectedTab == 1) {
                    AndroidView(factory = { winComponentsTabView!! }, modifier = Modifier.fillMaxWidth())
                }
                TabPanel(selectedTab == 2) {
                    Column {
                        AndroidView(factory = { envVarsView!! }, modifier = Modifier.fillMaxWidth())
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        OutlinedButton(
                            onClick = { AddEnvVarDialog(context, envVarsView!!).show() },
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .width(160.dp),
                        ) {
                            Text(stringResource(R.string.add))
                        }
                    }
                }
                TabPanel(selectedTab == 3) {
                    Column {
                        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                            Text(stringResource(R.string.letter), modifier = Modifier.width(100.dp))
                            Text(stringResource(R.string.target_path), modifier = Modifier.width(100.dp))
                        }
                        AndroidView(factory = { drivesHostView!! }, modifier = Modifier.fillMaxWidth())
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        OutlinedButton(
                            onClick = { addDrive() },
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .width(160.dp),
                        ) {
                            Text(stringResource(R.string.add))
                        }
                    }
                }
                TabPanel(selectedTab == 4) { AdvancedTab() }

                Spacer(Modifier.height(80.dp))
            }

            if (confirmButtonVisibleState.value) {
                FloatingActionButton(
                    onClick = { confirmContainer() },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(16.dp),
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Icon(painterResource(R.drawable.icon_confirm), contentDescription = null)
                }
            }
        }
        }
    }

    @Composable
    private fun PickerDropdownField(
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

    @Composable
    private fun PickerGearButton(onClick: () -> Unit) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.icon_display_settings),
                contentDescription = null,
                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                modifier = Modifier.size(22.dp),
            )
        }
    }

    @Composable
    private fun GraphicsPickerSection() {
        val context = LocalContext.current
        val apiNames = listOf("Vulkan", "OpenGL")
        apiNames.forEachIndexed { slot, apiName ->
            Text(
                text = apiName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                PickerDropdownField(
                    selectedText = graphicsSelectedNames.getOrElse(slot) { "" },
                    items = graphicsSlotItems.getOrElse(slot) { emptyList() },
                    modifier = Modifier.weight(1f),
                ) { index ->
                    graphicsSelectedNames[slot] = graphicsSlotItems[slot][index]
                }
                if (slot < graphicsSelectedNames.size &&
                    GraphicsDriverPicker.hasConfigDialog(StringUtils.parseIdentifier(graphicsSelectedNames[slot]))
                ) {
                    Spacer(Modifier.width(4.dp))
                    PickerGearButton { openGraphicsConfigDialog(context, slot) }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }

    @Composable
    private fun DXPickerSection() {
        val context = LocalContext.current
        val apiNames = listOf("Direct3D", "DirectX 12")
        apiNames.forEachIndexed { slot, apiName ->
            Text(
                text = apiName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                PickerDropdownField(
                    selectedText = dxSelectedNames.getOrElse(slot) { "" },
                    items = dxSlotItems.getOrElse(slot) { emptyList() },
                    modifier = Modifier.weight(1f),
                ) { index ->
                    val name = dxSlotItems[slot][index]
                    dxSelectedNames[slot] = name
                    if (slot == 0) {
                        val newId = StringUtils.parseIdentifier(name)
                        if (newId != dxOldWrapper) {
                            dxSlotConfigs[0] = ""
                            dxOldWrapper = newId
                        }
                    }
                }
                Spacer(Modifier.width(4.dp))
                PickerGearButton { openDXConfigDialog(context, slot) }
            }
            Spacer(Modifier.height(10.dp))
        }
    }

    @Composable
    private fun WineConfigurationTab() {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FieldLabel(R.string.theme)
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = desktopThemeLight, onClick = { desktopThemeLight = true })
                Text(stringResource(R.string.light))
                Spacer(Modifier.width(12.dp))
                RadioButton(selected = !desktopThemeLight, onClick = { desktopThemeLight = false })
                Text(stringResource(R.string.dark))
            }

            FieldLabel(R.string.background)
            Row(verticalAlignment = Alignment.CenterVertically) {
                AndroidView(factory = { sDesktopBackgroundType!! }, modifier = Modifier.weight(1f).height(44.dp))
                AndroidView(
                    factory = { cpvDesktopBackgroundColor!! },
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .width(84.dp)
                        .height(40.dp),
                )
                AndroidView(
                    factory = { ipvDesktopBackgroundImage!! },
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .width(84.dp)
                        .height(40.dp),
                )
            }

            FieldLabel(R.string.system_font)
            AndroidView(factory = { sSystemFont!! }, modifier = Modifier.spinnerModifier())

            FieldLabel(R.string.dpi_font_size)
            AndroidView(factory = { sbLogPixels!! }, modifier = Modifier.fillMaxWidth())

            FieldLabel(R.string.mouse_warp_override)
            AndroidView(factory = { sMouseWarpOverride!! }, modifier = Modifier.spinnerModifier())
        }
    }

    @Composable
    private fun AdvancedTab() {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FieldLabel(R.string.box64_preset)
            AndroidView(factory = { sBox64Preset!! }, modifier = Modifier.spinnerModifier())
            FieldLabel(R.string.box64_version)
            AndroidView(factory = { sBox64Version!! }, modifier = Modifier.spinnerModifier())
            FieldLabel(R.string.box64_rcfile)
            AndroidView(factory = { sRCFile!! }, modifier = Modifier.spinnerModifier())

            FieldLabel(R.string.startup_selection)
            AndroidView(factory = { sStartupSelection!! }, modifier = Modifier.spinnerModifier())
            FieldLabel(R.string.windows_version)
            AndroidView(factory = { sWinVersion!! }, modifier = Modifier.spinnerModifier())

            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { ramBoosterEnabled = !ramBoosterEnabled },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = ramBoosterEnabled, onCheckedChange = { ramBoosterEnabled = it })
                    Text(stringResource(R.string.enable_ram_booster))
                }
                LegacyHelpIcon { anchor -> showRamBoosterHelp(anchor.context) }
            }
            CheckRow(R.string.enable_ram_booster_toast, ramBoosterToastEnabled) { ramBoosterToastEnabled = it }

            FieldLabel(R.string.booster_profile)
            AndroidView(factory = { sRamBoosterProfile!! }, modifier = Modifier.spinnerModifier())

            TabPanel(ramBoosterManualVisible) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.booster_manual_tuning),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    FieldLabel(R.string.crisis_threshold)
                    AndroidView(factory = { sbRamBoosterCrisis!! }, modifier = Modifier.fillMaxWidth())
                    FieldLabel(R.string.pre_crisis_level)
                    AndroidView(factory = { sbRamBoosterPreCrisis!! }, modifier = Modifier.fillMaxWidth())
                    FieldLabel(R.string.crisis_intensity)
                    AndroidView(factory = { sbRamBoosterCrisisIntensity!! }, modifier = Modifier.fillMaxWidth())
                    FieldLabel(R.string.pre_crisis_intensity)
                    AndroidView(factory = { sbRamBoosterPreCrisisIntensity!! }, modifier = Modifier.fillMaxWidth())
                }
            }

            Text(
                text = stringResource(R.string.ram_booster_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            CheckRow(R.string.enable_ram_limiter, ramLimiterEnabled) { checked ->
                ramLimiterEnabled = checked
                sbRamLimiterLimit?.isEnabled = checked
            }
            FieldLabel(R.string.ram_limiter_limit)
            AndroidView(factory = { sbRamLimiterLimit!! }, modifier = Modifier.fillMaxWidth())
            if (ramLimiterDeviceRamText.isNotEmpty()) {
                Text(
                    text = ramLimiterDeviceRamText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = stringResource(R.string.ram_limiter_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            FieldLabel(R.string.cpu_performance_mode)
            AndroidView(factory = { sCpuPerformanceMode!! }, modifier = Modifier.spinnerModifier())
            Text(
                text = stringResource(R.string.cpu_performance_mode_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            TabPanel(cpuAffinityManualVisible) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FieldLabel(R.string.processor_affinity)
                    AndroidView(factory = { cpuListView!! }, modifier = Modifier.fillMaxWidth())
                    FieldLabel(R.string.processor_affinity_32_bit_apps)
                    AndroidView(factory = { cpuListViewWoW64!! }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }

    // ------------------------------------------------------------ helpers

    private fun createSpinner(context: Context, entriesResId: Int = 0): Spinner {
        val spinner = Spinner(context, null, android.R.attr.spinnerStyle, Spinner.MODE_DROPDOWN)
        spinner.background = ContextCompat.getDrawable(context, R.drawable.combo_box_themed)
        spinner.setPopupBackgroundDrawable(ContextCompat.getDrawable(context, R.drawable.spinner_popup_background))
        val density = context.resources.displayMetrics.density
        spinner.setPadding((12 * density).toInt(), 0, (36 * density).toInt(), 0)
        if (entriesResId != 0) {
            val adapter = ArrayAdapter.createFromResource(context, entriesResId, R.layout.spinner_item)
            adapter.setDropDownViewResource(R.layout.spinner_dropdown_item)
            spinner.adapter = adapter
        }
        return spinner
    }

    private fun createSeekBar(context: Context, min: Float, max: Float, step: Float, suffixText: String): SeekBar {
        return SeekBar(context).apply {
            setMinValue(min)
            setMaxValue(max)
            suffix = suffixText
            setStep(step)
        }
    }

    private fun createLabelView(context: Context, textResId: Int): TextView {
        return TextView(context).apply {
            setText(textResId)
            setTextColor(AppUtils.getThemeColor(context, R.attr.colorPrimaryText))
            val padding = dpToPx(context, 8)
            setPadding(padding, padding, padding, padding)
        }
    }

    private fun dpToPx(context: Context, value: Int): Int {
        return (value * context.resources.displayMetrics.density).toInt()
    }

    private fun selectableItemBackground(context: Context): Drawable? {
        val outValue = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true)
        return ContextCompat.getDrawable(context, outValue.resourceId)
    }

    companion object {
        @JvmStatic
        fun getScreenSize(view: View): String {
            val sScreenSize = view.findViewById<Spinner>(R.id.SScreenSize)
            var value = sScreenSize.selectedItem.toString()
            // "Native" entry: store the bare token XServerDisplayActivity's
            // resolveScreenInfo expects (locale-safe: compare the raw item
            // text, not its identifier, which is localized).
            if (value == view.context.getString(R.string.native_resolution)) return "native"
            if (sScreenSize.selectedItemPosition == 0) {
                value = Container.DEFAULT_SCREEN_SIZE
                val strWidth = view.findViewById<EditText>(R.id.ETScreenWidth).text.toString().trim()
                val strHeight = view.findViewById<EditText>(R.id.ETScreenHeight).text.toString().trim()
                if (strWidth.matches(Regex("[0-9]+")) && strHeight.matches(Regex("[0-9]+"))) {
                    val width = strWidth.toInt()
                    val height = strHeight.toInt()
                    if (width % 2 == 0 && height % 2 == 0) return "${width}x${height}"
                }
            }
            return StringUtils.parseIdentifier(value)
        }

        @JvmStatic
        fun getLCAllFromView(view: View): String {
            val etLCAll = view.findViewById<EditText>(R.id.ETLCAll)
            if (etLCAll != null) {
                val value = etLCAll.text.toString().trim()
                return if (value.isNotEmpty()) value else Container.DEFAULT_LC_ALL
            }
            return Container.DEFAULT_LC_ALL
        }

        @JvmStatic
        fun getTimezoneFromView(view: View): String {
            val etTimezone = view.findViewById<EditText>(R.id.ETTimezone)
            if (etTimezone != null) {
                val value = etTimezone.text.toString().trim()
                return if (value.isNotEmpty()) value else Container.DEFAULT_TIMEZONE
            }
            return Container.DEFAULT_TIMEZONE
        }

        @JvmStatic
        fun loadScreenSizeSpinner(view: View, selectedValue: String) {
            val sScreenSize = view.findViewById<Spinner>(R.id.SScreenSize)
            val llCustomScreenSize = view.findViewById<LinearLayout>(R.id.LLCustomScreenSize)

            // Stored "native" token: select the Native entry by its localized
            // text (identifier matching would miss in non-English locales and
            // fall through to the custom split below, which expects "WxH").
            if (selectedValue.equals("native", ignoreCase = true)) {
                val nativeText = view.context.getString(R.string.native_resolution)
                for (i in 0 until sScreenSize.count) {
                    if (sScreenSize.getItemAtPosition(i).toString() == nativeText) {
                        sScreenSize.setSelection(i)
                        llCustomScreenSize.visibility = View.GONE
                        return
                    }
                }
            }

            sScreenSize.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) {
                    llCustomScreenSize.visibility =
                        if (sScreenSize.selectedItemPosition == 0) View.VISIBLE else View.GONE
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }

            val found = AppUtils.setSpinnerSelectionFromIdentifier(sScreenSize, selectedValue)
            if (!found) {
                sScreenSize.setSelection(0)
                val screenSize = selectedValue.split("x")
                view.findViewById<EditText>(R.id.ETScreenWidth).setText(screenSize.getOrElse(0) { "" })
                view.findViewById<EditText>(R.id.ETScreenHeight).setText(screenSize.getOrElse(1) { "" })
            }
        }

        @JvmStatic
        fun getWinComponents(view: View): String {
            val parent = view.findViewById<ViewGroup>(R.id.LLTabWinComponents)
            val views = ArrayList<View>()
            AppUtils.findViewsWithClass(parent, Spinner::class.java, views)
            val wincomponents = ArrayList<String>()

            for (item in views) {
                val spinner = item as Spinner
                wincomponents.add(spinner.tag.toString() + "=" + spinner.selectedItemPosition)
            }
            return wincomponents.joinToString(",")
        }

        @JvmStatic
        fun createWinComponentsTab(view: View, wincomponents: String) {
            val context = view.context
            val inflater = LayoutInflater.from(context)
            val tabView = view.findViewById<ViewGroup>(R.id.LLTabWinComponents)
            val directxSectionView = tabView.findViewById<ViewGroup>(R.id.LLWinComponentsDirectX)
            val generalSectionView = tabView.findViewById<ViewGroup>(R.id.LLWinComponentsGeneral)

            for (wincomponent in KeyValueSet(wincomponents)) {
                val name = wincomponent[0]
                val parent = if (name.startsWith("direct") || name.startsWith("x")) directxSectionView else generalSectionView
                val itemView = inflater.inflate(R.layout.wincomponent_list_item, parent, false)
                itemView.findViewById<TextView>(R.id.TextView).text = StringUtils.getString(context, name)
                val spinner = itemView.findViewById<Spinner>(R.id.Spinner)
                spinner.setSelection(wincomponent[1].toInt(), false)
                spinner.tag = name
                parent.addView(itemView)
            }
        }
    }
}

// ------------------------------------------------------------- Compose helpers

@Composable
private fun FieldLabel(textRes: Int) {
    Text(
        text = stringResource(textRes),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
private fun CheckRow(textRes: Int, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text(text = stringResource(textRes), style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * Keeps [content] in the composition and measured with the real constraints
 * while only placing it when [visible], so legacy widget state (spinners,
 * seek bars, env var list, ...) is never lost when the user switches tabs.
 */
@Composable
private fun TabPanel(visible: Boolean, content: @Composable () -> Unit) {
    Layout(content = content, modifier = Modifier.fillMaxWidth()) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints) }
        if (!visible) {
            layout(0, 0) {}
        } else {
            val width = placeables.maxOfOrNull { it.width } ?: 0
            val height = placeables.sumOf { it.height }
            layout(width, height) {
                var y = 0
                for (placeable in placeables) {
                    placeable.place(0, y)
                    y += placeable.height
                }
            }
        }
    }
}

@Composable
private fun LegacyHelpIcon(onClick: (View) -> Unit) {
    AndroidView(
        modifier = Modifier
            .padding(start = 4.dp)
            .size(22.dp),
        factory = { context ->
            ImageView(context).apply {
                setImageResource(R.drawable.icon_help)
                setColorFilter(0xffe0e0e0.toInt())
                setOnClickListener { view -> onClick(view) }
            }
        },
    )
}

private fun Modifier.spinnerModifier(): Modifier = this
    .fillMaxWidth()
    .height(44.dp)
