package com.winlator.core;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.widget.AbsListView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.compose.ui.platform.AbstractComposeView;
import androidx.recyclerview.widget.RecyclerView;

import com.winlator.ExternalControllerBindingsActivity;
import com.winlator.ControlsEditorActivity;
import com.winlator.XServerDisplayActivity;
import com.winlator.ui.theme.AppThemeState;

import java.util.WeakHashMap;

/**
 * Makes the regular touch UI usable with a physical gamepad / handheld built-in
 * controller (Retroid Pocket, AYN Odin, ...).
 *
 * The D-pad and left stick already move Android focus natively; this fills the
 * gaps the platform leaves behind:
 *
 *  - A = select (remapped to DPAD_CENTER)
 *  - B = back (remapped to BACK)
 *  - X = long-press the focused item (context menus)
 *  - Y = screen level action (handled by MainActivity: jump to the top bar)
 *  - L2 / R2 = page up / down in long lists
 *  - Y/START/SELECT/L1/R1 = screen level actions in MainActivity
 *
 * It also draws a focus ring around the focused view, because most of our
 * custom backgrounds have no focused state (sets focus on the whole screen),
 * and can render a controller hint bar.
 *
 * Ported from Winlator Mali's ControllerNavigation so handheld users can drive
 * the whole UI without touching the screen.
 */
public final class ControllerNavigation {
    public interface Dispatcher {
        boolean dispatch(KeyEvent event);
    }

    private static final WeakHashMap<Window, Boolean> ATTACHED_WINDOWS = new WeakHashMap<>();
    private static final int PAGE_STEPS = 5;

    private ControllerNavigation() {}

    /** Off for screens that need raw gamepad buttons: binding editor, controls editor and the game itself. */
    public static boolean isEnabledFor(Context context) {
        Context current = context;
        while (current instanceof ContextWrapper) {
            if (current instanceof ExternalControllerBindingsActivity) return false;
            if (current instanceof ControlsEditorActivity) return false;
            if (current instanceof XServerDisplayActivity) return false;
            if (current instanceof Activity) return true;
            current = ((ContextWrapper)current).getBaseContext();
        }
        return true;
    }

    /**
     * Central button remapping. Call from Activity/Dialog dispatchKeyEvent with a
     * fallback that forwards to the platform implementation.
     */
    public static boolean dispatch(KeyEvent event, Window window, Dispatcher fallback) {
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_BUTTON_A: {
                KeyEvent center = remap(event, KeyEvent.KEYCODE_DPAD_CENTER, event.getAction());
                boolean handled = fallback.dispatch(center);
                if (!handled && event.getAction() == KeyEvent.ACTION_DOWN && ensureFocus(window)) {
                    handled = fallback.dispatch(center);
                }
                return true;
            }
            case KeyEvent.KEYCODE_BUTTON_B: {
                fallback.dispatch(remap(event, KeyEvent.KEYCODE_BACK, event.getAction()));
                return true;
            }
            case KeyEvent.KEYCODE_BUTTON_X: {
                if (event.getAction() == KeyEvent.ACTION_UP && window != null) {
                    View focused = window.getCurrentFocus();
                    if (focused != null) focused.performLongClick();
                }
                return true;
            }
            case KeyEvent.KEYCODE_BUTTON_Y:
                // Used by MainActivity (jump to the top bar); swallowed elsewhere so
                // it cannot fall through to BACK or the game.
                return true;
            case KeyEvent.KEYCODE_BUTTON_L2:
            case KeyEvent.KEYCODE_BUTTON_R2: {
                // Page through long lists: a burst of D-pad steps keeps focus and
                // scrolling in sync.
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    int dpad = event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_L2
                        ? KeyEvent.KEYCODE_DPAD_UP : KeyEvent.KEYCODE_DPAD_DOWN;
                    for (int i = 0; i < PAGE_STEPS; i++) {
                        fallback.dispatch(remap(event, dpad, KeyEvent.ACTION_DOWN));
                        fallback.dispatch(remap(event, dpad, KeyEvent.ACTION_UP));
                    }
                }
                return true;
            }
            default:
                return fallback.dispatch(event);
        }
    }

    /**
     * Dialog variant of {@link #dispatch} for windows whose platform callback is
     * the Dialog itself (AlertDialog, Compose Dialog).
     */
    public static boolean dispatchDialogKey(Dialog dialog, KeyEvent event) {
        if (dialog == null) return false;
        Window window = dialog.getWindow();
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_BUTTON_A: {
                if (window == null) return true;
                KeyEvent center = remap(event, KeyEvent.KEYCODE_DPAD_CENTER, event.getAction());
                boolean handled = window.superDispatchKeyEvent(center);
                if (!handled && event.getAction() == KeyEvent.ACTION_DOWN && ensureFocus(window)) {
                    handled = window.superDispatchKeyEvent(center);
                }
                return true;
            }
            case KeyEvent.KEYCODE_BUTTON_B:
                if (event.getAction() == KeyEvent.ACTION_UP) dialog.onBackPressed();
                return true;
            case KeyEvent.KEYCODE_BUTTON_X:
                if (event.getAction() == KeyEvent.ACTION_UP && window != null) {
                    View focused = window.getCurrentFocus();
                    if (focused != null) focused.performLongClick();
                }
                return true;
            case KeyEvent.KEYCODE_BUTTON_Y:
                return true;
            case KeyEvent.KEYCODE_BUTTON_L2:
            case KeyEvent.KEYCODE_BUTTON_R2:
                if (event.getAction() == KeyEvent.ACTION_DOWN && window != null) {
                    int dpad = event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_L2
                        ? KeyEvent.KEYCODE_DPAD_UP : KeyEvent.KEYCODE_DPAD_DOWN;
                    for (int i = 0; i < PAGE_STEPS; i++) {
                        window.superDispatchKeyEvent(remap(event, dpad, KeyEvent.ACTION_DOWN));
                        window.superDispatchKeyEvent(remap(event, dpad, KeyEvent.ACTION_UP));
                    }
                }
                return true;
            default:
                return false;
        }
    }

    /** Installs gamepad navigation on any Dialog window (used by ControllerAlertDialogBuilder). */
    public static void install(Dialog dialog) {
        if (dialog == null) return;
        dialog.setOnKeyListener((d, keyCode, event) -> dispatchDialogKey(dialog, event));
        // Attach the focus ring through the decor handler instead of an
        // OnShowListener so a builder-supplied OnShowListener is not replaced.
        Window window = dialog.getWindow();
        if (window != null) window.getDecorView().post(() -> attach(window));
    }

    /**
     * Draws a focus ring around whichever view has focus in this window while it
     * is not in touch mode. It lives in the window overlay rather than on the
     * focused view because custom backgrounds (and Compose hosts) do not draw a
     * focus state.
     */
    public static void attach(Window window) {
        if (window == null) return;
        View decorView = window.getDecorView();
        if (!(decorView instanceof ViewGroup)) return;
        synchronized (ATTACHED_WINDOWS) {
            if (ATTACHED_WINDOWS.containsKey(window)) return;
            ATTACHED_WINDOWS.put(window, Boolean.TRUE);
        }

        ViewGroup decor = (ViewGroup)decorView;
        FocusRing ring = new FocusRing(decor);
        ViewTreeObserver observer = decor.getViewTreeObserver();
        observer.addOnGlobalFocusChangeListener((oldFocus, newFocus) ->
            ring.setTarget(newFocus != null && !newFocus.isInTouchMode() ? newFocus : null));
        observer.addOnTouchModeChangeListener(inTouchMode ->
            ring.setTarget(inTouchMode ? null : window.getCurrentFocus()));
        // Follows the target as lists scroll and the drawer slides.
        observer.addOnPreDrawListener(() -> {
            ring.update();
            return true;
        });
    }

    /**
     * Focuses the first focusable view under root. Children are visited before
     * their parent, so toolbars and lists focus a real item instead of the
     * container. Requesting focus on a ComposeView also makes Compose run its
     * initial focus search, which places focus on the first composable target.
     */
    public static boolean focusFirstFocusable(View root) {
        if (root == null || !root.isShown() || !root.isEnabled()
            || root.getVisibility() != View.VISIBLE) return false;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)root;
            if (group.getDescendantFocusability() != ViewGroup.FOCUS_BLOCK_DESCENDANTS) {
                for (int i = 0; i < group.getChildCount(); i++) {
                    if (focusFirstFocusable(group.getChildAt(i))) return true;
                }
            }
            return group.isFocusable() && group.requestFocusFromTouch();
        }
        if (root.isFocusable()) return root.requestFocusFromTouch();
        return false;
    }

    /**
     * Ensures something can handle a synthetic DPAD_CENTER. If nothing has focus
     * focus the first focusable view; if a Compose host has view focus but no
     * composed target yet (fresh dialog), toggle View focus so Compose performs
     * its initial focus search again.
     */
    private static boolean ensureFocus(Window window) {
        if (window == null) return false;
        View decor = window.getDecorView();
        View focused = decor.findFocus();
        if (focused == null) return focusFirstFocusable(decor);
        if (isComposeHost(focused)) {
            focused.clearFocus();
            return focused.requestFocus();
        }
        return false;
    }

    private static boolean isComposeHost(View view) {
        // Called from focus/touch-mode callbacks that legitimately have no view yet.
        if (view == null) return false;
        return view instanceof AbstractComposeView || view.getParent() instanceof AbstractComposeView;
    }

    public static boolean isControllerConnected() {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice device = InputDevice.getDevice(id);
            if (device == null || device.isVirtual()) continue;
            int sources = device.getSources();
            if ((sources & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (sources & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) return true;
        }
        return false;
    }

    /** Fills the hint bar with button chips: {glyph, label, color} triples. */
    public static void buildHints(LinearLayout bar, String[][] hints) {
        Context context = bar.getContext();
        bar.removeAllViews();
        int size = (int)UnitUtils.dpToPx(22);
        for (String[] hint : hints) {
            TextView glyph = new TextView(context);
            glyph.setText(hint[0]);
            glyph.setTextColor(0xFFFFFFFF);
            glyph.setTextSize(TypedValue.COMPLEX_UNIT_SP, hint[0].length() > 1 ? 9 : 11);
            glyph.setTypeface(Typeface.DEFAULT_BOLD);
            glyph.setGravity(Gravity.CENTER);
            GradientDrawable chip = new GradientDrawable();
            chip.setColor(Color.parseColor(hint[2]));
            chip.setCornerRadius(size / 2f);
            glyph.setBackground(chip);
            glyph.setMinWidth(size);
            glyph.setPadding((int)UnitUtils.dpToPx(5), 0, (int)UnitUtils.dpToPx(5), 0);
            LinearLayout.LayoutParams glyphParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, size);
            glyphParams.setMarginStart((int)UnitUtils.dpToPx(10));
            bar.addView(glyph, glyphParams);

            TextView label = new TextView(context);
            label.setText(hint[1]);
            // Live theme tone (the bar background follows the color scheme):
            // a hardcoded near-white label was invisible on the light surface.
            label.setTextColor(AppThemeState.getCurrentOnSurfaceVariantArgb());
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            labelParams.setMarginStart((int)UnitUtils.dpToPx(5));
            bar.addView(label, labelParams);
        }
    }

    private static KeyEvent remap(KeyEvent event, int keyCode, int action) {
        return new KeyEvent(event.getDownTime(), event.getEventTime(), action, keyCode,
            event.getRepeatCount(), event.getMetaState(), event.getDeviceId(),
            event.getScanCode(), event.getFlags(), event.getSource());
    }

    private static KeyEvent remap(KeyEvent event, int keyCode) {
        return remap(event, keyCode, event.getAction());
    }

    private static final class FocusRing {
        private final ViewGroup decor;
        private final GradientDrawable drawable = new GradientDrawable();
        private final android.graphics.Rect rect = new android.graphics.Rect();
        private View target;
        private boolean shown;

        FocusRing(ViewGroup decor) {
            this.decor = decor;
            int accent = AppThemeState.getCurrentAccentArgb();
            drawable.setCornerRadius(UnitUtils.dpToPx(10));
            drawable.setStroke((int)UnitUtils.dpToPx(2.5f), accent);
            drawable.setColor((accent & 0x00FFFFFF) | 0x26000000);
        }

        void setTarget(View view) {
            // Scroll/Compose containers only get focus when they have nothing
            // focusable inside; outlining the whole list or screen looks broken.
            if (view instanceof RecyclerView || view instanceof AbsListView
                || view instanceof ScrollView || isComposeHost(view)) {
                view = null;
            }
            target = view;
            update();
        }

        void update() {
            if (target == null || !target.isAttachedToWindow() || !target.isShown()
                || !target.getGlobalVisibleRect(rect)) {
                if (shown) {
                    decor.getOverlay().remove(drawable);
                    shown = false;
                }
                return;
            }
            if (!shown) {
                decor.getOverlay().add(drawable);
                shown = true;
            }
            if (!drawable.getBounds().equals(rect)) drawable.setBounds(rect);
        }
    }
}
