package com.winlator.core;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;

import androidx.activity.ComponentActivity;
import androidx.compose.ui.platform.ComposeView;

import com.winlator.ui.DialogComposeOwners;
import com.winlator.ui.LoadingDialogUI;
import com.winlator.ui.PreloaderDialogState;
import com.winlator.ui.theme.AppThemeState;

/**
 * Full-screen loading overlay, now rendered in Compose (see LoadingDialogUI).
 * The public API is unchanged so existing callers keep working as-is.
 */
public class PreloaderDialog {
    private final Activity activity;
    private final PreloaderDialogState state = new PreloaderDialogState();
    private Dialog dialog;

    public PreloaderDialog(Activity activity) {
        this.activity = activity;
    }

    private void create() {
        if (dialog != null) return;
        AppThemeState.init(activity.getApplicationContext());
        dialog = new Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(false);
        dialog.setCanceledOnTouchOutside(false);

        ComposeView composeView = new ComposeView(activity);
        LoadingDialogUI.bindPreloader(composeView, state);
        dialog.setContentView(composeView, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
            window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);

            ComponentActivity owner = findComponentActivity(activity);
            if (owner != null) DialogComposeOwners.bind(composeView, owner, window);
        }
    }

    public synchronized void show(int textResId) {
        show(activity.getString(textResId), null);
    }

    public synchronized void show(CharSequence text) {
        show(text, null);
    }

    public synchronized void show(CharSequence text, Bitmap icon) {
        if (isShowing()) return;
        close();
        if (dialog == null) create();
        state.setText(text != null ? text.toString() : "");
        state.setIcon(icon);
        dialog.show();
    }

    public void showOnUiThread(final int textResId) {
        activity.runOnUiThread(() -> show(textResId));
    }

    public void showOnUiThread(final CharSequence text) {
        activity.runOnUiThread(() -> show(text));
    }

    public void showOnUiThread(final CharSequence text, final Bitmap icon) {
        activity.runOnUiThread(() -> show(text, icon));
    }

    public synchronized void close() {
        try {
            if (dialog != null) {
                dialog.dismiss();
            }
        }
        catch (Exception e) {}
    }

    public void closeOnUiThread() {
        activity.runOnUiThread(this::close);
    }

    public boolean isShowing() {
        return dialog != null && dialog.isShowing();
    }

    private static ComponentActivity findComponentActivity(Context context) {
        Context current = context;
        while (current != null && !(current instanceof ComponentActivity)) {
            if (current instanceof ContextWrapper) current = ((ContextWrapper)current).getBaseContext();
            else return null;
        }
        return (ComponentActivity)current;
    }
}
