package com.winlator.widget

import android.content.Context
import android.util.AttributeSet
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.winlator.R
import com.winlator.ui.AppDropdownField
import com.winlator.ui.DialogComposeOwners
import com.winlator.ui.theme.WinlatorTheme

/**
 * Modern Compose replacement for the legacy tagged selection box: a labeled
 * modern dropdown (single accent tick, opened scrolled to the selection)
 * plus the compact settings button. Public API is unchanged for the Java
 * pickers (GraphicsDriverPicker, DXWrapperPicker, shortcut sound driver).
 */
class TaggedSelectionBox @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
    defStyleRes: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr, defStyleRes) {

    fun interface OnButtonClickListener {
        fun onClick()
    }

    fun interface OnItemSelectedListener {
        fun onItemSelected(item: String)
    }

    private var itemsState by mutableStateOf<List<String>>(emptyList())
    private var selectedName by mutableStateOf("")
    private var labelText by mutableStateOf("")
    private var buttonVisibleState by mutableStateOf(true)
    private var buttonIconRes by mutableStateOf(R.drawable.icon_display_settings)
    private var onButtonClickListener: OnButtonClickListener? = null
    private var onItemSelectedListener: OnItemSelectedListener? = null
    private val composeView = ComposeView(context)

    init {
        orientation = HORIZONTAL
        gravity = android.view.Gravity.CENTER_VERTICAL
        // Full-width row (matches the container-settings picker rows, which
        // stack vertically); callers no longer rely on weight-1 width.
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        addView(composeView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        if (context is ComponentActivity) {
            DialogComposeOwners.bind(composeView, context)
        }
        composeView.setContent {
            WinlatorTheme(christmasDecoration = false) {
                TaggedSelectionContent()
            }
        }
    }

    @Composable
    private fun TaggedSelectionContent() {
        // Same layout as the container-settings pickers: bold label above,
        // dropdown, then the compact 36dp gear button (22dp glyph).
        Column(modifier = Modifier.fillMaxWidth()) {
            if (labelText.isNotEmpty()) {
                Text(
                    text = labelText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppDropdownField(
                    selectedText = selectedName,
                    items = itemsState,
                    modifier = Modifier.weight(1f),
                ) { index ->
                    val item = itemsState.getOrElse(index) { "" }
                    selectedName = item
                    onItemSelectedListener?.onItemSelected(item)
                }
                if (buttonVisibleState) {
                    Spacer(Modifier.width(4.dp))
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onButtonClickListener?.onClick() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(buttonIconRes),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        DialogComposeOwners.bindFromContext(composeView, context)
    }

    fun setButtonVisible(visible: Boolean) {
        buttonVisibleState = visible
    }

    fun setButtonIcon(iconRes: Int) {
        buttonIconRes = iconRes
    }

    fun getSelectedItem(): String = selectedName

    fun setSelectedItem(selectedItem: String) {
        selectedName = selectedItem
    }

    fun setLabel(label: String) {
        labelText = label
    }

    fun getItems(): Array<String> = itemsState.toTypedArray()

    fun setItems(vararg items: String) {
        itemsState = items.toList()
    }

    fun setOnItemSelectedListener(listener: OnItemSelectedListener?) {
        onItemSelectedListener = listener
    }

    fun getOnItemSelectedListener(): OnItemSelectedListener? = onItemSelectedListener

    fun setOnButtonClickListener(listener: OnButtonClickListener?) {
        onButtonClickListener = listener
    }

    fun getOnButtonClickListener(): OnButtonClickListener? = onButtonClickListener
}
