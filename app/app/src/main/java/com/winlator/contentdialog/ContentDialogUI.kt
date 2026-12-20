package com.winlator.contentdialog

import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.winlator.R
import com.winlator.ui.theme.AppThemeState
import com.winlator.ui.theme.WinlatorTheme

/**
 * Compose sections for [ContentDialog]: header (title/message/prompt/list)
 * and footer (bottom bar), with the subclass custom layout hosted between
 * them as a plain sibling view. Nothing is reparented at attach time.
 */
object ContentDialogUI {

    @JvmStatic
    fun bindHeader(view: ComposeView, state: ContentDialogState) {
        view.setContent {
            // Content dialogs stay undecorated (including small ones such as
            // frame generation, Quick HUD and music settings dialogs).
            WinlatorTheme(christmasDecoration = false) {
                HeaderContent(state)
            }
        }
    }

    @JvmStatic
    fun bindFooter(view: ComposeView, state: ContentDialogState) {
        view.setContent {
            WinlatorTheme(christmasDecoration = false) {
                FooterContent(state)
            }
        }
    }

    /** Rounded surface card background for the dialog root, from the live theme snapshot. */
    @JvmStatic
    fun applyCardBackground(root: View) {
        val density = root.resources.displayMetrics.density
        val drawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20.dp.value * density
            setColor(AppThemeState.currentColorSchemeSnapshot().surface.toArgb())
        }
        root.background = drawable
    }

    /** Themed divider color for the plain divider view between content and footer. */
    @JvmStatic
    fun applyDividerColor(divider: View) {
        divider.setBackgroundColor(AppThemeState.currentColorSchemeSnapshot().outlineVariant.toArgb())
    }
}

@Composable
private fun HeaderContent(state: ContentDialogState) {
    // Shell-only dialogs keep the 360dp cap; dialogs with a legacy custom
    // layout keep their intrinsic width (clamped by the window fitting).
    val modifier = if (state.hasCustomContent) Modifier else Modifier.widthIn(max = 360.dp)
    Column(modifier = modifier) {
        val title = state.title
        if (title != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state.titleIconRes != 0) {
                    Image(
                        painter = painterResource(state.titleIconRes),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.size(28.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.height(4.dp))
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))
        }

        val message = state.message
        if (message != null) {
            // Cap + scroll long messages so the dialog (and its footer)
            // always fits the screen in landscape, instead of overflowing
            // with the bottom unreachable.
            val messageMaxHeight = (LocalConfiguration.current.screenHeightDp * 0.45f).dp
            Column(
                modifier = Modifier
                    .heightIn(max = messageMaxHeight)
                    .verticalScroll(rememberScrollState()),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.messageIconRes != 0) {
                        Image(
                            painter = painterResource(state.messageIconRes),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.size(50.dp),
                        )
                        Spacer(Modifier.width(16.dp))
                    }
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        if (state.promptVisible) {
            OutlinedTextField(
                value = state.promptText,
                onValueChange = { state.promptText = it },
                label = {
                    if (state.promptHintRes != 0) {
                        Text(stringResource(state.promptHintRes))
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
        }

        if (state.listVisible) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp),
            ) {
                itemsIndexed(state.listItems) { index, item ->
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (state.listMulti) {
                                        val checked = state.listChecked.toMutableSet()
                                        if (checked.contains(index)) checked.remove(index) else checked.add(index)
                                        state.listChecked = checked
                                    }
                                    else {
                                        state.listChecked = setOf(index)
                                    }
                                    state.onListItemClick?.accept(index)
                                }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                        ) {
                            if (state.listMulti) {
                                Checkbox(
                                    checked = state.listChecked.contains(index),
                                    onCheckedChange = null,
                                )
                            }
                            else {
                                RadioButton(
                                    selected = state.listChecked.contains(index),
                                    onClick = null,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = item,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        if (index < state.listItems.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun FooterContent(state: ContentDialogState) {
    val hasBottomBar = state.bottomBarVisible &&
        (state.bottomBarText != null || state.bottomBarButtons.isNotEmpty() ||
            state.showReset || state.showCancel || state.showConfirm)
    if (!hasBottomBar) return

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End,
    ) {
        state.bottomBarText?.let { text ->
            Text(
                text = text,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(12.dp))
        }
        state.bottomBarButtons.forEach { (label, action) ->
            OutlinedButton(onClick = { action.run() }) {
                Text(label)
            }
            Spacer(Modifier.width(8.dp))
        }
        if (state.showReset) {
            OutlinedButton(onClick = { state.onReset?.run() }) {
                Text(state.resetText ?: stringResource(R.string.reset))
            }
            Spacer(Modifier.width(8.dp))
        }
        if (state.showCancel) {
            OutlinedButton(
                onClick = {
                    val listener = state.onCancelClickListener
                    if (listener != null) {
                        listener.run()
                    }
                    else {
                        state.onCancel?.run()
                        state.onDismiss?.run()
                    }
                },
            ) {
                Text(state.cancelText ?: stringResource(R.string.cancel))
            }
            Spacer(Modifier.width(8.dp))
        }
        if (state.showConfirm) {
            Button(
                onClick = {
                    val listener = state.onConfirmClickListener
                    if (listener != null) {
                        listener.run()
                    }
                    else {
                        state.onConfirm?.run()
                        state.onDismiss?.run()
                    }
                },
            ) {
                Text(state.confirmText ?: stringResource(R.string.ok))
            }
        }
    }
}
