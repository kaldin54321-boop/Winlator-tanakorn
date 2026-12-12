package com.winlator

import android.app.Activity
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import com.winlator.contentdialog.ContentDialog
import com.winlator.core.AdrenotoolsDriverRepository
import com.winlator.core.AdrenotoolsDrivers
import com.winlator.core.AppUtils
import com.winlator.core.BannerlatorComponentRepository
import com.winlator.core.GPUHelper
import com.winlator.core.GeneralComponents
import com.winlator.core.PanDXVKReleaseDownloader
import com.winlator.core.PanvkDriver
import com.winlator.core.PanvkReleaseDownloader
import com.winlator.core.PreloaderDialog
import com.winlator.core.VegasReleaseDownloader
import com.winlator.core.WineInfo
import com.winlator.core.WineInstaller
import com.winlator.core.WineReleaseDownloader
import com.winlator.ui.theme.WinlatorTheme
import java.io.File

private const val DRIVER_NONE = 0
private const val DRIVER_ADRENOTOOLS = 1
private const val DRIVER_PANVK = 2

private class ManagedType(
    val type: GeneralComponents.Type,
    private val titleResId: Int,
    val driverKind: Int = DRIVER_NONE,
    private val explicitTitle: String? = null,
) {
    fun title(context: Context): String {
        if (explicitTitle != null) return explicitTitle
        return if (titleResId != 0) context.getString(titleResId) else type.title()
    }
}

private class RepoItem(val type: GeneralComponents.Type, val filename: String) {
    val displayName: String = GeneralComponents.parseDisplayText(type, filename)
}

private data class RepoEntry(val item: RepoItem, val installed: Boolean)

private class InstalledItem(val managedType: ManagedType, val name: String)

/**
 * Contents hub rebuilt in Compose.
 *
 * Repository loading, downloads, imports and removals keep calling the same
 * GeneralComponents/WineInstaller/driver APIs as before; only the two lists
 * and their tabs are Compose.
 */
class ContentsManagerFragment : Fragment() {
    private lateinit var preloaderDialog: PreloaderDialog

    private val repoEntries = mutableStateOf<List<RepoEntry>>(emptyList())
    private val installedItems = mutableStateOf<List<InstalledItem>>(emptyList())
    private val customWines = mutableStateOf<List<WineInfo>>(emptyList())
    private val repositoryLoading = mutableStateOf(false)
    private val downloading = mutableStateOf(false)
    private val selectedTab = mutableStateOf(0)
    private val adrenoGpu = mutableStateOf(false)
    private val maliGpu = mutableStateOf(false)

    private val repoItems = ArrayList<RepoItem>()
    private var repositoryLoaded = false

    private val managedTypes = listOf(
        ManagedType(GeneralComponents.Type.BOX64, 0),
        ManagedType(GeneralComponents.Type.TURNIP, 0),
        ManagedType(GeneralComponents.Type.DXVK, 0),
        ManagedType(GeneralComponents.Type.VKD3D, 0),
        ManagedType(GeneralComponents.Type.WINED3D, 0),
        ManagedType(GeneralComponents.Type.VIRGL, 0),
        ManagedType(GeneralComponents.Type.VEGAS, 0),
        ManagedType(GeneralComponents.Type.PANDXVK, 0),
        ManagedType(GeneralComponents.Type.ADRENOTOOLS_DRIVER, R.string.adrenotools_driver, DRIVER_ADRENOTOOLS, null),
        ManagedType(GeneralComponents.Type.ADRENOTOOLS_DRIVER, 0, DRIVER_PANVK, "PanVK"),
        ManagedType(GeneralComponents.Type.SOUNDFONT, 0),
    )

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
                    ContentsManagerScreen(
                        selectedTab = selectedTab.value,
                        onTabSelected = { selectedTab.value = it },
                        repositoryLoading = repositoryLoading.value,
                        repoEntries = repoEntries.value,
                        installedItems = installedItems.value,
                        customWines = customWines.value,
                        downloading = downloading.value,
                        isAdreno = adrenoGpu.value,
                        isMali = maliGpu.value,
                        onOpenBannerlatorComponents = ::showBannerlatorComponentsDownload,
                        onOpenVegas = ::showVegasDownload,
                        onOpenPanDXVK = ::showPanDXVKDownload,
                        onOpenWine = ::showWineDownload,
                        onOpenPanvk = ::showPanvkDownload,
                        onOpenAdrenotools = ::showAdrenotoolsDriverDownload,
                        onDownloadRepoItem = ::downloadComponent,
                        onImportComponent = ::showImportTypePicker,
                        onRemoveInstalled = ::confirmRemove,
                        onRemoveWine = ::confirmRemoveWine,
                    )
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        (activity as? AppCompatActivity)?.supportActionBar?.setTitle(R.string.contents_manager)

        adrenoGpu.value = GPUHelper.isAdrenoGpu(requireContext())
        maliGpu.value = GPUHelper.isMaliGpu(requireContext())

        if (repositoryLoaded || repositoryLoading.value) renderDownloads() else loadRepository()
        loadInstalledComponents()
    }

    override fun onResume() {
        super.onResume()
        loadInstalledComponents()
    }

    // ------------------------------------------------------------ repository

    private fun loadRepository() {
        val context = context ?: return
        if (repositoryLoading.value) return
        repositoryLoading.value = true
        repoItems.clear()
        renderDownloads()

        val adreno = GPUHelper.isAdrenoGpu(context)
        val activeTypes = DOWNLOADABLE_TYPES.filter {
            it != GeneralComponents.Type.TURNIP || adreno
        }
        val total = activeTypes.size
        val completed = intArrayOf(0)

        for (type in activeTypes) {
            GeneralComponents.fetchAvailableComponents(type) { names ->
                if (!isAdded) return@fetchAvailableComponents
                val activity = activity ?: return@fetchAvailableComponents
                activity.runOnUiThread {
                    if (names != null) {
                        for (filename in names) repoItems.add(RepoItem(type, filename))
                    }
                    if (++completed[0] >= total) {
                        repositoryLoading.value = false
                        repositoryLoaded = true
                        sortRepoItems()
                        renderDownloads()
                    }
                }
            }
        }
    }

    private fun sortRepoItems() {
        repoItems.sortWith(
            compareBy<RepoItem> { downloadableTypeIndex(it.type) }
                .thenByDescending { GPUHelper.vkMakeVersion(it.displayName) },
        )
    }

    private fun downloadableTypeIndex(type: GeneralComponents.Type): Int {
        val index = DOWNLOADABLE_TYPES.indexOf(type)
        return if (index >= 0) index else DOWNLOADABLE_TYPES.size
    }

    private fun renderDownloads() {
        val ctx = context ?: return
        repoEntries.value = repoItems
            .filter { it.type != GeneralComponents.Type.TURNIP || GPUHelper.isAdrenoGpu(ctx) }
            .map { RepoEntry(it, isRepoItemInstalled(it)) }
    }

    private fun isRepoItemInstalled(item: RepoItem): Boolean {
        val context = context ?: return false
        val file = File(GeneralComponents.getComponentDir(item.type, context), item.filename)
        if (file.exists()) return true
        return GeneralComponents.hasInstalledComponent(item.type, context, item.displayName)
    }

    private fun downloadComponent(item: RepoItem) {
        val activity = activity ?: return
        if (downloading.value) return
        downloading.value = true

        GeneralComponents.downloadComponent(activity, item.type, item.filename) { success ->
            downloading.value = false
            if (!isAdded) return@downloadComponent
            activity.runOnUiThread {
                if (success) {
                    AppUtils.showToast(activity, R.string.download_completed)
                    renderDownloads()
                    loadInstalledComponents()
                }
                else {
                    AppUtils.showToast(activity, R.string.a_network_error_occurred)
                }
            }
        }
    }

    private fun showVegasDownload() {
        val activity = activity ?: return
        VegasReleaseDownloader.showVegasVersionDownloadDialog(activity) {
            AppUtils.showToast(activity, R.string.component_installed)
            renderDownloads()
            loadInstalledComponents()
        }
    }

    private fun showPanDXVKDownload() {
        val activity = activity ?: return
        PanDXVKReleaseDownloader.showPanDXVKVersionDownloadDialog(activity) {
            AppUtils.showToast(activity, R.string.component_installed)
            renderDownloads()
            loadInstalledComponents()
        }
    }

    private fun showWineDownload() {
        val activity = activity ?: return
        val context = context ?: return
        val sources = arrayOf("Wine for Winlator", "Kron4ek")
        ContentDialog.showSelectionList(context, R.string.repository, sources, false) { positions ->
            if (positions.isEmpty()) return@showSelectionList
            val source = if (positions[0] == 1) WineReleaseDownloader.SOURCE_KRON4EK else WineReleaseDownloader.SOURCE_OFFICIAL
            WineInstaller.downloadAndInstallCustomWine(activity, source) {
                AppUtils.showToast(activity, R.string.component_installed)
                loadInstalledComponents()
            }
        }
    }

    private fun showPanvkDownload() {
        val activity = activity ?: return
        PanvkReleaseDownloader.showPanvkVersionDownloadDialog(activity) {
            AppUtils.showToast(activity, R.string.component_installed)
            loadInstalledComponents()
        }
    }

    private fun showAdrenotoolsDriverDownload() {
        val activity = activity ?: return
        AdrenotoolsDriverRepository.showDownloadDialog(activity) {
            AppUtils.showToast(activity, R.string.component_installed)
            loadInstalledComponents()
        }
    }

    private fun showBannerlatorComponentsDownload() {
        val activity = activity ?: return
        BannerlatorComponentRepository.showDownloadDialog(activity) {
            AppUtils.showToast(activity, R.string.component_installed)
            renderDownloads()
            loadInstalledComponents()
        }
    }

    // ------------------------------------------------------------- installed

    private fun loadInstalledComponents() {
        val context = context ?: return

        val items = ArrayList<InstalledItem>()
        for (managedType in managedTypes) {
            if (!isManagedTypeVisible(managedType, context)) continue
            if (managedType.type == GeneralComponents.Type.ADRENOTOOLS_DRIVER) {
                if (managedType.driverKind == DRIVER_ADRENOTOOLS && GPUHelper.isAdrenoGpu(context)) {
                    AdrenotoolsDrivers.ensureBundledDrivers(context)
                }
                else if (managedType.driverKind == DRIVER_PANVK && GPUHelper.isMaliGpu(context)) {
                    PanvkDriver.ensureBundledDriver(context)
                }
            }
            for (name in GeneralComponents.getInstalledComponentNames(managedType.type, context)) {
                if (!acceptInstalledItem(managedType, context, name)) continue
                items.add(InstalledItem(managedType, name))
            }
        }

        items.sortWith(Comparator { a, b ->
            val typeCompare = managedTypes.indexOf(a.managedType).compareTo(managedTypes.indexOf(b.managedType))
            if (typeCompare != 0) typeCompare else String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name)
        })

        val wines = ArrayList<WineInfo>()
        for (wineInfo in WineInstaller.getInstalledWineInfos(context)) {
            if (wineInfo != WineInfo.MAIN_WINE_INFO) wines.add(wineInfo)
        }

        installedItems.value = items
        customWines.value = wines
    }

    private fun isManagedTypeVisible(managedType: ManagedType, context: Context): Boolean {
        return when (managedType.type) {
            GeneralComponents.Type.TURNIP -> GPUHelper.isAdrenoGpu(context)
            GeneralComponents.Type.VEGAS -> GPUHelper.isAdrenoGpu(context)
            GeneralComponents.Type.PANDXVK -> GPUHelper.isMaliGpu(context)
            GeneralComponents.Type.ADRENOTOOLS_DRIVER -> when (managedType.driverKind) {
                DRIVER_ADRENOTOOLS -> GPUHelper.isAdrenoGpu(context)
                DRIVER_PANVK -> GPUHelper.isMaliGpu(context)
                else -> true
            }
            else -> true
        }
    }

    private fun acceptInstalledItem(managedType: ManagedType, context: Context, name: String): Boolean {
        if (managedType.type == GeneralComponents.Type.ADRENOTOOLS_DRIVER) {
            if (name.equals("System", ignoreCase = true)) return false
            val panvk = PanvkDriver.isPanvkDriver(context, name)
            if (managedType.driverKind == DRIVER_ADRENOTOOLS) return !panvk
            if (managedType.driverKind == DRIVER_PANVK) return panvk
        }
        return true
    }

    private fun confirmRemove(item: InstalledItem) {
        val activity = activity ?: return
        ContentDialog.confirm(activity, R.string.do_you_want_to_remove_this_component_version) {
            GeneralComponents.removeComponent(item.managedType.type, activity, item.name)
            loadInstalledComponents()
            if (repositoryLoaded) renderDownloads()
        }
    }

    private fun confirmRemoveWine(wineInfo: WineInfo) {
        val activity = activity ?: return
        ContentDialog.confirm(activity, R.string.do_you_want_to_remove_this_wine_version) {
            preloaderDialog.show(R.string.removing_wine)
            WineInstaller.removeInstalledWineAsync(activity, wineInfo) { success ->
                activity.runOnUiThread {
                    preloaderDialog.close()
                    AppUtils.showToast(
                        activity,
                        if (success) R.string.wine_version_removed else R.string.unable_to_remove_this_wine_version,
                    )
                    if (success) loadInstalledComponents()
                }
            }
        }
    }

    // ---------------------------------------------------------------- import

    private fun showImportTypePicker() {
        val context = context ?: return

        val titles = ArrayList<String>()
        val types = ArrayList<GeneralComponents.Type?>()
        addImportOption(titles, types, GeneralComponents.Type.BOX64)
        if (GPUHelper.isAdrenoGpu(context)) addImportOption(titles, types, GeneralComponents.Type.TURNIP)
        addImportOption(titles, types, GeneralComponents.Type.DXVK)
        addImportOption(titles, types, GeneralComponents.Type.VKD3D)
        addImportOption(titles, types, GeneralComponents.Type.WINED3D)
        addImportOption(titles, types, GeneralComponents.Type.VIRGL)
        addImportOption(titles, types, GeneralComponents.Type.SOUNDFONT)
        titles.add("Wine")
        types.add(null)
        if (GPUHelper.isAdrenoGpu(context)) addImportOption(titles, types, GeneralComponents.Type.VEGAS)
        if (GPUHelper.isMaliGpu(context)) addImportOption(titles, types, GeneralComponents.Type.PANDXVK)
        if (GPUHelper.isAdrenoGpu(context)) {
            titles.add(context.getString(R.string.adrenotools_driver))
            types.add(GeneralComponents.Type.ADRENOTOOLS_DRIVER)
        }
        else if (GPUHelper.isMaliGpu(context)) {
            titles.add("PanVK")
            types.add(GeneralComponents.Type.ADRENOTOOLS_DRIVER)
        }

        ContentDialog.showSelectionList(context, R.string.select_component_type, titles.toTypedArray(), false) { positions ->
            if (positions.isEmpty()) return@showSelectionList
            val type = types[positions[0]]
            if (type == null) startWineImport() else startImport(type)
        }
    }

    private fun addImportOption(
        titles: ArrayList<String>,
        types: ArrayList<GeneralComponents.Type?>,
        type: GeneralComponents.Type,
    ) {
        titles.add(type.title())
        types.add(type)
    }

    private fun startImport(type: GeneralComponents.Type) {
        val activity = activity as? MainActivity ?: return
        activity.setOpenFileCallback { uri ->
            if (uri == null) return@setOpenFileCallback
            val identifier = GeneralComponents.installComponentFromUri(activity, type, uri)
            if (identifier == null) {
                AppUtils.showToast(activity, R.string.unable_to_import_component)
                return@setOpenFileCallback
            }
            AppUtils.showToast(activity, R.string.component_installed)
            loadInstalledComponents()
            if (repositoryLoaded) renderDownloads()
        }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "*/*"
        activity.startActivityForResult(intent, MainActivity.OPEN_FILE_REQUEST_CODE.toInt())
    }

    private fun startWineImport() {
        val activity = activity as? MainActivity ?: return
        activity.setOpenFileCallback { uri ->
            if (uri == null) return@setOpenFileCallback
            WineInstaller.installCustomWineFromUri(activity, uri) {
                AppUtils.showToast(activity, R.string.component_installed)
                loadInstalledComponents()
            }
        }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "*/*"
        activity.startActivityForResult(intent, MainActivity.OPEN_FILE_REQUEST_CODE.toInt())
    }

    companion object {
        private val DOWNLOADABLE_TYPES = arrayOf(
            GeneralComponents.Type.BOX64,
            GeneralComponents.Type.TURNIP,
            GeneralComponents.Type.DXVK,
            GeneralComponents.Type.VKD3D,
            GeneralComponents.Type.WINED3D,
        )
    }
}

// ------------------------------------------------------------- Compose UI

@Composable
private fun ContentsManagerScreen(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
    repositoryLoading: Boolean,
    repoEntries: List<RepoEntry>,
    installedItems: List<InstalledItem>,
    customWines: List<WineInfo>,
    downloading: Boolean,
    isAdreno: Boolean,
    isMali: Boolean,
    onOpenBannerlatorComponents: () -> Unit,
    onOpenVegas: () -> Unit,
    onOpenPanDXVK: () -> Unit,
    onOpenWine: () -> Unit,
    onOpenPanvk: () -> Unit,
    onOpenAdrenotools: () -> Unit,
    onDownloadRepoItem: (RepoItem) -> Unit,
    onImportComponent: () -> Unit,
    onRemoveInstalled: (InstalledItem) -> Unit,
    onRemoveWine: (WineInfo) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.primary,
        ) {
            Tab(
                selected = selectedTab == 0,
                onClick = { onTabSelected(0) },
                text = { Text(stringResource(R.string.downloads)) },
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { onTabSelected(1) },
                text = { Text(stringResource(R.string.store_installed)) },
            )
        }

        if (selectedTab == 0) {
            DownloadsTab(
                repositoryLoading = repositoryLoading,
                repoEntries = repoEntries,
                downloading = downloading,
                isAdreno = isAdreno,
                isMali = isMali,
                onOpenBannerlatorComponents = onOpenBannerlatorComponents,
                onOpenVegas = onOpenVegas,
                onOpenPanDXVK = onOpenPanDXVK,
                onOpenWine = onOpenWine,
                onOpenPanvk = onOpenPanvk,
                onOpenAdrenotools = onOpenAdrenotools,
                onDownloadRepoItem = onDownloadRepoItem,
            )
        }
        else {
            InstalledTab(
                installedItems = installedItems,
                customWines = customWines,
                onImportComponent = onImportComponent,
                onRemoveInstalled = onRemoveInstalled,
                onRemoveWine = onRemoveWine,
            )
        }
    }
}

@Composable
private fun DownloadsTab(
    repositoryLoading: Boolean,
    repoEntries: List<RepoEntry>,
    downloading: Boolean,
    isAdreno: Boolean,
    isMali: Boolean,
    onOpenBannerlatorComponents: () -> Unit,
    onOpenVegas: () -> Unit,
    onOpenPanDXVK: () -> Unit,
    onOpenWine: () -> Unit,
    onOpenPanvk: () -> Unit,
    onOpenAdrenotools: () -> Unit,
    onDownloadRepoItem: (RepoItem) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item { SectionHeader(stringResource(R.string.repository)) }
        item {
            SourceRow("DXVK / VKD3D", "Official · StevenMXZ · Arihany · Nightlies", onOpenBannerlatorComponents)
        }
        if (isAdreno) item {
            SourceRow(GeneralComponents.Type.VEGAS.title(), "isygold/vegas-releases", onOpenVegas)
        }
        if (isMali) item {
            SourceRow(GeneralComponents.Type.PANDXVK.title(), "isygold/panDXVK", onOpenPanDXVK)
        }
        item { SourceRow("Wine", "Wine for Winlator · Kron4ek", onOpenWine) }
        if (isMali) item {
            SourceRow("PanVK", "FristOneRR · PanVK driver", onOpenPanvk)
        }
        if (isAdreno) item {
            SourceRow(
                stringResource(R.string.adrenotools_driver),
                "Kimchi · MTR/WinNative · Banners-Turnip · StevenMXZ · whitebelyash",
                onOpenAdrenotools,
            )
        }

        item { SectionHeader("Bruno · installable_components") }
        item { HintRow(GeneralComponents.INSTALLABLE_COMPONENTS_REPO_URL) }

        if (repoEntries.isEmpty()) {
            item {
                HintRow(
                    stringResource(
                        if (repositoryLoading) R.string.loading else R.string.there_are_no_items_to_download,
                    ),
                )
            }
        }
        else {
            var currentType: GeneralComponents.Type? = null
            repoEntries.forEach { entry ->
                if (entry.item.type != currentType) {
                    currentType = entry.item.type
                    item(key = "header-${entry.item.type.name}") {
                        SectionHeader(entry.item.type.title())
                    }
                }
                item(key = "item-${entry.item.type.name}-${entry.item.filename}") {
                    RepoItemRow(
                        entry = entry,
                        downloading = downloading,
                        onDownload = { onDownloadRepoItem(entry.item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun InstalledTab(
    installedItems: List<InstalledItem>,
    customWines: List<WineInfo>,
    onImportComponent: () -> Unit,
    onRemoveInstalled: (InstalledItem) -> Unit,
    onRemoveWine: (WineInfo) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Button(
            onClick = onImportComponent,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Text(stringResource(R.string.import_component))
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Box(modifier = Modifier.weight(1f)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(installedItems) { item ->
                    InstalledRow(
                        title = item.name,
                        subtitle = item.managedType.title(androidx.compose.ui.platform.LocalContext.current),
                        removable = item.managedType.type != GeneralComponents.Type.ADRENOTOOLS_DRIVER ||
                            !isBundledDriver(item),
                        onRemove = { onRemoveInstalled(item) },
                    )
                }
                if (customWines.isNotEmpty()) {
                    item { SectionHeader("Wine") }
                    items(customWines) { wineInfo ->
                        InstalledRow(
                            title = wineInfo.toString(),
                            subtitle = "Wine",
                            removable = true,
                            onRemove = { onRemoveWine(wineInfo) },
                        )
                    }
                }
            }

            if (installedItems.isEmpty() && customWines.isEmpty()) {
                Text(
                    text = stringResource(R.string.no_components_installed),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
    }
}

/** Bundled driver entries cannot be removed; mirrors the legacy isRemovable() rules. */
private fun isBundledDriver(item: InstalledItem): Boolean {
    return when (item.managedType.driverKind) {
        DRIVER_ADRENOTOOLS -> AdrenotoolsDrivers.isBundledName(item.name)
        DRIVER_PANVK -> PanvkDriver.isBundledDriverName(item.name)
        else -> false
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp),
    )
}

@Composable
private fun HintRow(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

@Composable
private fun SourceRow(title: String, subtitle: String, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Filled.Download,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun RepoItemRow(entry: RepoEntry, downloading: Boolean, onDownload: () -> Unit) {
    val installed = entry.installed
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.item.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = entry.item.type.title() + " · " + entry.item.filename +
                        if (installed) " · " + stringResource(R.string.store_installed) else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onDownload, enabled = !installed && !downloading) {
                Icon(
                    imageVector = Icons.Filled.Download,
                    contentDescription = null,
                    tint = if (installed) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                    }
                    else MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun InstalledRow(title: String, subtitle: String, removable: Boolean, onRemove: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Inventory2,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (removable) {
                IconButton(onClick = onRemove) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = stringResource(R.string.remove),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
