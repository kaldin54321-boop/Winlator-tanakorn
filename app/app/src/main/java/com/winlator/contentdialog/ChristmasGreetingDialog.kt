package com.winlator.contentdialog

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Window
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.preference.PreferenceManager
import com.winlator.R
import com.winlator.ui.DialogComposeOwners
import com.winlator.ui.theme.AppThemeState
import com.winlator.ui.theme.ChristmasDecorationOverlay
import com.winlator.ui.theme.ChristmasSeason
import com.winlator.ui.theme.WinlatorTheme

/**
 * Once-a-day Christmas greeting shown on the first app open of each day
 * during the season (23 Dec 2026 - 1 Jan 2027, see [ChristmasSeason]).
 * Outside that window [maybeShow] never shows anything.
 */
object ChristmasGreeting {
    private const val PREF_KEY_LAST_SHOWN_DAY = "christmas_greeting_last_shown_day"

    @Volatile
    private var shownThisProcess = false

    @JvmStatic
    fun maybeShow(activity: Activity): Boolean {
        if (shownThisProcess) return false
        if (activity.isFinishing || activity.isDestroyed) return false
        if (!ChristmasSeason.isActiveNow()) return false

        val preferences = PreferenceManager.getDefaultSharedPreferences(activity)
        val today = ChristmasSeason.todayKey()
        if (preferences.getString(PREF_KEY_LAST_SHOWN_DAY, null) == today) return false

        shownThisProcess = true
        val dialog = ChristmasGreetingDialog(activity)
        val shown = try {
            dialog.show()
            true
        } catch (e: Exception) {
            // Window could not be added (activity going away); allow a retry
            // on the next resume instead of consuming today's greeting.
            shownThisProcess = false
            false
        }
        if (shown) {
            preferences.edit().putString(PREF_KEY_LAST_SHOWN_DAY, today).apply()
        }
        return shown
    }
}

/** Festive greeting dialog in the live Frost Compose theme (all presets). */
class ChristmasGreetingDialog(context: Context) : Dialog(context) {

    private var composeView: ComposeView? = null

    init {
        AppThemeState.init(context.applicationContext)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        val view = ComposeView(context)
        composeView = view
        setContentView(view)
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (context is androidx.activity.ComponentActivity) {
            DialogComposeOwners.bind(view, context, window)
        }
        view.setContent {
            // Exception: as the Christmas greeting itself, this dialog keeps
            // the full Frost decoration overlay (unlike other dialogs).
            WinlatorTheme {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    ChristmasGreetingContent(onOkClick = { dismiss() })
                }
            }
        }
    }

    override fun dismiss() {
        composeView?.disposeComposition()
        super.dismiss()
    }
}

@Composable
private fun ChristmasGreetingContent(onOkClick: () -> Unit = {}) {
    Column(
        modifier = Modifier
            .widthIn(max = 360.dp)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp),
            contentAlignment = Alignment.Center,
        ) {
            ChristmasDecorationOverlay(modifier = Modifier.fillMaxSize())
            Text(text = "🎄", fontSize = 40.sp)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.christmas_greeting_message),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
        ) {
            Button(onClick = onOkClick) {
                Text(stringResource(R.string.ok))
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}
