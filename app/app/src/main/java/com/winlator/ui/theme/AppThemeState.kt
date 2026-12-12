package com.winlator.ui.theme

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.preference.PreferenceManager
import com.winlator.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine

/**
 * Global, process-wide theme holder. It survives activity re-creation and is
 * shared by every Compose surface in the app (main shell, theme screen, wizard).
 */
object AppThemeState {
    private const val PREFS_NAME = "winlator_theme"
    private const val KEY_PRESET = "preset_index"
    private const val KEY_ACCENT = "custom_accent"
    private const val KEY_CUSTOM_BASE = "custom_base_index"

    private var themePrefs: SharedPreferences? = null
    private var appPrefs: SharedPreferences? = null
    private var prefListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    private val _presetIndex = MutableStateFlow(0)
    val presetIndex: StateFlow<Int> = _presetIndex

    private val _customAccent = MutableStateFlow(FrostPrimary)
    val customAccent: StateFlow<Color> = _customAccent

    private val _customBaseIndex = MutableStateFlow(0)
    val customBaseIndex: StateFlow<Int> = _customBaseIndex

    private val _isDarkMode = MutableStateFlow(true)
    val isDarkMode: StateFlow<Boolean> = _isDarkMode

    /** 0 = light, 1 = dark, 2 = follow system (matches the app_theme pref). */
    private val _themeMode = MutableStateFlow(1)
    val themeMode: StateFlow<Int> = _themeMode

    private val _systemDark = MutableStateFlow(true)

    private fun computeDarkMode(): Boolean = when (_themeMode.value) {
        0 -> false
        2 -> _systemDark.value
        else -> true
    }

    private fun refreshDarkMode() {
        _isDarkMode.value = computeDarkMode()
    }

    private fun isSystemDark(context: Context): Boolean {
        val nightMask = context.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK
        return nightMask == android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    /** Synchronously computed initial scheme; avoids a first-frame colour flash. */
    @Volatile
    private var snapshot: ColorScheme = themePresets.first().toColorScheme()

    val colorScheme = combine(_presetIndex, _customAccent, _customBaseIndex, _isDarkMode) { index, accent, baseIndex, dark ->
        val preset = if (index == CUSTOM_PRESET_INDEX) {
            themePresets.getOrElse(baseIndex) { themePresets.first() }
        } else {
            themePresets.getOrElse(index) { themePresets.first() }
        }
        val override = if (index == CUSTOM_PRESET_INDEX) accent else null
        if (dark) preset.toColorScheme(override) else preset.toLightColorScheme(override)
    }

    @JvmStatic
    @Synchronized
    fun init(context: Context) {
        val generalPrefs = PreferenceManager.getDefaultSharedPreferences(context)
        if (themePrefs == null) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            themePrefs = prefs
            appPrefs = generalPrefs

            _presetIndex.value = prefs.getInt(KEY_PRESET, 0).coerceIn(0, themePresets.lastIndex)
            _customAccent.value = Color(prefs.getInt(KEY_ACCENT, FrostPrimary.toArgb()))
            _customBaseIndex.value = prefs.getInt(KEY_CUSTOM_BASE, 0).coerceIn(0, CUSTOM_PRESET_INDEX)

            prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == "app_theme") {
                    _themeMode.value = generalPrefs.getInt("app_theme", 1).coerceIn(0, 2)
                    refreshDarkMode()
                    refreshSnapshot()
                }
            }
            generalPrefs.registerOnSharedPreferenceChangeListener(prefListener)
        }
        // Re-read on every init (called at activity/dialog creation) so the
        // System mode tracks device night-mode changes across recreations.
        _themeMode.value = generalPrefs.getInt("app_theme", _themeMode.value).coerceIn(0, 2)
        _systemDark.value = isSystemDark(context)
        refreshDarkMode()
        refreshSnapshot()
    }

    /** Persists and applies a theme mode: 0 light, 1 dark, 2 follow system. */
    fun setThemeMode(mode: Int) {
        val safe = mode.coerceIn(0, 2)
        _themeMode.value = safe
        appPrefs?.edit()?.putInt("app_theme", safe)?.apply()
        refreshDarkMode()
        refreshSnapshot()
    }

    fun setPreset(index: Int) {
        val safe = index.coerceIn(0, themePresets.lastIndex)
        _presetIndex.value = safe
        themePrefs?.edit()?.putInt(KEY_PRESET, safe)?.apply()
        refreshSnapshot()
    }

    fun setCustomAccent(color: Color) {
        if (_presetIndex.value != CUSTOM_PRESET_INDEX) {
            _customBaseIndex.value = _presetIndex.value.coerceIn(0, CUSTOM_PRESET_INDEX)
            themePrefs?.edit()?.putInt(KEY_CUSTOM_BASE, _customBaseIndex.value)?.apply()
        }
        _customAccent.value = color
        _presetIndex.value = CUSTOM_PRESET_INDEX
        themePrefs?.edit()
            ?.putInt(KEY_ACCENT, color.toArgb())
            ?.putInt(KEY_PRESET, CUSTOM_PRESET_INDEX)
            ?.apply()
        refreshSnapshot()
    }

    fun resetToDefaults() {
        _presetIndex.value = 0
        _customAccent.value = FrostPrimary
        _customBaseIndex.value = 0
        themePrefs?.edit()
            ?.putInt(KEY_PRESET, 0)
            ?.putInt(KEY_ACCENT, FrostPrimary.toArgb())
            ?.putInt(KEY_CUSTOM_BASE, 0)
            ?.apply()
        refreshSnapshot()
    }

    fun currentColorSchemeSnapshot(): ColorScheme = snapshot

    @JvmStatic
    fun getCurrentAccentArgb(): Int = currentColorSchemeSnapshot().primary.toArgb()

    @JvmStatic
    fun getCurrentOnSurfaceArgb(): Int = currentColorSchemeSnapshot().onSurface.toArgb()

    @JvmStatic
    fun getCurrentOnPrimaryArgb(): Int = currentColorSchemeSnapshot().onPrimary.toArgb()

    @JvmStatic
    fun getCurrentOnSurfaceVariantArgb(): Int = currentColorSchemeSnapshot().onSurfaceVariant.toArgb()

    @JvmStatic
    fun getCurrentSurfaceArgb(): Int = currentColorSchemeSnapshot().surface.toArgb()

    @JvmStatic
    fun getCurrentSurfaceVariantArgb(): Int = currentColorSchemeSnapshot().surfaceVariant.toArgb()

    @JvmStatic
    fun getCurrentOutlineVariantArgb(): Int = currentColorSchemeSnapshot().outlineVariant.toArgb()

    @JvmStatic
    fun getCurrentErrorArgb(): Int = currentColorSchemeSnapshot().error.toArgb()

    /**
     * Legacy XML theme overlay matching the active preset/scheme. Dialogs
     * wrap their context with this style so theme-attr colours in inflated
     * layouts and drawables resolve to the live preset palette instead of
     * the static stock AppThemeDark/AppThemeLight values.
     */
    @JvmStatic
    fun overlayThemeRes(context: Context): Int {
        init(context.applicationContext)
        val suffix = if (_isDarkMode.value) "Dark" else "Light"
        return when (_presetIndex.value) {
            1 -> if (suffix == "Dark") R.style.DialogThemeOverlay_ClassicDark else R.style.DialogThemeOverlay_ClassicLight
            2 -> if (suffix == "Dark") R.style.DialogThemeOverlay_AmoledDark else R.style.DialogThemeOverlay_AmoledLight
            3 -> if (suffix == "Dark") R.style.DialogThemeOverlay_OceanDark else R.style.DialogThemeOverlay_OceanLight
            4 -> if (suffix == "Dark") R.style.DialogThemeOverlay_ForestDark else R.style.DialogThemeOverlay_ForestLight
            5 -> if (suffix == "Dark") R.style.DialogThemeOverlay_SunsetDark else R.style.DialogThemeOverlay_SunsetLight
            6 -> if (suffix == "Dark") R.style.DialogThemeOverlay_RoseDark else R.style.DialogThemeOverlay_RoseLight
            7 -> if (suffix == "Dark") R.style.DialogThemeOverlay_SteelDark else R.style.DialogThemeOverlay_SteelLight
            CUSTOM_PRESET_INDEX -> if (suffix == "Dark") R.style.DialogThemeOverlay_CustomDark else R.style.DialogThemeOverlay_CustomLight
            else -> if (suffix == "Dark") R.style.DialogThemeOverlay_FrostDark else R.style.DialogThemeOverlay_FrostLight
        }
    }

    private fun refreshSnapshot() {
        val index = _presetIndex.value
        val preset = if (index == CUSTOM_PRESET_INDEX) {
            themePresets.getOrElse(_customBaseIndex.value) { themePresets.first() }
        } else {
            themePresets.getOrElse(index) { themePresets.first() }
        }
        val override = if (index == CUSTOM_PRESET_INDEX) _customAccent.value else null
        snapshot = if (_isDarkMode.value) preset.toColorScheme(override) else preset.toLightColorScheme(override)
    }
}
