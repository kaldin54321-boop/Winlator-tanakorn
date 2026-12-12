package com.winlator.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.widget.Button;

import com.winlator.ui.theme.AppThemeState;

/**
 * Modern Material-style appearance for legacy {@link Button} widgets,
 * generated from the live theme snapshot (filled primary or tonal surface,
 * 12dp corners, ripple) to match the Compose buttons used in Settings
 * and other rebuilt screens.
 */
public final class ModernLegacyButtons {
    private ModernLegacyButtons() {}

    public static void style(Button button) {
        style(button, true, false);
    }

    public static void style(Button button, boolean filledPrimary) {
        style(button, filledPrimary, false);
    }

    /**
     * Stateful switch track generated from the live snapshot: accent track
     * with a white thumb on the right when checked, surface-variant track
     * with a variant thumb on the left when unchecked. (Tinting the stock
     * toggle PNGs instead flattened both states to the same colour.)
     */
    public static Drawable createToggleBackground(float density, int widthDp, int heightDp) {
        int accent = AppThemeState.getCurrentAccentArgb();
        int trackOff = AppThemeState.getCurrentSurfaceVariantArgb();
        int thumbOn = AppThemeState.getCurrentOnPrimaryArgb();
        int thumbOff = AppThemeState.getCurrentOnSurfaceVariantArgb();

        int widthPx = (int)(widthDp * density);
        int heightPx = (int)(heightDp * density);
        int thumbSize = heightPx - (int)(6 * density);
        int insetVertical = (heightPx - thumbSize) / 2;
        int insetSide = (int)(4 * density);

        GradientDrawable checkedTrack = pill(density, widthPx, heightPx, accent);
        GradientDrawable checkedThumb = thumb(thumbSize, thumbOn);
        InsetDrawable checkedThumbInset = new InsetDrawable(checkedThumb,
            widthPx - thumbSize - insetSide, insetVertical, insetSide, insetVertical);
        LayerDrawable checked = new LayerDrawable(new Drawable[]{checkedTrack, checkedThumbInset});

        GradientDrawable uncheckedTrack = pill(density, widthPx, heightPx, trackOff);
        GradientDrawable uncheckedThumb = thumb(thumbSize, thumbOff);
        InsetDrawable uncheckedThumbInset = new InsetDrawable(uncheckedThumb,
            insetSide, insetVertical, widthPx - thumbSize - insetSide, insetVertical);
        LayerDrawable unchecked = new LayerDrawable(new Drawable[]{uncheckedTrack, uncheckedThumbInset});

        StateListDrawable selector = new StateListDrawable();
        selector.addState(new int[]{android.R.attr.state_checked}, checked);
        selector.addState(new int[]{}, unchecked);
        return selector;
    }

    private static GradientDrawable pill(float density, int widthPx, int heightPx, int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setCornerRadius(heightPx / 2f);
        drawable.setColor(color);
        drawable.setSize(widthPx, heightPx);
        return drawable;
    }

    private static GradientDrawable thumb(int sizePx, int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.OVAL);
        drawable.setColor(color);
        drawable.setSize(sizePx, sizePx);
        return drawable;
    }

    public static void style(Button button, boolean filledPrimary, boolean danger) {
        Context context = button.getContext();
        AppThemeState.init(context.getApplicationContext());
        float density = context.getResources().getDisplayMetrics().density;

        int fillColor = filledPrimary
            ? AppThemeState.getCurrentAccentArgb()
            : AppThemeState.getCurrentSurfaceVariantArgb();
        int textColor = filledPrimary
            ? AppThemeState.getCurrentOnPrimaryArgb()
            : danger ? AppThemeState.getCurrentErrorArgb() : AppThemeState.getCurrentOnSurfaceArgb();

        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.RECTANGLE);
        background.setCornerRadius(12 * density);
        background.setColor(fillColor);

        RippleDrawable ripple = new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), background, null);
        button.setBackground(ripple);
        button.setTextColor(textColor);
        button.setAllCaps(false);
        button.setMinHeight((int)(48 * density));
        button.setPadding((int)(16 * density), (int)(8 * density), (int)(16 * density), (int)(8 * density));
        button.setTextSize(14f);
        button.setStateListAnimator(null);
        button.setElevation(0f);
    }
}
