package com.winlator.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.widget.AppCompatSpinner;
import androidx.appcompat.widget.ListPopupWindow;
import androidx.core.content.ContextCompat;

import com.winlator.R;
import com.winlator.ui.theme.AppThemeState;

import java.lang.reflect.Field;

/**
 * Modern themed styling for legacy {@link Spinner} widgets: snapshot-coloured
 * field background (surface fill, outline border, accent focus ring), chevron
 * arrow, and a popup tuned to match the Compose dropdown menus (field-width,
 * no dividers, small elevation, menu corner radius).
 */
public final class ModernSpinner {
    private ModernSpinner() {}

    public static void style(Spinner spinner) {
        Context context = spinner.getContext();
        AppThemeState.init(context.getApplicationContext());
        float density = context.getResources().getDisplayMetrics().density;

        spinner.setBackground(createComboBackground(density));
        spinner.setPopupBackgroundDrawable(createPopupBackground(density));
        spinner.setDropDownHorizontalOffset(0);
        spinner.setDropDownVerticalOffset((int)(2 * density));
        wrapArrow(spinner, context, density);
        installSelectionTick(spinner);
        spinner.post(() -> tunePopup(spinner, density));
    }

    /**
     * Matches the internal popup window to the Compose menu look. Deferred
     * to first layout so the field width is real (applying it at inflation
     * time measured the popup from content width instead).
     */
    public static void tunePopup(Spinner spinner, float density) {
        installSelectionTick(spinner);
        if (spinner.getWidth() > 0) {
            applyPopupTuning(spinner, density);
            return;
        }
        spinner.addOnLayoutChangeListener(new android.view.View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(android.view.View v, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                if (spinner.getWidth() <= 0) return;
                spinner.removeOnLayoutChangeListener(this);
                applyPopupTuning(spinner, density);
            }
        });
    }

    private static void applyPopupTuning(Spinner spinner, float density) {
        spinner.setDropDownWidth(spinner.getWidth());
        try {
            Field field = AppCompatSpinner.class.getDeclaredField("mPopup");
            field.setAccessible(true);
            Object popup = field.get(spinner);
            if (popup instanceof ListPopupWindow) {
                ListPopupWindow lp = (ListPopupWindow) popup;
                lp.setWidth(spinner.getWidth());
                lp.setHorizontalOffset(0);
                lp.setVerticalOffset((int)(2 * density));
                lp.setListSelector(createPopupSelector(density));
            }
        }
        catch (Exception ignored) {}
    }

    /**
     * Marks the currently selected item of a single-choice spinner popup with
     * an accent tick and scrolls the opened list to that item. Ticks are
     * painted onto the popup rows after the popup shows — the adapter is
     * never replaced, because Spinner.setAdapter() resets the selection to
     * the first item (the old tab-spinner bug: touching a spinner jumped
     * the selection to the top option before anything was chosen).
     */
    public static void installSelectionTick(Spinner spinner) {
        spinner.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                // The popup opens on the click following this touch; paint
                // ticks (and scroll to the selected item) once it is showing.
                v.post(() -> applyPopupTicks(spinner));
                v.postDelayed(() -> applyPopupTicks(spinner), 80);
            }
            return false;
        });
    }

    public static void applyPopupTicks(Spinner spinner) {
        try {
            Field field = AppCompatSpinner.class.getDeclaredField("mPopup");
            field.setAccessible(true);
            Object popup = field.get(spinner);
            if (popup instanceof ListPopupWindow) {
                ListPopupWindow lp = (ListPopupWindow) popup;
                if (!lp.isShowing()) return;
                applyPopupTicksToList(lp.getListView(), spinner::getSelectedItemPosition);
            }
        }
        catch (Exception ignored) {}
    }

    /**
     * Ensures the selected item is visible in an opened dropdown list (the
     * list keeps its place at the chosen item instead of jumping to the top)
     * and paints ticks on the visible rows, re-painting while scrolling.
     */
    public static void applyPopupTicksToList(android.widget.ListView listView,
                                             java.util.function.IntSupplier selectedSupplier) {
        if (listView == null) return;
        // The framework also draws its own check indicator for the checked
        // item in single-choice popups, which showed up as a second tick
        // next to ours. Disable choice mode so only our modern-style tick
        // (accent check at the row end) is drawn.
        listView.setChoiceMode(android.widget.ListView.CHOICE_MODE_NONE);
        int selected = selectedSupplier.getAsInt();
        if (selected >= 0 && (selected < listView.getFirstVisiblePosition()
                || selected > listView.getLastVisiblePosition())) {
            listView.setSelection(selected);
        }
        listView.post(() -> {
            applyTicksToList(listView, selectedSupplier.getAsInt());
            listView.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
                @Override
                public void onScrollStateChanged(android.widget.AbsListView view, int scrollState) {}

                @Override
                public void onScroll(android.widget.AbsListView view, int firstVisibleItem,
                                     int visibleItemCount, int totalItemCount) {
                    applyTicksToList(listView, selectedSupplier.getAsInt());
                }
            });
            // Rows are (re)created and recycled on every popup layout pass;
            // repainting from layout (with positions settled) is what keeps
            // the tick on exactly the selected row instead of duplicating
            // onto neighbours when positions were still stale.
            listView.addOnLayoutChangeListener(new android.view.View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(android.view.View v, int left, int top, int right, int bottom,
                                           int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    if (!listView.isAttachedToWindow()) {
                        listView.removeOnLayoutChangeListener(this);
                        return;
                    }
                    applyTicksToList(listView, selectedSupplier.getAsInt());
                }
            });
        });
    }

    public static void applyTicksToList(android.widget.ListView listView, int selected) {
        if (listView == null) return;
        for (int i = 0; i < listView.getChildCount(); i++) {
            View child = listView.getChildAt(i);
            if (child instanceof TextView) {
                applySelectionTick((TextView)child, listView.getFirstVisiblePosition() + i == selected);
            }
        }
    }

    /** Shows/hides the accent tick on a dropdown item row (plain TextView rows). */
    public static void applySelectionTick(TextView textView, boolean selected) {
        Context context = textView.getContext();
        AppThemeState.init(context.getApplicationContext());
        float density = context.getResources().getDisplayMetrics().density;
        Drawable[] compound = textView.getCompoundDrawablesRelative();
        Drawable right = null;
        if (selected) {
            right = ContextCompat.getDrawable(context, R.drawable.icon_dropdown_check);
            if (right != null) {
                right = right.mutate();
                right.setTint(AppThemeState.getCurrentAccentArgb());
                int size = (int)(20 * density);
                right.setBounds(0, 0, size, size);
            }
        }
        textView.setCompoundDrawablesRelative(compound[0], compound[1], right, compound[2]);
        textView.setCompoundDrawablePadding(selected ? (int)(8 * density) : (int)(4 * density));
    }

    private static StateListDrawable createPopupSelector(float density) {
        int fill = AppThemeState.getCurrentSurfaceVariantArgb();
        StateListDrawable selector = new StateListDrawable();
        selector.addState(new int[]{android.R.attr.state_pressed}, roundedRect(density, 4, fill, Color.TRANSPARENT, 0));
        selector.addState(new int[]{android.R.attr.state_focused}, roundedRect(density, 4, fill, Color.TRANSPARENT, 0));
        selector.addState(new int[]{android.R.attr.state_selected}, roundedRect(density, 4, fill, Color.TRANSPARENT, 0));
        selector.addState(new int[]{android.R.attr.state_activated}, roundedRect(density, 4, fill, Color.TRANSPARENT, 0));
        GradientDrawable transparent = new GradientDrawable();
        transparent.setColor(Color.TRANSPARENT);
        selector.addState(new int[]{}, transparent);
        return selector;
    }

    private static GradientDrawable roundedRect(float density, float radiusDp, int fillColor, int strokeColor, float strokeDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setCornerRadius(radiusDp * density);
        drawable.setColor(fillColor);
        if (strokeColor != Color.TRANSPARENT && strokeDp > 0) {
            drawable.setStroke((int)(strokeDp * density), strokeColor);
        }
        return drawable;
    }

    public static StateListDrawable createComboBackground(float density) {
        int surface = AppThemeState.getCurrentSurfaceArgb();
        int surfaceVariant = AppThemeState.getCurrentSurfaceVariantArgb();
        int stroke = AppThemeState.getCurrentOutlineVariantArgb();
        int primary = AppThemeState.getCurrentAccentArgb();

        StateListDrawable selector = new StateListDrawable();
        selector.addState(new int[]{android.R.attr.state_pressed},
            roundedRect(density, 6, surfaceVariant, stroke, 1));
        selector.addState(new int[]{android.R.attr.state_focused},
            roundedRect(density, 6, surface, primary, 2));
        selector.addState(new int[]{}, roundedRect(density, 6, surface, stroke, 1));
        return selector;
    }

    private static GradientDrawable createPopupBackground(float density) {
        return roundedRect(density, 4, AppThemeState.getCurrentSurfaceArgb(),
            AppThemeState.getCurrentOutlineVariantArgb(), 1);
    }

    /** Chevron compound drawable for text-based dropdown fields (MSCB). */
    public static void applyDropdownArrow(android.widget.TextView textView, Context context, float density) {
        Drawable arrow = ContextCompat.getDrawable(context, R.drawable.icon_spinner_arrow);
        if (arrow == null) return;
        int size = (int)(18 * density);
        arrow.setBounds(0, 0, size, size);
        textView.setCompoundDrawables(null, null, arrow, null);
        textView.setCompoundDrawableTintList(ColorStateList.valueOf(AppThemeState.getCurrentOnSurfaceVariantArgb()));
    }

    private static void wrapArrow(Spinner spinner, Context context, float density) {
        if (!(spinner.getParent() instanceof ViewGroup)) return;
        ViewGroup parent = (ViewGroup) spinner.getParent();
        int index = parent.indexOfChild(spinner);
        ViewGroup.LayoutParams params = spinner.getLayoutParams();
        if (params == null || index < 0) return;
        parent.removeViewAt(index);

        FrameLayout wrapper = new FrameLayout(context);
        wrapper.setLayoutParams(params);
        spinner.setLayoutParams(new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ImageView arrow = new ImageView(context);
        arrow.setImageResource(R.drawable.icon_spinner_arrow);
        arrow.setImageTintList(ColorStateList.valueOf(AppThemeState.getCurrentOnSurfaceVariantArgb()));
        FrameLayout.LayoutParams arrowParams = new FrameLayout.LayoutParams(
            (int)(22 * density), (int)(22 * density), Gravity.END | Gravity.CENTER_VERTICAL);
        arrowParams.setMarginEnd((int)(12 * density));
        arrow.setLayoutParams(arrowParams);
        arrow.setClickable(false);
        arrow.setFocusable(false);

        wrapper.addView(spinner);
        wrapper.addView(arrow);
        parent.addView(wrapper, index);
    }
}
