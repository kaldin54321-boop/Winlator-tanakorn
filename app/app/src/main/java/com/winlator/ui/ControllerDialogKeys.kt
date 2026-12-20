package com.winlator.ui

import android.app.Dialog
import android.view.View
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import com.winlator.core.ControllerNavigation

/**
 * Installs gamepad navigation on a Compose [androidx.compose.ui.window.Dialog]
 * window. Content hosted in a normal Activity window is handled by
 * [com.winlator.ControllerActivity]/[com.winlator.ControllerAppCompatActivity]
 * and ContentDialog handles itself, so this only does something when the
 * current composition actually lives in a Dialog window.
 */
@Composable
fun ControllerDialogKeys() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = view.findDialogWindow()
        val dialog = window?.callback as? Dialog
        if (dialog != null) {
            ControllerNavigation.install(dialog)
            ControllerNavigation.attach(window)
        }
        onDispose {
            if (dialog != null) dialog.setOnKeyListener(null)
        }
    }
}

private fun View.findDialogWindow(): Window? {
    var current: View? = this
    while (current != null) {
        val provider = current as? DialogWindowProvider
        if (provider != null) return provider.window
        current = current.parent as? View
    }
    return null
}
