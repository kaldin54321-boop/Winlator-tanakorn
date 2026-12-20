package com.winlator.contentdialog

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Window
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.Composable
import androidx.preference.PreferenceManager
import com.winlator.R
import com.winlator.XServerDisplayActivity
import com.winlator.core.AppUtils
import com.winlator.ui.theme.AppThemeState
import com.winlator.ui.theme.WinlatorTheme
import com.winlator.winhandler.TaskManagerDialog

/**
 * In-game XServer menu rebuilt in Compose.
 *
 * SAFETY: this dialog is pure dispatch UI created by
 * `XServerDisplayActivity.showXServerMenuDialog()`. Every tile performs the
 * exact same call as the legacy implementation (keyboard, input-controls
 * dialog, screen effects, fullscreen/orientation toggles, task manager,
 * magnifier, PiP, touchpad help, exit, Wine apps, soft stretch, music, logs).
 * `XServerDisplayActivity`, `XServerView`, `InputControlsView` and all
 * Wine/XInput/DInput code paths are untouched.
 */
class XServerMenuDialog(
    private val activity: XServerDisplayActivity,
) : Dialog(activity) {

    private var composeView: ComposeView? = null

    init {
        // The activity may be the process entry point (home-screen shortcut);
        // init is idempotent and also done by MainActivity in the normal flow.
        AppThemeState.init(activity.applicationContext)

        // Logs tile mirrors the classic behavior: visible only when Wine
        // debug (or Box64 logs) is enabled, hidden otherwise.
        val enableLogs = try {
            val prefs = PreferenceManager.getDefaultSharedPreferences(activity)
            prefs.getBoolean("enable_wine_debug", false) || prefs.getInt("box64_logs", 0) >= 1
        }
        catch (e: Exception) {
            false
        }

        requestWindowFeature(Window.FEATURE_NO_TITLE)
        val view = ComposeView(activity)
        composeView = view
        setContentView(view)
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        // Force a wide window (up to 720dp / 94% of the display): with a
        // wrap-content window the Compose content otherwise sizes to a
        // narrow intrinsic width and the 4-column tiles stay too small for
        // long labels.
        window?.let { w ->
            val dm = activity.resources.displayMetrics
            val targetWidth = minOf((720 * dm.density).toInt(), (dm.widthPixels * 0.94f).toInt())
            val attrs = w.attributes
            attrs.width = targetWidth
            @Suppress("DEPRECATION")
            w.attributes = attrs
        }
        com.winlator.ui.DialogComposeOwners.bind(view, activity, window)
        view.setContent {
            // XServer main menu: no Christmas decoration.
            WinlatorTheme(christmasDecoration = false) {
                val maxDialogHeight = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.88f).dp
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    Column {
                        Column(
                            modifier = Modifier
                                .widthIn(max = 720.dp)
                                .heightIn(max = maxDialogHeight - 64.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            XServerMenuGrid(enableLogs = enableLogs) { action ->
                                dismiss()
                                handleAction(action)
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 720.dp)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            androidx.compose.material3.Button(onClick = { dismiss() }) {
                                Text(stringResource(R.string.ok))
                            }
                        }
                    }
                }
            }
        }
    }

    override fun dismiss() {
        composeView?.disposeComposition()
        super.dismiss()
    }

    private fun handleAction(action: XServerMenuAction) {
        when (action) {
            XServerMenuAction.Keyboard -> AppUtils.showKeyboard(activity)
            XServerMenuAction.InputControls -> activity.showInputControlsDialog()
            XServerMenuAction.ScreenEffect -> ScreenEffectDialog(activity).show()
            XServerMenuAction.ToggleFullscreen -> {
                activity.xServerView?.renderer?.toggleFullscreen()
            }
            XServerMenuAction.ToggleOrientation -> activity.toggleOrientation()
            XServerMenuAction.TaskManager -> TaskManagerDialog(activity).show()
            XServerMenuAction.Magnifier -> activity.showMagnifier()
            XServerMenuAction.PipMode -> activity.enterPipMode()
            XServerMenuAction.TouchpadHelp -> activity.showTouchpadHelp()
            XServerMenuAction.Exit -> activity.exit()
            XServerMenuAction.WineApps -> WineAppsDialog(activity).show()
            XServerMenuAction.SoftStretch -> {
                val view = activity.xServerView
                if (view != null) {
                    val renderer = view.renderer
                    renderer.toggleSoftStretch()
                    AppUtils.showToast(
                        activity,
                        activity.getString(R.string.soft_stretch) + ": " +
                            if (renderer.isSoftStretch()) activity.getString(R.string.enable)
                            else activity.getString(R.string.disable),
                    )
                }
            }
            XServerMenuAction.Music -> activity.toggleMusicPlayer(false)
            XServerMenuAction.Logs -> {
                try {
                    activity.debugDialog?.show()
                }
                catch (e: Exception) {
                }
            }
        }
    }
}

private enum class XServerMenuAction {
    Keyboard, InputControls, ScreenEffect, ToggleFullscreen, ToggleOrientation,
    TaskManager, Magnifier, PipMode, TouchpadHelp, Exit,
    WineApps, SoftStretch, Music, Logs,
}

private data class MenuEntry(val action: XServerMenuAction, val iconRes: Int, val labelRes: Int)

@Composable
private fun XServerMenuGrid(enableLogs: Boolean, onAction: (XServerMenuAction) -> Unit) {
    val entries = mutableListOf(
        MenuEntry(XServerMenuAction.Keyboard, R.drawable.icon_keyboard, R.string.keyboard),
        MenuEntry(XServerMenuAction.InputControls, R.drawable.icon_input_controls, R.string.input_controls),
        MenuEntry(XServerMenuAction.ScreenEffect, R.drawable.icon_screen_effect, R.string.screen_effect),
        MenuEntry(XServerMenuAction.ToggleFullscreen, R.drawable.icon_fullscreen, R.string.toggle_fullscreen),
        MenuEntry(XServerMenuAction.ToggleOrientation, R.drawable.icon_reset, R.string.toggle_orientation),
        MenuEntry(XServerMenuAction.TaskManager, R.drawable.icon_task_manager, R.string.task_manager),
        MenuEntry(XServerMenuAction.Magnifier, R.drawable.icon_magnifier, R.string.magnifier),
        MenuEntry(XServerMenuAction.PipMode, R.drawable.icon_pip_mode, R.string.pip_mode),
        MenuEntry(XServerMenuAction.TouchpadHelp, R.drawable.icon_help, R.string.touchpad_help),
        MenuEntry(XServerMenuAction.Exit, R.drawable.icon_exit, R.string.exit),
        MenuEntry(XServerMenuAction.WineApps, R.drawable.icon_wine, R.string.wine_apps),
        MenuEntry(XServerMenuAction.SoftStretch, R.drawable.icon_display_settings, R.string.soft_stretch),
        MenuEntry(XServerMenuAction.Music, R.drawable.icon_music, R.string.music),
    )
    if (enableLogs) {
        entries.add(MenuEntry(XServerMenuAction.Logs, R.drawable.icon_debug, R.string.logs))
    }

    // 4 columns in a wide dialog: tiles stay ~160dp wide, so long labels
    // (especially Thai, which has no spaces between words) fit on one line
    // or break only at proper word boundaries, never mid-word.
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        entries.chunked(4).forEach { rowEntries ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowEntries.forEach { entry ->
                    MenuTile(Modifier.weight(1f), entry) { onAction(entry.action) }
                }
                repeat(4 - rowEntries.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun MenuTile(modifier: Modifier, entry: MenuEntry, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val iconTint = if (entry.action == XServerMenuAction.Exit) colors.error else colors.primary
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.6f)),
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(iconTint.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(entry.iconRes),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(iconTint),
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(entry.labelRes),
                style = MaterialTheme.typography.labelMedium.copy(lineHeight = 16.sp),
                color = colors.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
