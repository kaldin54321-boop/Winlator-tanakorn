package com.winlator.box64

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.winlator.R
import com.winlator.core.AppUtils
import com.winlator.core.EnvVars
import com.winlator.ui.AppDropdownField
import com.winlator.ui.DialogComposeOwners
import com.winlator.ui.theme.WinlatorTheme

/**
 * Modern Compose replacement for the per-variable Spinner/ToggleButton rows
 * in the Box64 preset editor: name (+ help) on the left, a compact switch
 * or single-choice modern dropdown on the right. Same data contract as the
 * legacy rows (toggle stores "1"/"0").
 */
class Box64PresetEnvVarsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    data class Item(
        val name: String,
        val values: List<String>,
        val value: String,
        val toggle: Boolean,
        val readonly: Boolean,
        val helpText: String?,
    )

    private data class RowState(
        val item: Item,
        val checked: Boolean,
        val selected: String,
    )

    private val rows = mutableStateListOf<RowState>()
    private val composeView = ComposeView(context)

    init {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        addView(composeView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        if (context is ComponentActivity) {
            DialogComposeOwners.bind(composeView, context)
        }
        composeView.setContent {
            WinlatorTheme(christmasDecoration = false) {
                Box64EnvVarsContent()
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        DialogComposeOwners.bindFromContext(composeView, context)
    }

    fun setItems(items: List<Item>) {
        rows.clear()
        for (item in items) {
            rows.add(
                RowState(
                    item = item,
                    checked = item.value == "1",
                    selected = if (item.value in item.values) item.value else item.values.firstOrNull() ?: "",
                ),
            )
        }
    }

    fun getEnvVars(): EnvVars {
        val envVars = EnvVars()
        for (row in rows) {
            val value = if (row.item.toggle) {
                if (row.checked) "1" else "0"
            } else {
                row.selected
            }
            envVars.put(row.item.name, value)
        }
        return envVars
    }

    @Composable
    private fun Box64EnvVarsContent() {
        val context = LocalContext.current
        val anchorView = LocalView.current
        Column(modifier = Modifier.fillMaxWidth()) {
            rows.forEachIndexed { index, row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = row.item.name,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (row.item.helpText != null) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { AppUtils.showHelpBox(context, anchorView, row.item.helpText) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.icon_help),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    Box(modifier = Modifier.width(118.dp)) {
                        if (row.item.toggle) {
                            Switch(
                                checked = row.checked,
                                enabled = !row.item.readonly,
                                onCheckedChange = { checked -> rows[index] = row.copy(checked = checked) },
                            )
                        } else {
                            AppDropdownField(
                                selectedText = row.selected,
                                items = row.item.values,
                                enabled = !row.item.readonly,
                                modifier = Modifier.fillMaxWidth(),
                            ) { optionIndex ->
                                rows[index] = row.copy(
                                    selected = row.item.values.getOrElse(optionIndex) { row.selected },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
