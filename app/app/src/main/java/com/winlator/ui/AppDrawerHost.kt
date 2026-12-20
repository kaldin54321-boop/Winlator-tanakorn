package com.winlator.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.winlator.MainActivity
import com.winlator.ui.theme.WinlatorTheme

/**
 * Wires the Compose navigation drawer into the Java [MainActivity].
 *
 * The activity keeps its AppCompat Toolbar + fragment container (so existing
 * fragments, options menus and input-control screens keep working unchanged),
 * while the drawer and its storage footer are fully Compose.
 */
object AppDrawerHost {
    @JvmStatic
    fun setup(view: ComposeView, activity: MainActivity) {
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.setContent {
            // App main menu: no Christmas decoration in the drawer.
            WinlatorTheme(christmasDecoration = false) {
                val selectedMenuId by MainUiState.selectedMenuId.collectAsState()
                val storage by MainUiState.storage.collectAsState()
                val drawerFocusRequest by MainUiState.drawerFocusRequest.collectAsState()
                val colors = MaterialTheme.colorScheme

                // Keep the legacy AppCompat toolbar visually in sync with the
                // Compose colour scheme (fragment options menus still use it).
                SideEffect {
                    activity.applyShellTheme(
                        colors.surface.toArgb(),
                        colors.onSurface.toArgb(),
                        colors.background.toArgb(),
                    )
                }

                AppDrawerContent(
                    selectedMenuId = selectedMenuId,
                    storage = storage,
                    onSelect = { menuId -> activity.selectDrawerMenuItem(menuId) },
                    onAbout = { activity.showAboutDialog() },
                    focusRequest = drawerFocusRequest,
                )
            }
        }
    }
}
