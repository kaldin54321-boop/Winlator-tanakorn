package com.winlator.widget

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.winlator.R
import com.winlator.core.EnvVars
import com.winlator.ui.AppDropdownField
import com.winlator.ui.DialogComposeOwners
import com.winlator.ui.theme.WinlatorTheme

/**
 * Modern Compose environment-variable editor (Star-style rows): name label,
 * a compact value control matching the variable type (switch, single-choice
 * dropdown, multi-choice dropdown, or text/number field) and a remove
 * button. Replaces the legacy Spinner/ToggleButton/EditText rows; the
 * public API (setEnvVars/getEnvVars/containsName/add) is unchanged.
 */
class EnvVarsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    private enum class Kind { CHECKBOX, SELECT, SELECT_MULTIPLE, TEXT, NUMBER }

    private data class RowState(
        val name: String,
        val kind: Kind,
        val options: List<String> = emptyList(),
        val checked: Boolean = false,
        val selected: String = "",
        val multiSelected: Set<String> = emptySet(),
        val text: String = "",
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
            // Hosted inside dialogs too (shortcut settings): themed, undecorated.
            WinlatorTheme(christmasDecoration = false) {
                EnvVarsContent()
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        DialogComposeOwners.bindFromContext(composeView, context)
    }

    fun setEnvVars(envVars: EnvVars) {
        rows.clear()
        for (name in envVars) add(name, envVars.get(name))
    }

    fun getEnvVars(): String {
        val result = EnvVars()
        for (row in rows) {
            val value = when (row.kind) {
                Kind.CHECKBOX -> if (row.checked) row.options.getOrElse(1) { "1" } else row.options.getOrElse(0) { "0" }
                Kind.SELECT -> row.selected
                Kind.SELECT_MULTIPLE -> row.options.filter { it in row.multiSelected }.joinToString(",")
                Kind.TEXT, Kind.NUMBER -> row.text
            }.trim().replace(" ", "")
            if (value.isNotEmpty()) result.put(row.name, value)
        }
        return result.toString()
    }

    fun containsName(name: String): Boolean = rows.any { it.name == name }

    fun add(name: String, value: String) {
        val known = knownEnvVars.firstOrNull { it[0] == name }
        val type = known?.getOrElse(1) { "TEXT" } ?: "TEXT"
        val options = if (known != null && known.size > 2) known.sliceArray(2 until known.size).toList() else emptyList()
        rows.add(
            when (type) {
                "CHECKBOX" -> RowState(name, Kind.CHECKBOX, options, checked = value == "1" || value == "true")
                "SELECT" -> RowState(name, Kind.SELECT, options, selected = if (value in options) value else options.firstOrNull() ?: "")
                "SELECT_MULTIPLE" -> RowState(
                    name, Kind.SELECT_MULTIPLE, options,
                    multiSelected = value.split(",").map { it.trim() }.filter { it.isNotEmpty() && it in options }.toSet(),
                )
                "NUMBER" -> RowState(name, Kind.NUMBER, text = value)
                else -> RowState(name, Kind.TEXT, text = value)
            },
        )
    }

    @Composable
    private fun EnvVarsContent() {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (rows.isEmpty()) {
                Text(
                    text = stringResource(R.string.no_items_to_display),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                )
            }
            rows.forEachIndexed { index, row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = row.name,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(modifier = Modifier.width(118.dp)) {
                        when (row.kind) {
                            Kind.CHECKBOX -> Switch(
                                checked = row.checked,
                                onCheckedChange = { checked -> rows[index] = row.copy(checked = checked) },
                            )
                            Kind.SELECT -> AppDropdownField(
                                selectedText = row.selected,
                                items = row.options,
                                modifier = Modifier.fillMaxWidth(),
                            ) { optionIndex ->
                                rows[index] = row.copy(selected = row.options.getOrElse(optionIndex) { row.selected })
                            }
                            Kind.SELECT_MULTIPLE -> MultiSelectField(row) { updated -> rows[index] = updated }
                            Kind.TEXT, Kind.NUMBER -> OutlinedTextField(
                                value = row.text,
                                onValueChange = { rows[index] = row.copy(text = it) },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = if (row.kind == Kind.NUMBER) KeyboardType.Number else KeyboardType.Text,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    RemoveButton { rows.removeAt(index) }
                }
            }
        }
    }

    @Composable
    private fun RemoveButton(onClick: () -> Unit) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.icon_remove),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
    }

    /** Multi-choice dropdown: popup stays open while toggling (legacy semantics). */
    @Composable
    private fun MultiSelectField(row: RowState, onChange: (RowState) -> Unit) {
        var expanded by remember(row.name) { mutableStateOf(false) }
        val displayText = row.options.filter { it in row.multiSelected }.joinToString(",")
        // The clickable lives on the wrapping Box and the field itself is
        // disabled: a read-only text field consumes taps for cursor handling,
        // which previously prevented the dropdown from ever opening.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = true },
        ) {
            OutlinedTextField(
                value = displayText,
                onValueChange = {},
                readOnly = true,
                enabled = false,
                singleLine = true,
                trailingIcon = {
                    Icon(
                        Icons.Filled.ArrowDropDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                    disabledTextColor = MaterialTheme.colorScheme.onSurface,
                    disabledBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    disabledContainerColor = MaterialTheme.colorScheme.surface,
                    disabledTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                row.options.forEach { item ->
                    DropdownMenuItem(
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = item in row.multiSelected, onCheckedChange = null)
                                Spacer(Modifier.width(8.dp))
                                Text(item)
                            }
                        },
                        onClick = {
                            val updated = row.multiSelected.toMutableSet()
                            if (item in updated) {
                                updated.remove(item)
                            } else {
                                if (item.startsWith("scale=")) {
                                    updated.removeAll { it.startsWith("scale=") }
                                }
                                updated.add(item)
                            }
                            onChange(row.copy(multiSelected = updated))
                        },
                    )
                }
            }
        }
    }

    companion object {
        @JvmField
        val knownEnvVars: Array<Array<String>> = arrayOf(
            arrayOf("ZINK_DESCRIPTORS", "SELECT", "auto", "lazy", "cached", "notemplates", "db"),
            arrayOf("ZINK_DEBUG", "SELECT_MULTIPLE", "nir", "spirv", "tgsi", "validation", "sync", "compact", "noreorder", "fasttex", "gpl", "rp", "norp", "flushsync", "noshobj", "optimal_keys", "noopt", "nobgc", "mem", "fastclears", "memtrace", "memleak", "fast", "nofence", "shaders"),
            arrayOf("ZINK_CONTEXT_THREADED", "CHECKBOX", "0", "1"),
            arrayOf("WINEESYNC", "CHECKBOX", "0", "1"),
            arrayOf("WINEDLLOVERRIDES", "TEXT"),
            arrayOf("DXVK_LOG_LEVEL", "SELECT", "none", "error", "warn", "info", "debug"),
            arrayOf("GALLIUM_HUD", "TEXT"),
            arrayOf("MESA_SHADER_CACHE_DISABLE", "CHECKBOX", "false", "true"),
            arrayOf("mesa_glthread", "CHECKBOX", "false", "true"),
            arrayOf("MESA_EXTENSION_MAX_YEAR", "NUMBER"),
            arrayOf("MESA_GL_VERSION_OVERRIDE", "TEXT"),
            arrayOf("PULSE_LATENCY_MSEC", "NUMBER"),
            arrayOf("WINE_DO_NOT_CREATE_DXGI_DEVICE_MANAGER", "CHECKBOX", "0", "1"),
            arrayOf("ZINK_CONTEXT_MODE", "SELECT", "base", "auto", "threaded"),
            arrayOf("MESA_SHADER_CACHE_MAX_SIZE", "SELECT", "512MB", "1024MB", "2048MB", "4096MB"),
            arrayOf("MESA_VK_WSI_DEBUG", "SELECT", "sw"),
            arrayOf("LIBGL_ALWAYS_SOFTWARE", "CHECKBOX", "0", "1"),
            arrayOf("DRAW_USE_LLVM", "CHECKBOX", "0", "1"),
            arrayOf("vblank_mode", "CHECKBOX", "0", "1"),
            arrayOf("WINE_DISABLE_FULLSCREEN_HACK", "CHECKBOX", "0", "1"),
            arrayOf("WINE_NEW_MEDIASOURCE", "CHECKBOX", "0", "1"),
            arrayOf("IR3_SHADER_DEBUG", "SELECT_MULTIPLE", "nouboopt", "nopreamble", "noearlypreamble"),
        )
    }
}
