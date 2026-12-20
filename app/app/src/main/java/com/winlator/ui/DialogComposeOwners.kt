package com.winlator.ui

import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/**
 * ComposeViews hosted in plain Dialog windows have no view-tree owners
 * (only activity windows get them automatically), which crashes composition
 * with "ViewTreeLifecycleOwner not found". The window recomposer looks the
 * owners up from the window root, so tag the whole chain: the ComposeView,
 * every ancestor, the dialog content root, and the window decor view.
 */
object DialogComposeOwners {
    @JvmStatic
    fun bind(view: View, owner: ComponentActivity, window: Window? = null) {
        var current: View? = view
        while (current != null) {
            tagOwners(current, owner)
            current = current.parent as? View
        }
        window?.decorView?.let { tagOwners(it, owner) }
    }

    /**
     * Binds [view] (and its current ancestors) to the hosting activity found
     * by unwrapping [context]. Call from onAttachedToWindow: PopupWindow
     * decor views are only created when the popup shows, after any
     * init-time binding, and the window recomposer looks the owner up from
     * the decor view — binding at attach tags it in time.
     */
    @JvmStatic
    fun bindFromContext(view: View, context: Context) {
        var current: Context? = context
        while (current != null) {
            if (current is ComponentActivity) {
                bind(view, current)
                return
            }
            current = (current as? ContextWrapper)?.baseContext
        }
    }

    private fun tagOwners(view: View, owner: ComponentActivity) {
        view.setViewTreeLifecycleOwner(owner)
        view.setViewTreeViewModelStoreOwner(owner)
        view.setViewTreeSavedStateRegistryOwner(owner)
    }
}
