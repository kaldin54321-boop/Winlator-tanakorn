package com.winlator

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.winlator.ui.screens.ThemeCustomizerContent
import com.winlator.ui.theme.WinlatorTheme

/** Bridges the XML wizard page to the shared Compose theme customiser. */
object WizardThemePage {
    @JvmStatic
    fun bind(view: ComposeView) {
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.setContent {
            WinlatorTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ThemeCustomizerContent(isWizard = true)
                }
            }
        }
    }
}
