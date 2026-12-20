package com.winlator.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Spinner
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import com.winlator.ui.theme.WinlatorTheme

/**
 * Modern Compose dropdown hosting a hidden legacy [Spinner]. The spinner
 * stays in the hierarchy (gone) as the single data holder — every existing
 * dialog call (setAdapter, loaders, setSelection, listeners, getters) keeps
 * working untouched — while the user sees and interacts with the modern
 * Compose dropdown (accent tick on the selected row, list opened scrolled
 * to that row), exactly like the dropdowns on the main screens.
 */
class ModernSpinnerHostView(
    context: Context,
    private val spinner: Spinner,
) : FrameLayout(context) {

    private var items by mutableStateOf<List<String>>(emptyList())
    private var selectedIndex by mutableIntStateOf(0)
    private var spinnerEnabled by mutableStateOf(true)
    private val composeView = ComposeView(context)

    init {
        // INVISIBLE (not GONE) on purpose: AdapterView dispatches
        // onItemSelected from onLayout, and GONE views are never laid out —
        // with GONE the dialog's selection listener would never fire and
        // dependent UI (e.g. Vortek driver-mode sections) would never update.
        // At 0x0 the invisible spinner takes no space and shows no popup.
        spinner.visibility = View.INVISIBLE
        spinner.layoutParams = LayoutParams(0, 0)
        addView(spinner)
        addView(composeView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        if (context is ComponentActivity) {
            DialogComposeOwners.bind(composeView, context)
        }
        refreshFromSpinner()
        composeView.setContent {
            WinlatorTheme(christmasDecoration = false) {
                ModernDropdownContent()
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Tag owners now that the real window ancestors exist (PopupWindow
        // decor views are created at show time, after init-time binding).
        DialogComposeOwners.bindFromContext(composeView, context)
        // Loaders run in dialog constructors after inflation; re-read the
        // adapter/selection when the dialog actually shows.
        refreshFromSpinner()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView === this && visibility == View.VISIBLE) {
            // Hosts inside initially-gone sections (e.g. Vortek driver-mode
            // sections) re-read their spinner and re-layout when shown.
            refreshFromSpinner()
            requestLayout()
        }
    }

    private fun refreshFromSpinner() {
        val adapter = spinner.adapter
        items = if (adapter == null) emptyList() else List(adapter.count) { adapter.getItem(it).toString() }
        selectedIndex = spinner.selectedItemPosition.coerceAtLeast(0)
        spinnerEnabled = spinner.isEnabled
    }

    @Composable
    private fun ModernDropdownContent() {
        // NOTE: the spinner's own OnItemSelectedListener is deliberately
        // left untouched (dialogs install theirs in their constructors and
        // drive visibility/logic from it, e.g. Vortek driver-mode sections).
        // User picks are mirrored via setSelection() in onSelect below;
        // programmatic changes are picked up by refreshFromSpinner() on
        // attach, on visibility change, and before the menu opens.
        AppDropdownField(
            selectedText = items.getOrElse(selectedIndex) { "" },
            items = items,
            enabled = spinnerEnabled,
            modifier = Modifier.fillMaxWidth(),
            onAboutToExpand = { refreshFromSpinner() },
        ) { index ->
            spinner.setSelection(index)
            selectedIndex = index
        }
    }

    companion object {
        /**
         * Swaps [spinner] in its parent for a [ModernSpinnerHostView]
         * (width/weight/margins preserved, height wrapped so the modern
         * field is never clipped to the legacy combo height).
         * Returns false when the spinner has no parent to swap within.
         */
        @JvmStatic
        fun replaceSpinner(spinner: Spinner): Boolean {
            val parent = spinner.parent as? ViewGroup ?: return false
            val index = parent.indexOfChild(spinner)
            if (index < 0) return false
            val originalParams = spinner.layoutParams
            parent.removeViewAt(index)
            val host = ModernSpinnerHostView(spinner.context, spinner)
            host.layoutParams = wrapHeightParams(originalParams)
            parent.addView(host, index)
            return true
        }

        /** Replaces every Spinner under [root] (collect first, then swap). */
        @JvmStatic
        fun replaceSpinners(root: View) {
            val spinners = ArrayList<Spinner>()
            collectSpinners(root, spinners)
            for (spinner in spinners) replaceSpinner(spinner)
        }

        private fun collectSpinners(view: View, out: ArrayList<Spinner>) {
            if (view is Spinner) {
                out.add(view)
                return
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) collectSpinners(view.getChildAt(i), out)
            }
        }

        private fun wrapHeightParams(params: ViewGroup.LayoutParams?): ViewGroup.LayoutParams {
            val wrapped: ViewGroup.LayoutParams = when (params) {
                is LinearLayout.LayoutParams -> LinearLayout.LayoutParams(
                    params.width, LayoutParams.WRAP_CONTENT, params.weight,
                )
                is FrameLayout.LayoutParams -> FrameLayout.LayoutParams(
                    params.width, LayoutParams.WRAP_CONTENT, params.gravity,
                )
                null -> LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                else -> ViewGroup.LayoutParams(params.width, LayoutParams.WRAP_CONTENT)
            }
            if (wrapped is ViewGroup.MarginLayoutParams && params is ViewGroup.MarginLayoutParams) {
                wrapped.leftMargin = params.leftMargin
                wrapped.topMargin = params.topMargin
                wrapped.rightMargin = params.rightMargin
                wrapped.bottomMargin = params.bottomMargin
            }
            return wrapped
        }
    }
}
