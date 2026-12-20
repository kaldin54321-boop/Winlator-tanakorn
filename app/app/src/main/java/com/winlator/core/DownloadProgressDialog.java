package com.winlator.core;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;

import androidx.activity.ComponentActivity;
import androidx.compose.ui.platform.ComposeView;

import com.winlator.math.Mathf;
import com.winlator.ui.DialogComposeOwners;
import com.winlator.ui.DownloadProgressDialogState;
import com.winlator.ui.LoadingDialogUI;
import com.winlator.ui.theme.AppThemeState;

/**
 * Full-screen determinate download progress overlay, now rendered in Compose
 * (see LoadingDialogUI). The public API is unchanged so existing callers
 * (HttpUtils, RootFSInstaller) keep working as-is.
 */
public class DownloadProgressDialog {
    private final Activity activity;
    private final DownloadProgressDialogState state = new DownloadProgressDialogState();
    private Dialog dialog;

    public DownloadProgressDialog(Activity activity) {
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
        LoadingDialogUI.bindDownloadProgress(composeView, state);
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

    public void show() {
        show(0, null);
    }

    public void show(int textResId) {
        show(textResId, null);
    }

    public void show(Runnable onCancelCallback) {
        show(0, onCancelCallback);
    }

    public void show(int textResId, final Runnable onCancelCallback) {
        if (isShowing()) return;
        close();
        if (dialog == null) create();

        if (textResId > 0) state.setText(activity.getString(textResId));
        state.resetProgress();
        state.setCancelCallback(onCancelCallback);
        dialog.show();
    }

    public void setProgress(int progress) {
        if (dialog == null) return;
        state.setProgress(Mathf.clamp(progress, 0, 100));
    }

    /**
     * Byte-count progress: drives the bar, the transferred/total sizes and the
     * ETA estimate. A total <= 0 means the size is unknown (indeterminate bar).
     */
    public void setProgressBytes(long downloadedBytes, long totalBytes) {
        if (dialog == null) return;
        state.updateProgress(downloadedBytes, totalBytes);
    }

    public void close() {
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
