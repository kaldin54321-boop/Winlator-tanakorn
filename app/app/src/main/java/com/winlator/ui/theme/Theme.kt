package com.winlator.ui.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue

@Composable
fun WinlatorTheme(content: @Composable () -> Unit) {
    val colorScheme by AppThemeState.colorScheme.collectAsState(
        initial = AppThemeState.currentColorSchemeSnapshot()
    )
    MaterialTheme(
        colorScheme = colorScheme,
    ) {
        // MaterialTheme alone does not provide a content color; without this,
        // untinted Icons/Texts outside a Surface default to black (invisible
        // on dark presets). Provide onBackground app-wide.
        CompositionLocalProvider(
            LocalContentColor provides colorScheme.onBackground,
        ) {
            content()
        }
    }
}
