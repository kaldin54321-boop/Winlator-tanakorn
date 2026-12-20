package com.winlator.ui.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.winlator.ui.ControllerDialogKeys

@Composable
fun WinlatorTheme(christmasDecoration: Boolean = true, content: @Composable () -> Unit) {
    val colorScheme by AppThemeState.colorScheme.collectAsState(
        initial = AppThemeState.currentColorSchemeSnapshot()
    )
    MaterialTheme(
        colorScheme = colorScheme,
    ) {
        // MaterialTheme alone does not provide a content color; without this,
        // untinted Icons/Texts outside a Surface default to black (invisible
        // on dark presets). Provide onBackground app-wide.
        // During the Christmas season (see ChristmasSeason) Compose screens
        // get the Frost decoration overlay. Only the outermost WinlatorTheme
        // draws it; nested themes (dialogs inside fragments) see
        // LocalChristmasOverlayPlaced and skip their own copy. Menus and
        // dialogs opt out with christmasDecoration = false so they stay
        // clean. The Box wraps the content size so dialog/surface sizing
        // is unchanged and the overlay (draw-only, no pointer input) never
        // blocks touches.
        val christmasPlaced = LocalChristmasOverlayPlaced.current
        val showChristmas = christmasDecoration && !christmasPlaced && ChristmasSeason.isActiveNow()
        CompositionLocalProvider(
            LocalContentColor provides colorScheme.onBackground,
            LocalChristmasOverlayPlaced provides true,
        ) {
            // Compose Dialog windows are separate windows and never go through
            // the Activity key dispatch, so map controller buttons there too.
            ControllerDialogKeys()
            Box {
                content()
                if (showChristmas) {
                    ChristmasDecorationOverlay(modifier = Modifier.matchParentSize())
                }
            }
        }
    }
}
