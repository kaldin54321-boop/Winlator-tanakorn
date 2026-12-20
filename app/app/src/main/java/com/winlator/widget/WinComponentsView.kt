package com.winlator.widget

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.winlator.R
import com.winlator.core.KeyValueSet
import com.winlator.core.StringUtils
import com.winlator.ui.AppDropdownField
import com.winlator.ui.DialogComposeOwners
import com.winlator.ui.theme.WinlatorTheme

/**
 * Modern Compose replacement for the legacy WinComponents tab: per-component
 * dropdowns (same modern spinner as the Advanced tab) grouped into DirectX /
 * General sections. Keeps the legacy "name=index,..." string contract.
 */
class WinComponentsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    private data class CompItem(val name: String, val label: String, val selectedIndex: Int)

    private val options: List<String> = context.resources.getStringArray(R.array.wincomponent_entries).toList()
    private val items = mutableStateListOf<CompItem>()
    private val composeView = ComposeView(context)

    init {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        addView(composeView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        if (context is ComponentActivity) {
            DialogComposeOwners.bind(composeView, context)
        }
        composeView.setContent {
            // Hosted inside dialogs too (shortcut settings): themed, undecorated.
            WinlatorTheme(christmasDecoration = false) {
                WinComponentsContent()
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        DialogComposeOwners.bindFromContext(composeView, context)
    }

    fun setWinComponents(wincomponents: String) {
        items.clear()
        for (entry in KeyValueSet(wincomponents)) {
            val name = entry[0]
            val label = StringUtils.getString(context, name) ?: name
            val index = entry.getOrElse(1) { "0" }.toIntOrNull() ?: 0
            items.add(CompItem(name, label, index.coerceIn(options.indices)))
        }
    }

    fun getWinComponents(): String {
        // Legacy traversal order: DirectX section first, then General.
        val ordered = items.filter { isDirectX(it.name) } + items.filter { !isDirectX(it.name) }
        return ordered.joinToString(",") { "${it.name}=${it.selectedIndex}" }
    }

    private fun isDirectX(name: String): Boolean = name.startsWith("direct") || name.startsWith("x")

    @Composable
    private fun WinComponentsContent() {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            WinComponentsSection(titleRes = R.string.directx, directX = true)
            WinComponentsSection(titleRes = R.string.general, directX = false)
        }
    }

    /**
     * Previous FieldSet design preserved (bordered section with a floating
     * label chip on the top border); only each row's old spinner is swapped
     * for the modern dropdown, label-above-field as before.
     */
    @Composable
    private fun WinComponentsSection(titleRes: Int, directX: Boolean) {
        val sectionItems = items.filter { isDirectX(it.name) == directX }
        if (sectionItems.isEmpty()) return
        Box(modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp))
                    .padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                sectionItems.forEach { item ->
                    val itemIndex = items.indexOf(item)
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = item.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(4.dp))
                        AppDropdownField(
                            selectedText = options.getOrElse(item.selectedIndex) { "" },
                            items = options,
                            modifier = Modifier.fillMaxWidth(),
                        ) { index ->
                            if (itemIndex >= 0) items[itemIndex] = item.copy(selectedIndex = index)
                        }
                    }
                }
            }
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = 8.dp, y = (-9).dp)
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 4.dp),
            )
        }
    }
}
