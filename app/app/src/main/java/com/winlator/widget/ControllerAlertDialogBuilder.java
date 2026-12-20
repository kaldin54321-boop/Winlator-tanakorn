package com.winlator.widget;

import android.app.AlertDialog;
import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.StyleRes;

import com.winlator.core.ControllerNavigation;

/**
 * AlertDialog.Builder that makes the created dialog navigable with a gamepad.
 *
 * Installed before the dialog is shown, so A/B/X/L2/R2 are remapped exactly like
 * everywhere else in the app. Drop-in replacement for
 * {@code new AlertDialog.Builder(context)}.
 */
public class ControllerAlertDialogBuilder extends AlertDialog.Builder {
    public ControllerAlertDialogBuilder(@NonNull Context context) {
        super(context);
    }

    public ControllerAlertDialogBuilder(@NonNull Context context, @StyleRes int themeResId) {
        super(context, themeResId);
    }

    @Override
    @NonNull
    public AlertDialog create() {
        AlertDialog dialog = super.create();
        ControllerNavigation.install(dialog);
        return dialog;
    }
}
