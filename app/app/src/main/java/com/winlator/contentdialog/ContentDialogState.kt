package com.winlator.contentdialog

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.function.Consumer

/**
 * Per-instance Compose state for [ContentDialog].
 *
 * All shell views of the legacy `content_dialog.xml` (title bar, message,
 * prompt, list, custom-content frame and bottom bar) are represented here
 * instead. Java setters on ContentDialog write through to this holder and
 * the Compose UI in ContentDialogUI reads it.
 */
class ContentDialogState {
    var title: String? by mutableStateOf(null)
    var titleIconRes: Int by mutableStateOf(0)
    var message: String? by mutableStateOf(null)
    var messageIconRes: Int by mutableStateOf(0)

    var promptVisible: Boolean by mutableStateOf(false)
    var promptText: String by mutableStateOf("")
    var promptHintRes: Int by mutableStateOf(0)

    var listVisible: Boolean by mutableStateOf(false)
    var listItems: List<String> by mutableStateOf(emptyList())
    var listMulti: Boolean by mutableStateOf(false)
    var listChecked: Set<Int> by mutableStateOf(emptySet())

    var bottomBarText: String? by mutableStateOf(null)
    var bottomBarVisible: Boolean by mutableStateOf(true)
    var showConfirm: Boolean by mutableStateOf(true)
    var showCancel: Boolean by mutableStateOf(true)
    var showReset: Boolean by mutableStateOf(false)
    var cancelText: String? by mutableStateOf(null)
    var confirmText: String? by mutableStateOf(null)
    var resetText: String? by mutableStateOf(null)

    /** Extra footer buttons added through addBottomBarButton (label, action). */
    var bottomBarButtons: List<Pair<String, Runnable>> by mutableStateOf(emptyList())

    /** True when the custom-content slot (customFrame) should be composed. */
    var hasCustomContent: Boolean by mutableStateOf(false)

    // Callbacks mirrored from the Java fields by the ContentDialog setters.
    // Plain vars: button click handlers read the current value at click time.
    var onConfirm: Runnable? = null
    var onCancel: Runnable? = null
    var onReset: Runnable? = null

    /** Custom confirm click: when set, invoked alone with no auto-dismiss. */
    var onConfirmClickListener: Runnable? = null

    /** Custom cancel click: when set, invoked alone with no auto-dismiss. */
    var onCancelClickListener: Runnable? = null

    var onListItemClick: Consumer<Int>? = null

    /** Invoked by the default confirm/cancel paths instead of dismiss(). */
    var onDismiss: Runnable? = null
}
