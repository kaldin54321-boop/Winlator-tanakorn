package com.winlator

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.HardwarePropertiesManager
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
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
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import com.winlator.ui.theme.WinlatorTheme
import java.io.BufferedReader
import java.io.File
import java.io.FileReader
import java.io.FilenameFilter
import java.io.IOException
import java.util.Locale

private data class InfoRow(
    val label: String,
    val value: String? = null,
    val supported: Boolean? = null,
)

private data class InfoSection(
    val titleRes: Int,
    val rows: List<InfoRow>,
)

private data class GlInfo(
    val renderer: String? = null,
    val vendor: String? = null,
    val glVersion: String? = null,
    val gles20: Boolean = false,
    val gles30: Boolean = false,
    val gles31: Boolean = false,
    val gles32: Boolean = false,
)

/**
 * Device information screen rebuilt in Compose.
 *
 * The hardware readers (CPU/GPU/battery/thermal) are ported 1:1 from the
 * legacy fragment and the chipset tables live in [DeviceInfoCatalog]; this
 * screen is read-only and touches nothing in the Wine/XServer stack.
 */
class DeviceFragment : Fragment() {
    private val sectionsState = androidx.compose.runtime.mutableStateOf<List<InfoSection>>(emptyList())
    private val cpuNameState = androidx.compose.runtime.mutableStateOf("")
    private val cpuCoresState = androidx.compose.runtime.mutableStateOf("")
    private val glInfoState = androidx.compose.runtime.mutableStateOf<GlInfo?>(null)
    private var rawChipModel = ""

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
                    DeviceScreen(
                        cpuName = cpuNameState.value,
                        cpuCores = cpuCoresState.value,
                        sections = sectionsState.value,
                        glInfo = glInfoState.value,
                    )
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        (activity as? AppCompatActivity)?.supportActionBar?.setTitle(R.string.device)

        rawChipModel = resolveRawChipModel()
        cpuNameState.value = describeChipName(rawChipModel)
        cpuCoresState.value = "${Runtime.getRuntime().availableProcessors()} ${getString(R.string.device_cpu_cores)}"

        sectionsState.value = listOf(
            InfoSection(R.string.device_os, osRows()),
            InfoSection(R.string.device_cpu, socRows()),
            InfoSection(R.string.device_cpu_per_core, perCoreRows()),
            InfoSection(R.string.device_gpu, emptyList()),
            InfoSection(R.string.device_ram, ramRows()),
            InfoSection(R.string.device_battery, batteryRows()),
            InfoSection(R.string.device_opengl, emptyList()),
            InfoSection(R.string.device_vulkan, vulkanRows()),
        )

        val appContext = requireContext().applicationContext
        Thread {
            val info = queryGlInfo(appContext)
            activity?.runOnUiThread { glInfoState.value = info }
        }.start()
    }

    // ---------------------------------------------------------------- rows

    private fun resolveRawChipModel(): String {
        var rawModel = ""
        if (Build.VERSION.SDK_INT >= 31) {
            rawModel = try {
                Build.SOC_MODEL ?: ""
            }
            catch (e: Exception) {
                ""
            }
        }
        if (rawModel.isEmpty() || rawModel == "unknown") rawModel = readCpuInfoField("Hardware") ?: ""
        if (rawModel.isEmpty()) rawModel = Build.HARDWARE ?: ""
        return rawModel.trim()
    }

    private fun describeChipName(rawModel: String): String {
        val friendlyName = DeviceInfoCatalog.resolveChipName(rawModel)
        return when {
            friendlyName != null && friendlyName != rawModel -> "$friendlyName ($rawModel)"
            friendlyName != null -> friendlyName
            else -> "—"
        }
    }

    private fun osRows(): List<InfoRow> = listOf(
        InfoRow(getString(R.string.device_os_version), "Android ${Build.VERSION.RELEASE}"),
        InfoRow(getString(R.string.device_api_level), Build.VERSION.SDK_INT.toString()),
        InfoRow(getString(R.string.device_security_patch), Build.VERSION.SECURITY_PATCH),
        InfoRow(getString(R.string.device_build), Build.DISPLAY),
        InfoRow(getString(R.string.device_kernel), readKernelVersion()),
        InfoRow(getString(R.string.device_manufacturer), Build.MANUFACTURER),
        InfoRow(getString(R.string.device_model), Build.MODEL),
        InfoRow(getString(R.string.device_board), Build.BOARD),
        InfoRow(getString(R.string.device_bootloader), Build.BOOTLOADER),
    )

    private fun socRows(): List<InfoRow> {
        val socManufacturer = if (Build.VERSION.SDK_INT >= 31) {
            try {
                Build.SOC_MANUFACTURER?.takeUnless { it == "unknown" }
            }
            catch (e: Exception) {
                null
            }
        }
        else null
        val maxFreqKHz = readMaxCpuFreqKHz()
        val maxFreq = if (maxFreqKHz > 0) String.format(Locale.US, "%.2f GHz", maxFreqKHz / 1_000_000.0) else null
        val tempC = readCpuTemperatureCelsius()
        return listOf(
            InfoRow(getString(R.string.device_soc_manufacturer), socManufacturer),
            InfoRow(getString(R.string.device_primary_abi), Build.SUPPORTED_ABIS.firstOrNull()),
            InfoRow(getString(R.string.device_supported_abis), Build.SUPPORTED_ABIS.joinToString(", ")),
            InfoRow(getString(R.string.device_max_freq), maxFreq),
            InfoRow(getString(R.string.device_process_node), DeviceInfoCatalog.nodeSize(rawChipModel)),
            InfoRow(getString(R.string.device_release_date), DeviceInfoCatalog.releaseDate(rawChipModel)),
            InfoRow(getString(R.string.device_cpu_temp), tempC?.let { String.format(Locale.US, "%.1f°C", it) }),
        )
    }

    private fun perCoreRows(): List<InfoRow> {
        val rows = ArrayList<InfoRow>()
        val cores = Runtime.getRuntime().availableProcessors()
        for (i in 0 until cores) {
            val base = "/sys/devices/system/cpu/cpu$i/cpufreq/"
            val curKHz = readLongFromFile(base + "scaling_cur_freq")
            val minKHz = readLongFromFile(base + "scaling_min_freq")
            val maxKHz = readLongFromFile(base + "cpuinfo_max_freq")
            val onlineRaw = readFirstLine(File("/sys/devices/system/cpu/cpu$i/online"))
            val online = onlineRaw == null || onlineRaw.trim() == "1"
            val value: String? = when {
                !online -> getString(R.string.device_cpu_offline)
                curKHz > 0 && minKHz > 0 && maxKHz > 0 ->
                    String.format(Locale.US, "%.2f GHz (%.2f–%.2f GHz)", curKHz / 1_000_000.0, minKHz / 1_000_000.0, maxKHz / 1_000_000.0)
                maxKHz > 0 -> String.format(Locale.US, "%.2f GHz max", maxKHz / 1_000_000.0)
                else -> null
            }
            rows.add(InfoRow("CPU$i", value))
        }
        return rows
    }

    private fun ramRows(): List<InfoRow> {
        val am = requireContext().getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return listOf(
            InfoRow(getString(R.string.device_ram_total), formatBytes(mi.totalMem)),
            InfoRow(getString(R.string.device_ram_available), formatBytes(mi.availMem)),
        )
    }

    private fun batteryRows(): List<InfoRow> {
        val context = requireContext()
        val batteryStatus = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager

        var level = -1
        if (batteryStatus != null) {
            val rawLevel = batteryStatus.getIntExtra("level", -1)
            val scale = batteryStatus.getIntExtra("scale", -1)
            if (rawLevel >= 0 && scale > 0) level = Math.round(rawLevel * 100.0f / scale)
        }

        val rows = ArrayList<InfoRow>()
        rows.add(InfoRow(getString(R.string.device_battery_level), if (level >= 0) "$level%" else null))
        rows.add(InfoRow(getString(R.string.device_battery_status), describeBatteryStatus(batteryStatus)))
        rows.add(InfoRow(getString(R.string.device_battery_health), describeBatteryHealth(batteryStatus)))

        val voltageMv = batteryStatus?.getIntExtra("voltage", -1) ?: -1
        rows.add(InfoRow(getString(R.string.device_battery_voltage), if (voltageMv > 0) String.format(Locale.US, "%.2f V", voltageMv / 1000.0) else null))

        val tempTenths = batteryStatus?.getIntExtra("temperature", -1) ?: -1
        rows.add(InfoRow(getString(R.string.device_battery_temperature), if (tempTenths != -1) String.format(Locale.US, "%.1f°C", tempTenths / 10.0) else null))

        rows.add(InfoRow(getString(R.string.device_battery_technology), batteryStatus?.getStringExtra("technology")))

        val designCapacityMah = readBatteryDesignCapacityMah(context)
        rows.add(InfoRow(getString(R.string.device_battery_design_capacity), if (designCapacityMah > 0) "$designCapacityMah mAh" else null))

        val chargeCounterUah = batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) ?: Int.MIN_VALUE
        rows.add(InfoRow(getString(R.string.device_battery_charge_counter), if (chargeCounterUah > 0) "${chargeCounterUah / 1000} mAh" else null))

        if (Build.VERSION.SDK_INT >= 34 && batteryStatus != null) {
            val cycleCount = batteryStatus.getIntExtra("android.os.extra.CYCLE_COUNT", -1)
            rows.add(InfoRow(getString(R.string.device_battery_cycle_count), if (cycleCount >= 0) cycleCount.toString() else null))
        }
        else {
            rows.add(InfoRow(getString(R.string.device_battery_cycle_count), getString(R.string.device_battery_not_available)))
        }
        return rows
    }

    private fun vulkanRows(): List<InfoRow> {
        val pm = requireContext().packageManager
        val versions = linkedMapOf(
            "Vulkan 1.0" to pm.hasSystemFeature("android.hardware.vulkan.level", 0),
            "Vulkan 1.1" to pm.hasSystemFeature("android.hardware.vulkan.version", 0x401000),
            "Vulkan 1.2" to pm.hasSystemFeature("android.hardware.vulkan.version", 0x402000),
            "Vulkan 1.3" to pm.hasSystemFeature("android.hardware.vulkan.version", 0x403000),
        )
        val rows = ArrayList<InfoRow>()
        var anyVulkan = false
        for ((label, supported) in versions) {
            rows.add(InfoRow(label, supported = supported))
            if (supported) anyVulkan = true
        }
        if (!anyVulkan) rows.add(InfoRow(getString(R.string.device_not_supported)))
        return rows
    }

    // ------------------------------------------------------------- helpers

    private fun describeBatteryHealth(batteryStatus: Intent?): String? {
        if (batteryStatus == null) return null
        return when (batteryStatus.getIntExtra("health", -1)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> getString(R.string.device_battery_health_good)
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> getString(R.string.device_battery_health_overheat)
            BatteryManager.BATTERY_HEALTH_DEAD -> getString(R.string.device_battery_health_dead)
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> getString(R.string.device_battery_health_over_voltage)
            BatteryManager.BATTERY_HEALTH_COLD -> getString(R.string.device_battery_health_cold)
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> getString(R.string.device_battery_health_failure)
            else -> getString(R.string.device_battery_unknown)
        }
    }

    private fun describeBatteryStatus(batteryStatus: Intent?): String? {
        if (batteryStatus == null) return null
        return when (batteryStatus.getIntExtra("status", -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> getString(R.string.device_battery_status_charging)
            BatteryManager.BATTERY_STATUS_DISCHARGING -> getString(R.string.device_battery_status_discharging)
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> getString(R.string.device_battery_status_not_charging)
            BatteryManager.BATTERY_STATUS_FULL -> getString(R.string.device_battery_status_full)
            else -> getString(R.string.device_battery_unknown)
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return "—"
        val gb = bytes / 1073741824.0
        if (gb >= 1.0) return String.format(Locale.US, "%.1f GB", gb)
        val mb = bytes / 1048576.0
        return String.format(Locale.US, "%.0f MB", mb)
    }

    private fun checkGlesVersionFeature(pm: PackageManager, hexVersion: Int): Boolean {
        return pm.hasSystemFeature("android.hardware.opengles.version", hexVersion)
    }

    private fun queryGlInfo(context: Context): GlInfo {
        val display = EGL14.eglGetDisplay(0)
        if (display == EGL14.EGL_NO_DISPLAY) return GlInfo()
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return GlInfo()
        val attribs = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, 4, EGL14.EGL_RED_SIZE, 1, EGL14.EGL_NONE)
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] == 0) {
            EGL14.eglTerminate(display)
            return GlInfo()
        }
        val config = configs[0] ?: run {
            EGL14.eglTerminate(display)
            return GlInfo()
        }
        val pbufAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        val surface = EGL14.eglCreatePbufferSurface(display, config, pbufAttribs, 0)
        if (surface == EGL14.EGL_NO_SURFACE) {
            EGL14.eglTerminate(display)
            return GlInfo()
        }
        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        val ctx = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        if (ctx == EGL14.EGL_NO_CONTEXT) {
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglTerminate(display)
            return GlInfo()
        }
        EGL14.eglMakeCurrent(display, surface, surface, ctx)
        val renderer = GLES20.glGetString(GLES20.GL_RENDERER)
        val vendor = GLES20.glGetString(GLES20.GL_VENDOR)
        val glVersion = GLES20.glGetString(GLES20.GL_VERSION)
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroyContext(display, ctx)
        EGL14.eglDestroySurface(display, surface)

        val gles30 = tryCreateGlesContext(display, config, 3)
        val pm = context.packageManager
        val aep = pm.hasSystemFeature("android.hardware.opengles.aep")
        val gles31 = aep || checkGlesVersionFeature(pm, 0x30001)
        val gles32 = checkGlesVersionFeature(pm, 0x30002)
        EGL14.eglTerminate(display)

        return GlInfo(
            renderer = renderer ?: "—",
            vendor = vendor ?: "—",
            glVersion = glVersion ?: "—",
            gles20 = renderer != null,
            gles30 = gles30,
            gles31 = gles31,
            gles32 = gles32,
        )
    }

    private fun tryCreateGlesContext(display: EGLDisplay, config: EGLConfig, ver: Int): Boolean {
        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, ver, EGL14.EGL_NONE)
        val ctx = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        if (ctx != EGL14.EGL_NO_CONTEXT) {
            EGL14.eglDestroyContext(display, ctx)
            return true
        }
        EGL14.eglGetError()
        return false
    }

    private fun readBatteryDesignCapacityMah(context: Context): Int {
        return try {
            val clazz = Class.forName("com.android.internal.os.PowerProfile")
            val powerProfile = clazz.getConstructor(Context::class.java).newInstance(context)
            val result = clazz.getMethod("getBatteryCapacity").invoke(powerProfile)
            (result as Double).toInt()
        }
        catch (e: Exception) {
            -1
        }
    }

    private fun readCpuInfoField(field: String): String? {
        try {
            BufferedReader(FileReader("/proc/cpuinfo")).use { br ->
                var line = br.readLine()
                while (line != null) {
                    if (line.startsWith(field)) {
                        val colon = line.indexOf(':')
                        if (colon >= 0) return line.substring(colon + 1).trim()
                    }
                    line = br.readLine()
                }
            }
        }
        catch (e: IOException) {
        }
        return null
    }

    private fun readCpuTemperatureCelsius(): Float? {
        try {
            val hpm = requireContext().getSystemService(Context.HARDWARE_PROPERTIES_SERVICE) as? HardwarePropertiesManager
            if (hpm != null) {
                val temps = hpm.getDeviceTemperatures(HardwarePropertiesManager.DEVICE_TEMPERATURE_CPU, 0)
                for (t in temps) {
                    if (t > -50.0f && t < 150.0f) return t
                }
            }
        }
        catch (e: Exception) {
        }
        val thermalDir = File("/sys/class/thermal")
        val zones = thermalDir.listFiles(FilenameFilter { _, name -> name.startsWith("thermal_zone") }) ?: return null
        for (zone in zones) {
            val type = readFirstLine(File(zone, "type")) ?: continue
            val typeLower = type.lowercase(Locale.US)
            if (!typeLower.contains("cpu") && !typeLower.contains("soc") && !typeLower.contains("apps")) continue
            val tempRaw = readFirstLine(File(zone, "temp")) ?: continue
            try {
                val milliC = tempRaw.trim().toLong()
                val celsius = if (milliC > 1000) milliC / 1000.0f else milliC.toFloat()
                if (celsius > -50.0f && celsius < 150.0f) return celsius
            }
            catch (e: NumberFormatException) {
            }
        }
        return null
    }

    private fun readFirstLine(file: File): String? {
        return try {
            BufferedReader(FileReader(file)).use { it.readLine() }
        }
        catch (e: IOException) {
            null
        }
    }

    private fun readKernelVersion(): String {
        return try {
            BufferedReader(FileReader("/proc/version")).use { br ->
                val line = br.readLine()
                if (line != null && line.startsWith("Linux version ")) {
                    val rest = line.substring("Linux version ".length)
                    val space = rest.indexOf(' ')
                    if (space > 0) rest.substring(0, space) else rest
                }
                else line
            }
        }
        catch (e: IOException) {
            System.getProperty("os.version")
        }
    }

    private fun readLongFromFile(path: String): Long {
        return try {
            BufferedReader(FileReader(path)).use { br ->
                val line = br.readLine()
                if (line != null) line.trim().toLong() else -1L
            }
        }
        catch (e: Exception) {
            -1L
        }
    }

    private fun readMaxCpuFreqKHz(): Long {
        var maxFreq = -1L
        val cores = Runtime.getRuntime().availableProcessors()
        for (i in 0 until cores) {
            val freq = readLongFromFile("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq")
            if (freq > maxFreq) maxFreq = freq
        }
        return maxFreq
    }
}

// ------------------------------------------------------------- Compose UI

@Composable
private fun DeviceScreen(
    cpuName: String,
    cpuCores: String,
    sections: List<InfoSection>,
    glInfo: GlInfo?,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { DeviceHero() }
        items(sections) { section ->
            when (section.titleRes) {
                R.string.device_cpu -> CpuSectionCard(cpuName, cpuCores, section.rows)
                R.string.device_gpu -> InfoSectionCard(
                    titleRes = section.titleRes,
                    rows = listOf(
                        InfoRow(stringResource(R.string.device_gpu_renderer), glInfo?.renderer ?: "…"),
                        InfoRow(stringResource(R.string.device_gpu_vendor), glInfo?.vendor ?: "…"),
                    ),
                )
                R.string.device_opengl -> InfoSectionCard(
                    titleRes = section.titleRes,
                    rows = glInfo?.let { glRows(it) } ?: listOf(InfoRow("…")),
                )
                else -> InfoSectionCard(section.titleRes, section.rows)
            }
        }
    }
}

@Composable
private fun glRows(gl: GlInfo): List<InfoRow> {
    return listOf(
        InfoRow("GL_VERSION", gl.glVersion ?: "—"),
        InfoRow("OpenGL ES 2.0", supported = gl.gles20),
        InfoRow("OpenGL ES 3.0", supported = gl.gles30),
        InfoRow("OpenGL ES 3.1", supported = gl.gles31),
        InfoRow("OpenGL ES 3.2", supported = gl.gles32),
    )
}

@Composable
private fun DeviceHero() {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = colors.surface,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .background(
                    Brush.verticalGradient(
                        listOf(colors.primary.copy(alpha = 0.20f), colors.surface),
                    ),
                )
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.primary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Smartphone,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(26.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text(
                    text = Build.MODEL ?: "Device",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface,
                )
                Text(
                    text = "Android ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CpuSectionCard(cpuName: String, cpuCores: String, rows: List<InfoRow>) {
    SectionShell(R.string.device_cpu) {
        Text(
            text = cpuName,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = cpuCores,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        rows.forEach { InfoRowView(it) }
    }
}

@Composable
private fun InfoSectionCard(titleRes: Int, rows: List<InfoRow>) {
    SectionShell(titleRes) {
        rows.forEach { InfoRowView(it) }
    }
}

@Composable
private fun SectionShell(titleRes: Int, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun InfoRowView(row: InfoRow) {
    val value: String
    val valueColor: Color
    if (row.supported != null) {
        value = if (row.supported) "✓ ${stringResource(R.string.device_supported)}"
                else "✗ ${stringResource(R.string.device_not_supported)}"
        valueColor = if (row.supported) Color(0xFF4CAF50) else Color(0xFFF44336)
    }
    else {
        value = row.value ?: "—"
        valueColor = MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
    ) {
        Text(
            text = row.label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = valueColor,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1.3f),
        )
    }
}
