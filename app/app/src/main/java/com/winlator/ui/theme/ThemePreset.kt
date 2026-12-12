package com.winlator.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * A named colour preset. Presets control the app background, surfaces and the
 * default accent colour. The Custom slot combines a user-picked accent with the
 * background of whichever preset was active when the custom colour was chosen.
 */
data class ThemePreset(
    val name: String,
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val primary: Color,
    val onBackground: Color = Color(0xFFF2F7FB),
    val onSurface: Color = Color(0xFFE6EDF3),
    val onSurfaceVariant: Color = Color(0xFFAAB6C2),
    val onPrimary: Color = Color(0xFFFFFFFF),
    val divider: Color = Color(0xFF35414D),
    val error: Color = Color(0xFFCF6679),
) {
    fun toColorScheme(accentOverride: Color? = null): ColorScheme {
        val accent = accentOverride ?: primary
        return darkColorScheme(
            primary = accent,
            onPrimary = onPrimary,
            primaryContainer = accent.copy(alpha = 0.22f),
            onPrimaryContainer = onSurface,
            secondary = accent,
            onSecondary = onPrimary,
            secondaryContainer = accent.copy(alpha = 0.18f),
            onSecondaryContainer = onSurface,
            tertiary = accent.copy(alpha = 0.85f),
            onTertiary = onPrimary,
            background = background,
            onBackground = onBackground,
            surface = surface,
            onSurface = onSurface,
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = onSurfaceVariant,
            surfaceTint = accent,
            outline = divider,
            outlineVariant = divider.copy(alpha = 0.55f),
            error = error,
            onError = Color(0xFFFFFFFF),
        )
    }

    fun toLightColorScheme(accentOverride: Color? = null): ColorScheme {
        val accent = accentOverride ?: primary
        return lightColorScheme(
            primary = accent,
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = accent.copy(alpha = 0.18f),
            onPrimaryContainer = Color(0xFF10202B),
            secondary = accent,
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = accent.copy(alpha = 0.14f),
            onSecondaryContainer = Color(0xFF10202B),
            background = Color(0xFFF3F6FA),
            onBackground = Color(0xFF16202A),
            surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF16202A),
            surfaceVariant = Color(0xFFE8EEF5),
            onSurfaceVariant = Color(0xFF51606E),
            surfaceTint = accent,
            outline = Color(0xFFC3CDD7),
            outlineVariant = Color(0xFFD8E0E8),
            error = Color(0xFFB3261E),
            onError = Color(0xFFFFFFFF),
        )
    }
}

val themePresets: List<ThemePreset> = listOf(
    ThemePreset(
        name = "Frost",
        background = FrostBackground,
        surface = FrostSurface,
        surfaceVariant = FrostSurfaceVariant,
        primary = FrostPrimary,
        onSurface = FrostOnSurface,
        onSurfaceVariant = FrostOnSurfaceVariant,
        divider = FrostDivider,
    ),
    ThemePreset(
        name = "Classic Dark",
        background = ClassicBackground,
        surface = ClassicSurface,
        surfaceVariant = ClassicSurfaceVariant,
        primary = ClassicPrimary,
    ),
    ThemePreset(
        name = "AMOLED",
        background = Color(0xFF000000),
        surface = Color(0xFF0B0B0B),
        surfaceVariant = Color(0xFF161616),
        primary = Color(0xFFBB86FC),
        divider = Color(0xFF262626),
    ),
    ThemePreset(
        name = "Ocean",
        background = Color(0xFF08131D),
        surface = Color(0xFF102130),
        surfaceVariant = Color(0xFF183044),
        primary = Color(0xFF38BDF8),
        divider = Color(0xFF224158),
    ),
    ThemePreset(
        name = "Forest",
        background = Color(0xFF0A140D),
        surface = Color(0xFF111F15),
        surfaceVariant = Color(0xFF192D1F),
        primary = Color(0xFF4ADE80),
        divider = Color(0xFF23402B),
    ),
    ThemePreset(
        name = "Sunset",
        background = Color(0xFF170C0A),
        surface = Color(0xFF241311),
        surfaceVariant = Color(0xFF321B17),
        primary = Color(0xFFFB923C),
        divider = Color(0xFF452720),
    ),
    ThemePreset(
        name = "Rose",
        background = Color(0xFF170A11),
        surface = Color(0xFF24121C),
        surfaceVariant = Color(0xFF321A27),
        primary = Color(0xFFF472B6),
        divider = Color(0xFF432333),
    ),
    ThemePreset(
        name = "Steel",
        background = Color(0xFF0E1116),
        surface = Color(0xFF171B22),
        surfaceVariant = Color(0xFF212730),
        primary = Color(0xFF7DD3FC),
        divider = Color(0xFF2C3540),
    ),
    ThemePreset(
        name = "Custom",
        background = Color(0xFF121212),
        surface = Color(0xFF1C1C1C),
        surfaceVariant = Color(0xFF282828),
        primary = Color(0xFF55C8F5),
    ),
)

val CUSTOM_PRESET_INDEX: Int = themePresets.lastIndex

/** Handy palette shown as quick-pick accent swatches. */
val accentSwatches: List<Color> = listOf(
    Color(0xFF55C8F5),
    Color(0xFF38BDF8),
    Color(0xFF8B6BE0),
    Color(0xFFBB86FC),
    Color(0xFF4ADE80),
    Color(0xFF2DD4BF),
    Color(0xFFFACC15),
    Color(0xFFFB923C),
    Color(0xFFF87171),
    Color(0xFFF472B6),
    Color(0xFF94A3B8),
)
