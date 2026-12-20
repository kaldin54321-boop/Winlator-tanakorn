package com.winlator.widget;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.media.AudioManager;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.util.AttributeSet;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.PathParser;

import com.winlator.R;
import com.winlator.ui.theme.AppThemeState;
import com.winlator.xserver.XKeycode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

/**
 * Real Windows-style taskbar + Start menu overlay for desktop (shell)
 * sessions, styled after the container's configured Windows version
 * (Classic 2000, XP, Vista/7 Aero, Win8, Win10, Win11).
 *
 * <p>Both the taskbar and the Start menu panel are rendered offscreen into
 * bitmaps that GLRenderer composites into the guest framebuffer, so the real
 * guest cursor moves over them and clicks are routed by guest pointer
 * position. This overlay is purely visual/input-skinning: it does not touch
 * the WinHandler GamepadState / XInput / DInput pipeline.</p>
 */
public class WindowsTaskbarView extends FrameLayout {

    public enum Style { CLASSIC, XP, AERO, WIN8, WIN10, WIN11 }

    /** A Start-menu entry: either a runnable application/shortcut or a folder. */
    public static class Entry {
        public final String label;
        /** Full exec command (DOS target path + optional arguments). */
        public final String execCommand;
        /** Executable/URL target, kept separate so paths with spaces work. */
        public final String executable;
        public final String arguments;
        /** Optional secondary line (e.g. the full path of an indexed .exe). */
        public final String subtitle;
        /** Null for applications, a (possibly empty) list for folders. */
        public final List<Entry> children;
        /** Optional explicit icon location from a .lnk/.url (DOS or Unix path). */
        public final String iconPath;
        public final int iconIndex;
        /** Resolved real application icon; null means draw the letter tile fallback. */
        public volatile Bitmap icon;
        public volatile boolean iconRequested;

        public Entry(String label, String execCommand) {
            this(label, execCommand, null, "", null, null, null, -1);
        }

        private Entry(String label, String execCommand, String executable, String arguments,
                      String subtitle, List<Entry> children, String iconPath, int iconIndex) {
            this.label = label != null ? label : "";
            this.execCommand = execCommand != null ? execCommand : "";
            this.executable = executable;
            this.arguments = arguments != null ? arguments : "";
            this.subtitle = subtitle;
            this.children = children;
            this.iconPath = iconPath;
            this.iconIndex = iconIndex;
        }

        public boolean isFolder() {
            return children != null;
        }

        public static Entry folder(String label, List<Entry> children) {
            return new Entry(label, "", null, "", null,
                children != null ? children : new ArrayList<>(), null, -1);
        }

        public static Entry app(String label, String executable, String arguments, String subtitle) {
            return app(label, executable, arguments, subtitle, null, -1);
        }

        public static Entry app(String label, String executable, String arguments, String subtitle,
                                String iconPath, int iconIndex) {
            String exe = executable != null ? executable : "";
            String args = arguments != null ? arguments.trim() : "";
            String command = exe + (!args.isEmpty() ? " " + args : "");
            String icon = iconPath != null ? iconPath.trim() : null;
            if (icon != null && icon.isEmpty()) icon = null;
            return new Entry(label, command, exe, args, subtitle, null, icon, iconIndex);
        }
    }

    public interface OnEntryClickListener {
        void onEntryClick(Entry entry);
    }

    // Matches the guest (Wine explorer) taskbar proportions instead of a
    // tall Android-style bar.
    private static final float BAR_HEIGHT_DP = 28f;

    private static final int NETWORK_NONE = 0;
    private static final int NETWORK_WIFI = 1;
    private static final int NETWORK_CELLULAR = 2;
    private static final int NETWORK_ETHERNET = 3;

    public static final int PANEL_CLICK_OUTSIDE = -1;
    public static final int PANEL_CLICK_CONSUMED = 0;

    /** Captured Start panel bitmap with its placement in viewport surface pixels. */
    public static final class PanelCapture {
        public final Bitmap bitmap;
        public final int x;
        public final int y;
        public final int width;
        public final int height;

        PanelCapture(Bitmap bitmap, int x, int y, int width, int height) {
            this.bitmap = bitmap;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
        }
    }

    private Style style = Style.WIN10;
    private String versionKey = "win10";
    private final List<Entry> entries = new ArrayList<>();
    private final Deque<Entry> folderStack = new ArrayDeque<>();
    private boolean win11AllApps = false;
    private OnEntryClickListener entryClickListener;
    private Runnable barInvalidatedListener;
    private Runnable panelInvalidatedListener;
    private Runnable restoreFocusListener;
    private Runnable shutDownListener;
    private boolean searchShift = false;
    // Neither the bar nor the Start panel is a child view: GLRenderer draws
    // both into the guest framebuffer so the guest cursor renders over them.
    private BarView barView;
    private WindowsStartMenuRenderer panelRenderer;
    private boolean panelVisible;
    private final RectF capturedStartBounds = new RectF();
    private final RectF capturedSearchBounds = new RectF();
    private int capturedBarWidthPx;
    private int capturedBarHeightPx;
    // Container-resolution modifier, independent of the device's screen
    // aspect/resolution. The bar/menu are sized in physical Android dp and
    // then multiplied by this factor: higher container resolutions make the
    // bar/UI smaller and lower resolutions make it larger, while every device
    // keeps the same physical scale for the same container resolution.
    private float uiScale = 1f;
    // The Start menu panel is capped at its normal physical UI size so it
    // doesn't grow/clip at low container resolutions (it may shrink on
    // higher resolutions together with the bar).
    private float panelUiScale = 1f;

    /** One running desktop-session window, as drawn as a taskbar button. */
    public static class TaskButtonInfo {
        public final String title;
        public final boolean active;
        public final boolean minimized;
        /** Application icon (or thumbnail fallback), or null (letter tile is drawn instead). */
        public final Bitmap icon;

        public TaskButtonInfo(String title, boolean active, boolean minimized, Bitmap icon) {
            this.title = title;
            this.active = active;
            this.minimized = minimized;
            this.icon = icon;
        }
    }

    private final List<TaskButtonInfo> taskButtons = new ArrayList<>();
    private final List<RectF> capturedTaskBounds = new ArrayList<>();

    private int taskButtonScroll;
    private int capturedTaskButtonStart;
    private int capturedVisibleTaskCount;
    private final RectF capturedOverflowBounds = new RectF();

    public void setTaskButtons(List<TaskButtonInfo> tasks) {
        taskButtons.clear();
        if (tasks != null) taskButtons.addAll(tasks);
        if (taskButtonScroll >= taskButtons.size()) taskButtonScroll = 0;
        notifyBarInvalidated();
    }

    /** Overflow («) button rect, or empty when every task button fits. */
    public RectF getCapturedOverflowBounds() {
        return new RectF(capturedOverflowBounds);
    }

    /** Index into the full task list of the first drawn button. */
    public int getCapturedTaskButtonStartIndex() {
        return capturedTaskButtonStart;
    }

    /** Cycles the hidden task buttons into view (overflow chevron click). */
    public void cycleTaskButtons() {
        int visible = Math.max(1, capturedVisibleTaskCount);
        int maxStart = Math.max(0, taskButtons.size() - visible);
        taskButtonScroll += visible;
        if (taskButtonScroll > maxStart) taskButtonScroll = 0;
        notifyBarInvalidated();
    }

    /** Task-button rects in surface pixels, aligned with the last set list order. */
    public List<RectF> getCapturedTaskBounds() {
        return new ArrayList<>(capturedTaskBounds);
    }

    // Searchable .exe entries (whole-prefix scan, supplied by the activity);
    // only matched while a search query is typed, never listed by default.
    private final List<Entry> exeEntries = new ArrayList<>();
    private String searchQuery = "";
    private EditText searchInput;
    private boolean searchFocused = false;
    private boolean syncingSearchText = false;

    // ---- system tray state -------------------------------------------------
    private String timezoneId = "";
    private TimeZone timeZone = TimeZone.getDefault();
    private java.text.DateFormat cachedTimeFormat;
    private java.text.DateFormat cachedDateFormat;
    private int batteryPercent = -1;
    private boolean batteryCharging = false;
    private int volumePercent = 0;
    private boolean volumeMuted = false;
    private int networkType = NETWORK_NONE;
    private int wifiSignalLevel = 0;
    private final Paint measurePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Context appContext;
    private boolean batteryReceiverRegistered;
    private boolean networkCallbackRegistered;
    private ConnectivityManager.NetworkCallback networkCallback;

    private final Runnable clockTick = new Runnable() {
        @Override
        public void run() {
            notifyBarInvalidated();
            scheduleNextClockTick();
        }
    };

    private final Runnable trayPoll = new Runnable() {
        @Override
        public void run() {
            refreshTrayState();
            if (isAttachedToWindow()) handler.postDelayed(this, 3000);
        }
    };

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            handleBatteryIntent(intent);
        }
    };

    private void scheduleNextClockTick() {
        long now = System.currentTimeMillis();
        long delay = 60000L - (now % 60000L) + 100L;
        if (delay < 250L) delay = 250L;
        handler.removeCallbacks(clockTick);
        handler.postDelayed(clockTick, delay);
    }

    private void handleBatteryIntent(Intent intent) {
        if (intent == null) return;
        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        int percent = (level >= 0 && scale > 0) ? Math.round(level * 100f / scale) : -1;
        if (percent < 0) {
            try {
                BatteryManager bm = (BatteryManager)getContext().getSystemService(Context.BATTERY_SERVICE);
                if (bm != null) {
                    int cap = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                    if (cap >= 0 && cap <= 100) percent = cap;
                }
            }
            catch (Exception ignored) {}
        }
        int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
        int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
            || (plugged != 0 && status == BatteryManager.BATTERY_STATUS_FULL);
        updateBatteryState(percent, charging);
    }

    private void updateBatteryState(int percent, boolean charging) {
        percent = percent < 0 ? -1 : Math.max(0, Math.min(100, percent));
        if (percent == batteryPercent && charging == batteryCharging) return;
        batteryPercent = percent;
        batteryCharging = charging;
        notifyBarInvalidated();
    }

    private void updateVolumeState(int percent, boolean muted) {
        percent = Math.max(0, Math.min(100, percent));
        if (percent == volumePercent && muted == volumeMuted) return;
        volumePercent = percent;
        volumeMuted = muted;
        notifyBarInvalidated();
    }

    private void updateNetworkState(int type, int signalLevel) {
        signalLevel = Math.max(0, Math.min(4, signalLevel));
        if (type == networkType && (type != NETWORK_WIFI || signalLevel == wifiSignalLevel)) return;
        networkType = type;
        wifiSignalLevel = signalLevel;
        notifyBarInvalidated();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        appContext = getContext().getApplicationContext();
        registerSystemMonitors();
        refreshTrayState();
        scheduleNextClockTick();
        handler.removeCallbacks(trayPoll);
        handler.postDelayed(trayPoll, 2000);
        notifyBarInvalidated();
    }

    @Override
    protected void onDetachedFromWindow() {
        handler.removeCallbacks(clockTick);
        handler.removeCallbacks(trayPoll);
        unregisterSystemMonitors();
        super.onDetachedFromWindow();
    }

    private void registerSystemMonitors() {
        if (appContext == null) return;
        if (!batteryReceiverRegistered) {
            try {
                IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
                Intent sticky = appContext.registerReceiver(batteryReceiver, filter);
                batteryReceiverRegistered = true;
                if (sticky != null) handleBatteryIntent(sticky);
            }
            catch (Exception ignored) {}
        }
        if (!networkCallbackRegistered) {
            try {
                ConnectivityManager cm = (ConnectivityManager)
                    appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm != null) {
                    networkCallback = new ConnectivityManager.NetworkCallback() {
                        @Override
                        public void onAvailable(Network network) {
                            handler.post(() -> refreshNetworkState());
                        }

                        @Override
                        public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                            handler.post(() -> refreshNetworkState());
                        }

                        @Override
                        public void onLost(Network network) {
                            handler.post(() -> refreshNetworkState());
                        }
                    };
                    cm.registerDefaultNetworkCallback(networkCallback);
                    networkCallbackRegistered = true;
                }
            }
            catch (Exception ignored) {}
        }
    }

    private void unregisterSystemMonitors() {
        if (appContext != null) {
            if (batteryReceiverRegistered) {
                try { appContext.unregisterReceiver(batteryReceiver); } catch (Exception ignored) {}
                batteryReceiverRegistered = false;
            }
            if (networkCallbackRegistered && networkCallback != null) {
                try {
                    ConnectivityManager cm = (ConnectivityManager)
                        appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
                    if (cm != null) cm.unregisterNetworkCallback(networkCallback);
                }
                catch (Exception ignored) {}
                networkCallbackRegistered = false;
                networkCallback = null;
            }
        }
    }

    private void refreshTrayState() {
        Context context = getContext();
        if (context == null) return;
        // Battery (fallback if sticky broadcast was missed).
        if (batteryPercent < 0) {
            try {
                BatteryManager bm = (BatteryManager)context.getSystemService(Context.BATTERY_SERVICE);
                if (bm != null) {
                    int cap = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                    if (cap >= 0 && cap <= 100) {
                        Intent sticky = context.registerReceiver(null,
                            new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                        if (sticky != null) handleBatteryIntent(sticky);
                        else updateBatteryState(cap, false);
                    }
                }
            }
            catch (Exception ignored) {}
        }
        // Volume (media stream).
        try {
            AudioManager am = (AudioManager)context.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                int current = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                boolean muted = am.isStreamMute(AudioManager.STREAM_MUSIC) || current == 0;
                int percent = max > 0 ? Math.round(current * 100f / max) : 0;
                updateVolumeState(percent, muted);
            }
        }
        catch (Exception ignored) {}
        refreshNetworkState();
    }

    private void refreshNetworkState() {
        Context context = getContext();
        if (context == null) return;
        int type = NETWORK_NONE;
        int signal = 0;
        try {
            ConnectivityManager cm = (ConnectivityManager)context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                Network active = cm.getActiveNetwork();
                NetworkCapabilities caps = active != null ? cm.getNetworkCapabilities(active) : null;
                if (caps != null) {
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                        type = NETWORK_WIFI;
                        signal = readWifiSignalLevel(context, caps);
                    }
                    else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                        type = NETWORK_CELLULAR;
                    }
                    else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                            || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                            || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                        type = NETWORK_ETHERNET;
                    }
                }
            }
        }
        catch (Exception ignored) {}
        updateNetworkState(type, signal);
    }

    private int readWifiSignalLevel(Context context, NetworkCapabilities caps) {
        int strength = Integer.MIN_VALUE;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && caps != null) {
            try {
                strength = caps.getSignalStrength();
            }
            catch (Throwable ignored) {}
        }
        if (strength != Integer.MIN_VALUE) {
            // Some releases report 0..4 levels here, others report RSSI dBm.
            if (strength < 0) {
                if (strength > -127) return WifiManager.calculateSignalLevel(strength, 5);
            }
            else if (strength <= 4) {
                return strength;
            }
            else {
                return WifiManager.calculateSignalLevel(strength, 5);
            }
        }
        try {
            WifiManager wm = (WifiManager)context.getApplicationContext()
                .getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                WifiInfo info = wm.getConnectionInfo();
                if (info != null) {
                    int rssi = info.getRssi();
                    if (rssi < 0 && rssi > -127) return WifiManager.calculateSignalLevel(rssi, 5);
                }
            }
        }
        catch (Throwable ignored) {}
        return 3;
    }

    private TimeZone resolveTimeZone(String id) {
        if (id == null || id.trim().isEmpty()) return TimeZone.getDefault();
        String trimmed = id.trim();
        TimeZone tz = TimeZone.getTimeZone(trimmed);
        String resolvedId = tz.getID();
        // TimeZone.getTimeZone silently returns GMT for unknown/unsupported
        // POSIX TZ strings; fall back to the device zone in that case.
        if ("GMT".equals(resolvedId) && !trimmed.equalsIgnoreCase("GMT")
                && !trimmed.equalsIgnoreCase("UTC")
                && !trimmed.toUpperCase(Locale.ROOT).startsWith("GMT")
                && !trimmed.toUpperCase(Locale.ROOT).startsWith("UTC")) {
            return TimeZone.getDefault();
        }
        return tz;
    }

    /** Uses the container's configured timezone for the tray clock. */
    public void setTimezone(String id) {
        String normalized = id != null ? id.trim() : "";
        if (normalized.equals(timezoneId)) return;
        timezoneId = normalized;
        timeZone = resolveTimeZone(normalized);
        cachedTimeFormat = null;
        cachedDateFormat = null;
        notifyBarInvalidated();
    }

    private java.text.DateFormat timeFormat() {
        if (cachedTimeFormat == null) {
            java.text.DateFormat base = DateFormat.getTimeFormat(getContext());
            cachedTimeFormat = (java.text.DateFormat)base.clone();
            cachedTimeFormat.setTimeZone(timeZone);
        }
        return cachedTimeFormat;
    }

    private java.text.DateFormat dateFormat() {
        if (cachedDateFormat == null) {
            java.text.DateFormat base = DateFormat.getDateFormat(getContext());
            cachedDateFormat = (java.text.DateFormat)base.clone();
            cachedDateFormat.setTimeZone(timeZone);
        }
        return cachedDateFormat;
    }

    /** Called (on the UI thread) whenever the bar's pixels may have changed. */
    public void setOnBarInvalidatedListener(Runnable listener) {
        this.barInvalidatedListener = listener;
    }

    private void notifyBarInvalidated() {
        if (barInvalidatedListener != null) barInvalidatedListener.run();
    }

    public boolean isPanelVisible() {
        return panelVisible;
    }

    public void setOnPanelInvalidatedListener(Runnable listener) {
        this.panelInvalidatedListener = listener;
    }

    private void notifyPanelInvalidated() {
        if (panelInvalidatedListener != null) panelInvalidatedListener.run();
    }

    public void setOnPanelClosedListener(Runnable listener) {
        this.restoreFocusListener = listener;
    }

    public void setOnShutDownListener(Runnable listener) {
        this.shutDownListener = listener;
    }

    /** Hidden 1x1 EditText used only to receive text/IME input for the rendered search box. */
    public EditText getSearchInput() {
        return searchInput;
    }

    /** Updates the guest-to-surface UI scale used by the bar and Start menu. */
    public void setUiScale(float scale) {
        if (!(scale > 0f) || Float.isNaN(scale) || Float.isInfinite(scale)) scale = 1f;
        scale = Math.max(0.25f, Math.min(4f, scale));
        uiScale = scale;
        panelUiScale = Math.min(scale, 1f);
        if (panelRenderer != null) panelRenderer.setUiScale(panelUiScale);
    }

    public float getUiScale() {
        return uiScale;
    }

    public int getBarHeightPx() {
        return getBarHeightPx(getContext(), uiScale);
    }

    /** Physical surface-pixel bar height for a given container-resolution scale. */
    public static int getBarHeightPx(Context context, float scale) {
        if (!(scale > 0f) || Float.isNaN(scale) || Float.isInfinite(scale)) scale = 1f;
        scale = Math.max(0.25f, Math.min(4f, scale));
        float px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, BAR_HEIGHT_DP,
            context.getResources().getDisplayMetrics()) * scale;
        if (px < 1f) px = 1f;
        return Math.round(px);
    }

    /** Start-button rect in surface pixels, valid after {@link #captureBarBitmap}. */
    public RectF getCapturedStartBounds() {
        return new RectF(capturedStartBounds);
    }

    /** Search-button/box rect in surface pixels (Win10/Win11 bars only). */
    public RectF getCapturedSearchBounds() {
        return new RectF(capturedSearchBounds);
    }

    public int getCapturedBarHeightPx() {
        return capturedBarHeightPx;
    }

    public void setExeEntries(List<Entry> newExeEntries) {
        exeEntries.clear();
        if (newExeEntries != null) exeEntries.addAll(newExeEntries);
        if (panelVisible) notifyPanelInvalidated();
    }

    private boolean supportsSearch() {
        return true;
    }

    /** Opens the panel and focuses its search field (Win10/Win11/Aero styles). */
    public void openSearch() {
        panelVisible = true;
        folderStack.clear();
        win11AllApps = false;
        if (!searchQuery.isEmpty()) {
            searchQuery = "";
            syncSearchInput("");
        }
        panelRenderer.resetInteraction();
        notifyBarInvalidated();
        if (supportsSearch()) {
            focusSearchField();
        }
        else {
            notifyPanelInvalidated();
        }
    }

    private void syncSearchInput(String text) {
        if (searchInput == null) return;
        syncingSearchText = true;
        searchInput.setText(text);
        try {
            searchInput.setSelection(searchInput.getText().length());
        }
        catch (Exception ignored) {}
        syncingSearchText = false;
    }

    private void focusSearchField() {
        if (!supportsSearch() || searchInput == null) return;
        searchFocused = true;
        if (!searchInput.requestFocus()) searchInput.post(searchInput::requestFocus);
        try {
            searchInput.requestPointerCapture();
        }
        catch (Exception ignored) {}
        // Do not show the Android soft keyboard automatically on focus:
        // search text can be entered via hardware/controller keys or the
        // keyboard button in the XServer menu.
        searchInput.post(() -> {
            if (!panelVisible || searchInput == null) return;
            try {
                searchInput.requestPointerCapture();
            }
            catch (Exception ignored) {}
        });
        notifyPanelInvalidated();
    }

    private void hideSoftKeyboard() {
        if (searchInput != null) {
            try {
                InputMethodManager imm = (InputMethodManager)getContext()
                    .getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
            }
            catch (Exception ignored) {}
            searchInput.clearFocus();
        }
        searchFocused = false;
        searchShift = false;
    }

    /**
     * Routes keys injected by on-screen input controls (and any key event
     * that bypasses Activity.dispatchKeyEvent) into the focused search box
     * while the Start menu search is active.
     */
    public boolean handleHostKey(XKeycode keycode, boolean pressed) {
        if (!panelVisible || !searchFocused || searchInput == null) return false;
        if (keycode == XKeycode.KEY_SHIFT_L || keycode == XKeycode.KEY_SHIFT_R) {
            searchShift = pressed;
            return true;
        }
        if (keycode == XKeycode.KEY_CTRL_L || keycode == XKeycode.KEY_CTRL_R
                || keycode == XKeycode.KEY_ALT_L || keycode == XKeycode.KEY_ALT_R
                || keycode == XKeycode.KEY_CAPS_LOCK) {
            return true;
        }
        if (!pressed) return true;
        if (keycode == XKeycode.KEY_BKSP || keycode == XKeycode.KEY_DEL || keycode == XKeycode.KEY_KP_DEL) {
            String current = searchQuery != null ? searchQuery : "";
            if (!current.isEmpty()) {
                setSearchQueryFromHost(current.substring(0, current.length() - 1));
            }
            return true;
        }
        if (keycode == XKeycode.KEY_ENTER || keycode == XKeycode.KEY_KP_ENTER) {
            Entry first = panelRenderer.firstSearchResult(entries, exeEntries, searchQuery);
            if (first != null) activateEntry(first);
            return true;
        }
        if (keycode == XKeycode.KEY_ESC) {
            handleBackNavigation();
            return true;
        }
        char c = keycodeToSearchChar(keycode);
        if (c != 0) {
            String current = searchQuery != null ? searchQuery : "";
            setSearchQueryFromHost(current + c);
        }
        return true;
    }

    private void setSearchQueryFromHost(String query) {
        searchQuery = query != null ? query : "";
        syncSearchInput(searchQuery);
        panelRenderer.resetInteraction();
        if (panelVisible) notifyPanelInvalidated();
    }

    private char keycodeToSearchChar(XKeycode keycode) {
        if (keycode == null) return 0;
        switch (keycode) {
            case KEY_A: case KEY_B: case KEY_C: case KEY_D: case KEY_E: case KEY_F:
            case KEY_G: case KEY_H: case KEY_I: case KEY_J: case KEY_K: case KEY_L:
            case KEY_M: case KEY_N: case KEY_O: case KEY_P: case KEY_Q: case KEY_R:
            case KEY_S: case KEY_T: case KEY_U: case KEY_V: case KEY_W: case KEY_X:
            case KEY_Y: case KEY_Z: {
                char c = (char)('a' + (keycode.ordinal() - XKeycode.KEY_A.ordinal()));
                // Looking up by name avoids relying on enum ordering for letters.
                String name = keycode.name();
                if (name.length() == 5) c = Character.toLowerCase(name.charAt(4));
                return searchShift ? Character.toUpperCase(c) : c;
            }
            case KEY_0: return '0';
            case KEY_1: return '1';
            case KEY_2: return '2';
            case KEY_3: return '3';
            case KEY_4: return '4';
            case KEY_5: return '5';
            case KEY_6: return '6';
            case KEY_7: return '7';
            case KEY_8: return '8';
            case KEY_9: return '9';
            case KEY_KP_0: return '0';
            case KEY_KP_1: return '1';
            case KEY_KP_2: return '2';
            case KEY_KP_3: return '3';
            case KEY_KP_4: return '4';
            case KEY_KP_5: return '5';
            case KEY_KP_6: return '6';
            case KEY_KP_7: return '7';
            case KEY_KP_8: return '8';
            case KEY_KP_9: return '9';
            case KEY_SPACE: return ' ';
            case KEY_MINUS: return searchShift ? '_' : '-';
            case KEY_EQUAL: return searchShift ? '+' : '=';
            case KEY_BRACKET_LEFT: return searchShift ? '{' : '[';
            case KEY_BRACKET_RIGHT: return searchShift ? '}' : ']';
            case KEY_BACKSLASH: return searchShift ? '|' : '\\';
            case KEY_SEMICOLON: return searchShift ? ':' : ';';
            case KEY_APOSTROPHE: return searchShift ? '"' : '\'';
            case KEY_GRAVE: return searchShift ? '~' : '`';
            case KEY_COMMA: return searchShift ? '<' : ',';
            case KEY_PERIOD: case KEY_KP_DEL: return searchShift ? '>' : '.';
            case KEY_SLASH: return searchShift ? '?' : '/';
            case KEY_KP_DIVIDE: return '/';
            case KEY_KP_MULTIPLY: return '*';
            case KEY_KP_ADD: return '+';
            case KEY_KP_SUBTRACT: return '-';
            default: return 0;
        }
    }

    private void resetSearchQuery() {
        boolean hadText = !searchQuery.isEmpty()
            || (searchInput != null && searchInput.getText().length() > 0);
        searchQuery = "";
        if (searchInput != null && searchInput.getText().length() > 0) syncSearchInput("");
        panelRenderer.resetInteraction();
        if (hadText && panelVisible) notifyPanelInvalidated();
    }

    private boolean isSearching() {
        return searchQuery != null && !searchQuery.trim().isEmpty();
    }

    public boolean isPointInPanel(float surfaceX, float surfaceY) {
        return panelVisible && panelRenderer.containsPoint(surfaceX, surfaceY);
    }

    /**
     * Handles a host-side click at viewport-local surface coordinates.
     * Returns PANEL_CLICK_OUTSIDE when the point is outside the panel,
     * otherwise PANEL_CLICK_CONSUMED.
     */
    public int handlePanelClick(float surfaceX, float surfaceY, boolean leftButton) {
        if (!panelVisible) return PANEL_CLICK_OUTSIDE;
        WindowsStartMenuRenderer.Hit hit = panelRenderer.clickAt(surfaceX, surfaceY, leftButton);
        if (hit.result == WindowsStartMenuRenderer.RESULT_OUTSIDE) return PANEL_CLICK_OUTSIDE;
        if (hit.result == WindowsStartMenuRenderer.ACTION_ENTRY) {
            activateEntry(hit.entry);
        }
        else if (hit.result == WindowsStartMenuRenderer.ACTION_BACK) {
            navigateBack();
        }
        else if (hit.result == WindowsStartMenuRenderer.ACTION_ALL_APPS) {
            win11AllApps = true;
            panelRenderer.resetInteraction();
            notifyPanelInvalidated();
        }
        else if (hit.result == WindowsStartMenuRenderer.ACTION_SEARCH) {
            focusSearchField();
        }
        else if (hit.result == WindowsStartMenuRenderer.ACTION_SCROLL_UP) {
            panelRenderer.scrollBy(-panelDp(56));
            notifyPanelInvalidated();
        }
        else if (hit.result == WindowsStartMenuRenderer.ACTION_SCROLL_DOWN) {
            panelRenderer.scrollBy(panelDp(56));
            notifyPanelInvalidated();
        }
        else if (hit.result == WindowsStartMenuRenderer.ACTION_SHUTDOWN) {
            hidePanel();
            if (shutDownListener != null) shutDownListener.run();
        }
        return PANEL_CLICK_CONSUMED;
    }

    public boolean handlePanelScroll(float surfaceX, float surfaceY, int direction) {
        if (!panelVisible) return false;
        if (!panelRenderer.scrollAt(surfaceX, surfaceY, direction)) return false;
        notifyPanelInvalidated();
        return true;
    }

    public void onSurfacePointerMoved(float surfaceX, float surfaceY) {
        if (!panelVisible) return;
        if (panelRenderer.pointerMovedAt(surfaceX, surfaceY)) notifyPanelInvalidated();
    }

    /**
     * Renders the Start menu panel into a fresh ARGB bitmap at viewport
     * surface dimensions (UI thread only; ownership passes to the caller).
     */
    public PanelCapture capturePanelBitmap(int viewportWidthPx, int viewportHeightPx) {
        if (!panelVisible || panelRenderer == null) return null;
        Entry currentFolder = folderStack.isEmpty() ? null : folderStack.peek();
        WindowsStartMenuRenderer.Capture capture = panelRenderer.render(
            viewportWidthPx, viewportHeightPx, getBarHeightPx(), style, versionKey,
            entries, currentFolder, exeEntries, searchQuery, win11AllApps,
            isLight11(), searchFocused);
        if (capture == null) return null;
        return new PanelCapture(capture.bitmap, capture.x, capture.y,
            capture.width, capture.height);
    }

    public void setPanelBottomMarginPx(int bottomMarginPx) {
        // The panel is now composited in guest space above the taskbar.
    }

    /**
     * Renders the bar into a fresh ARGB bitmap at the given viewport surface
     * size (UI thread only; ownership passes to the caller). Also records the
     * Start-button bounds used for guest-coordinate hit-testing.
     */
    public Bitmap captureBarBitmap(int widthPx, int heightPx) {
        if (widthPx <= 0 || heightPx <= 0 || barView == null) return null;
        barView.measure(
            MeasureSpec.makeMeasureSpec(widthPx, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(heightPx, MeasureSpec.EXACTLY));
        barView.layout(0, 0, widthPx, heightPx);
        Bitmap bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888);
        barView.draw(new Canvas(bitmap));
        capturedStartBounds.set(barView.startBounds);
        capturedSearchBounds.set(barView.searchBounds);
        capturedBarWidthPx = widthPx;
        capturedBarHeightPx = heightPx;
        return bitmap;
    }

    public WindowsTaskbarView(Context context) {
        super(context);
        init(context);
    }

    public WindowsTaskbarView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    private void init(Context context) {
        setLayoutParams(new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        barView = new BarView(context);
        panelRenderer = new WindowsStartMenuRenderer(context);
        timeZone = TimeZone.getDefault();

        // Invisible input target for IME/hardware text entry into the rendered search box.
        searchInput = new EditText(context);
        searchInput.setBackground(null);
        searchInput.setAlpha(0f);
        searchInput.setTextColor(0x00000000);
        searchInput.setCursorVisible(false);
        searchInput.setSingleLine(true);
        searchInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setFocusable(true);
        searchInput.setFocusableInTouchMode(true);
        searchInput.setShowSoftInputOnFocus(false);
        searchInput.setPadding(0, 0, 0, 0);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (syncingSearchText) return;
                searchQuery = s.toString();
                panelRenderer.resetInteraction();
                if (panelVisible) notifyPanelInvalidated();
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });
        searchInput.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                Entry first = panelRenderer.firstSearchResult(entries, exeEntries, searchQuery);
                if (first != null) activateEntry(first);
                return true;
            }
            return false;
        });
        searchInput.setOnFocusChangeListener((v, hasFocus) -> {
            if (searchFocused != hasFocus) {
                searchFocused = hasFocus;
                if (hasFocus) {
                    try {
                        v.requestPointerCapture();
                    }
                    catch (Exception ignored) {}
                }
                if (panelVisible) notifyPanelInvalidated();
            }
        });
        addView(searchInput, new FrameLayout.LayoutParams(1, 1, Gravity.TOP | Gravity.START));
    }

    public void setOnEntryClickListener(OnEntryClickListener listener) {
        this.entryClickListener = listener;
    }

    /** Called on the UI thread when a visible app entry needs its real icon loaded. */
    public void setOnEntryIconRequestedListener(java.util.function.Consumer<Entry> listener) {
        if (panelRenderer != null) panelRenderer.setOnIconRequestedListener(listener);
    }

    /** Requests a Start-panel re-render after an icon finishes loading. */
    public void refreshPanel() {
        if (panelVisible) notifyPanelInvalidated();
    }

    public void setWinVersion(String versionKey) {
        this.versionKey = versionKey != null ? versionKey : "win10";
        style = styleForVersion(this.versionKey);
        folderStack.clear();
        win11AllApps = false;
        searchQuery = "";
        syncSearchInput("");
        searchFocused = false;
        panelRenderer.resetInteraction();
        notifyPanelInvalidated();
        notifyBarInvalidated();
    }

    public String getWinVersionKey() {
        return versionKey;
    }

    public void setEntries(List<Entry> newEntries) {
        entries.clear();
        if (newEntries != null) entries.addAll(newEntries);
        folderStack.clear();
        win11AllApps = false;
        panelRenderer.resetInteraction();
        if (panelVisible) notifyPanelInvalidated();
    }

    public static Style styleForVersion(String versionKey) {
        if (versionKey == null) return Style.WIN10;
        switch (versionKey) {
            case "win2k": return Style.CLASSIC;
            case "winxp":
            case "winxp64":
            case "win2003": return Style.XP;
            case "vista":
            case "win2008":
            case "win7":
            case "win2008r2": return Style.AERO;
            case "win8":
            case "win81": return Style.WIN8;
            case "win11": return Style.WIN11;
            default: return Style.WIN10;
        }
    }

    private boolean isLight11() {
        return ColorUtils.calculateLuminance(AppThemeState.getCurrentSurfaceArgb()) > 0.5;
    }

    // ------------------------------------------------------------------ panel

    private void hideSoftKeyboardAndRestoreFocus() {
        hideSoftKeyboard();
        if (restoreFocusListener != null) restoreFocusListener.run();
    }

    public void togglePanel() {
        if (!panelVisible) {
            panelVisible = true;
            folderStack.clear();
            win11AllApps = false;
            searchQuery = "";
            syncSearchInput("");
            panelRenderer.resetInteraction();
            notifyBarInvalidated();
            notifyPanelInvalidated();
        }
        else {
            panelVisible = false;
            hideSoftKeyboardAndRestoreFocus();
            searchQuery = "";
            syncSearchInput("");
            folderStack.clear();
            win11AllApps = false;
            panelRenderer.resetInteraction();
            notifyBarInvalidated();
            notifyPanelInvalidated();
        }
    }

    public void hidePanel() {
        if (!panelVisible) return;
        panelVisible = false;
        hideSoftKeyboardAndRestoreFocus();
        searchQuery = "";
        syncSearchInput("");
        folderStack.clear();
        win11AllApps = false;
        panelRenderer.resetInteraction();
        notifyBarInvalidated();
        notifyPanelInvalidated();
    }

    /** Handles the Android back key while the Start panel is open. */
    public boolean handleBackNavigation() {
        if (!panelVisible) return false;
        if (isSearching()) {
            resetSearchQuery();
            return true;
        }
        if (!folderStack.isEmpty()) {
            navigateBack();
            return true;
        }
        if (win11AllApps) {
            win11AllApps = false;
            panelRenderer.resetInteraction();
            notifyPanelInvalidated();
            return true;
        }
        hidePanel();
        return true;
    }

    private void navigateBack() {
        if (!folderStack.isEmpty()) {
            folderStack.pop();
        }
        else if (win11AllApps) {
            win11AllApps = false;
        }
        panelRenderer.resetInteraction();
        notifyPanelInvalidated();
    }

    private void openFolder(Entry folder) {
        if (folder == null || !folder.isFolder()) return;
        if (searchFocused) hideSoftKeyboardAndRestoreFocus();
        folderStack.push(folder);
        win11AllApps = false;
        if (!searchQuery.isEmpty()) {
            searchQuery = "";
            syncSearchInput("");
        }
        panelRenderer.resetInteraction();
        notifyPanelInvalidated();
    }

    private void activateEntry(Entry entry) {
        if (entry == null) return;
        if (entry.isFolder()) {
            openFolder(entry);
            return;
        }
        hidePanel();
        if (entryClickListener != null) entryClickListener.onEntryClick(entry);
    }

    private int dp(float value) {
        float px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
            getResources().getDisplayMetrics()) * uiScale;
        if (value > 0f && px < 1f) px = 1f;
        return Math.round(px);
    }

    private int sp(float value) {
        // Tie text to the bar's physical scale; system font scaling must not
        // blow up and clip the fixed-height Windows bar on other devices.
        float px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
            getResources().getDisplayMetrics()) * uiScale;
        if (value > 0f && px < 1f) px = 1f;
        return Math.round(px);
    }

    private int panelDp(float value) {
        float px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
            getResources().getDisplayMetrics()) * panelUiScale;
        if (value > 0f && px < 1f) px = 1f;
        return Math.round(px);
    }

    private float batteryPctWidthPx() {
        if (batteryPercent < 0) return 0;
        measurePaint.setTextSize(sp(8));
        return measurePaint.measureText(batteryPercent + "%");
    }

    private float clockWidthPx() {
        Date now = new Date();
        measurePaint.setTextSize(sp(9.5f));
        float w1 = measurePaint.measureText(timeFormat().format(now));
        measurePaint.setTextSize(sp(8.5f));
        float w2 = measurePaint.measureText(dateFormat().format(now));
        return Math.max(w1, w2) + dp(2);
    }

    private float trayLeftEdge(float w) {
        float clockLeft = w - dp(8) - clockWidthPx();
        float x = clockLeft - dp(5);
        if (batteryPercent >= 0) x -= batteryPctWidthPx() + dp(2) + dp(16) + dp(5);
        x -= dp(16) + dp(5); // volume
        x -= dp(16) + dp(5); // network
        return x - dp(4);
    }

    private class BarView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF startBounds = new RectF();
        private final RectF searchBounds = new RectF();
        // Original Microsoft Windows 11 logo asset (drawable-nodpi), decoded
        // unscaled so it stays crisp at bar size.
        private final Bitmap logoBitmap;
        // Authentic Windows 2000 flying-flag logo with its pixel trail.
        private final Drawable logo2000;

        BarView(Context context) {
            super(context);
            paint.setTypeface(Typeface.DEFAULT);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inScaled = false;
            logoBitmap = BitmapFactory.decodeResource(context.getResources(), R.drawable.windows_logo, options);
            logo2000 = context.getDrawable(R.drawable.windows_logo_2000);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            searchBounds.setEmpty();
            capturedOverflowBounds.setEmpty();
            capturedTaskBounds.clear();
            // Never let a previous frame's translucent alpha leak into the
            // shader fills below.
            paint.setAlpha(255);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(null);
            switch (style) {
                case XP: drawXpBar(canvas, w, h); break;
                case AERO: drawAeroBar(canvas, w, h); break;
                case WIN8: drawWin8Bar(canvas, w, h); break;
                case WIN11: drawWin11Bar(canvas, w, h); break;
                case CLASSIC: drawClassicBar(canvas, w, h); break;
                case WIN10:
                default: drawWin10Bar(canvas, w, h); break;
            }
        }

        // ---- Windows logos per version -----------------------------------

        // Authentic Windows flag shape (2002-2012 logo) in its 170x150 SVG
        // coordinate space: red top-left, green top-right, blue bottom-left,
        // yellow bottom-right. Used for the colorful Classic/XP/Aero marks.
        private final String[] oldFlagPathData = {
            "M82.2 67.3a53.9 53.9 0 0 0-31-11.3c-8.7-.1-19.1 2.4-32.2 7.8L35.2 7.4c33.1-13.7 49-6 63.3 3.7L82.2 67.3z",
            "M170 20.7c-33 13.7-49 6-63.2-3.6L90.8 73.5c14.3 9.7 31.5 17.7 63.2 3.5l16.3-56.3z",
            "M63 134.2c-14.3-9.6-30-17.6-63-3.9l16.2-56.6c33-13.6 49-5.9 63.3 3.8L63 134.2z",
            "M88 83c14.4 9.6 30.3 17.3 63.3 3.6L135 142.8c-33 13.7-48.9 6-63.2-3.7L88.1 83z"
        };
        private final Path[] oldFlagPanes = buildOldFlagPanes();
        private final RectF[] oldFlagBounds = buildOldFlagBounds();

        private Path[] buildOldFlagPanes() {
            Path[] panes = new Path[oldFlagPathData.length];
            for (int i = 0; i < panes.length; i++) {
                Path p = PathParser.createPathFromPathData(oldFlagPathData[i]);
                panes[i] = p != null ? p : new Path();
            }
            return panes;
        }

        private RectF[] buildOldFlagBounds() {
            RectF[] bounds = new RectF[oldFlagPanes.length];
            for (int i = 0; i < oldFlagPanes.length; i++) {
                bounds[i] = new RectF();
                oldFlagPanes[i].computeBounds(bounds[i], true);
            }
            return bounds;
        }

        private void drawWindowsLogo(Canvas canvas, float left, float top, float size) {
            if (size <= 0) return;
            if ("win11".equals(versionKey)) {
                // Official Windows 11 mark: four flat #0078D4 squares.
                drawWin11Logo(canvas, left, top, size);
            }
            else if ("win10".equals(versionKey)) {
                drawPerspectiveLogo(canvas, left, top, size, 0.16f, 0xFFFFFFFF);
            }
            else if ("win8".equals(versionKey) || "win81".equals(versionKey)) {
                drawPerspectiveLogo(canvas, left, top, size, 0.24f, 0xFFFFFFFF);
            }
            else if (style == Style.CLASSIC) {
                // Windows 2000/Me flying flag with pixel trail.
                drawWindows2000Logo(canvas, left, top, size);
            }
            else if (style == Style.XP) {
                drawWavingFlag(canvas, left, top, size, false);
            }
            else {
                drawWavingFlag(canvas, left, top, size, false);
            }
        }

        private void drawWindows2000Logo(Canvas canvas, float left, float top, float size) {
            if (logo2000 == null || size <= 0f) return;
            float w = size;
            float h = w * (933.69f / 1079.9f);
            float l = left;
            float t = top + (size - h) / 2f;
            logo2000.setBounds(Math.round(l), Math.round(t),
                Math.round(l + w), Math.round(t + h));
            logo2000.draw(canvas);
        }

        private void drawWin11Logo(Canvas canvas, float left, float top, float size) {
            canvas.save();
            canvas.translate(left, top);
            canvas.scale(size, size);
            // Official proportions: 2311px panes with a 253px gap in a 4875px box.
            float gap = 0.052f;
            float pane = (1f - gap) / 2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(null);
            paint.setColor(0xFF0078D4);
            int[][] cells = {{0, 0}, {1, 0}, {0, 1}, {1, 1}};
            for (int i = 0; i < 4; i++) {
                float x = cells[i][0] * (pane + gap);
                float y = cells[i][1] * (pane + gap);
                canvas.drawRect(x, y, x + pane, y + pane, paint);
            }
            canvas.restore();
            paint.setStyle(Paint.Style.FILL);
        }

        private void drawPerspectiveLogo(Canvas canvas, float left, float top, float size,
                                         float perspective, int color) {
            canvas.save();
            canvas.translate(left, top);
            canvas.scale(size, size);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            float x0 = 0.03f, x1 = 0.45f, x2 = 0.55f, x3 = 0.97f;
            float mid = 0.5f, gapY = 0.035f;
            float topY0 = perspective, topY3 = 0.0f;
            float botY0 = 1f - perspective, botY3 = 1f;
            float topY1 = topY0 + (topY3 - topY0) * ((x1 - x0) / (x3 - x0));
            float topY2 = topY0 + (topY3 - topY0) * ((x2 - x0) / (x3 - x0));
            float botY1 = botY0 + (botY3 - botY0) * ((x1 - x0) / (x3 - x0));
            float botY2 = botY0 + (botY3 - botY0) * ((x2 - x0) / (x3 - x0));
            Path tl = new Path();
            tl.moveTo(x0, topY0); tl.lineTo(x1, topY1);
            tl.lineTo(x1, mid - gapY); tl.lineTo(x0, mid - gapY); tl.close();
            Path tr = new Path();
            tr.moveTo(x2, topY2); tr.lineTo(x3, topY3);
            tr.lineTo(x3, mid - gapY); tr.lineTo(x2, mid - gapY); tr.close();
            Path bl = new Path();
            bl.moveTo(x0, mid + gapY); bl.lineTo(x1, mid + gapY);
            bl.lineTo(x1, botY1); bl.lineTo(x0, botY0); bl.close();
            Path br = new Path();
            br.moveTo(x2, mid + gapY); br.lineTo(x3, mid + gapY);
            br.lineTo(x3, botY3); br.lineTo(x2, botY2); br.close();
            canvas.drawPath(tl, paint);
            canvas.drawPath(tr, paint);
            canvas.drawPath(bl, paint);
            canvas.drawPath(br, paint);
            canvas.restore();
            paint.setStyle(Paint.Style.FILL);
        }

        private void drawWavingFlag(Canvas canvas, float left, float top, float size,
                                    boolean classicOutline) {
            if (size <= 0f) return;
            int[] topColors;
            int[] bottomColors;
            int edgeColor;
            float edgeWidth;
            boolean glossy;
            if (style == Style.AERO) {
                // Vista / Windows 7 (and Server 2008 / 2008 R2): bright glossy flag.
                topColors = new int[]{0xFFFF7A45, 0xFF9ED35A, 0xFF5AB9F5, 0xFFFFE95C};
                bottomColors = new int[]{0xFFE23D18, 0xFF5E9F32, 0xFF2475C2, 0xFFF5BC0F};
                edgeColor = 0x66FFFFFF;
                edgeWidth = 1.5f;
                glossy = true;
            }
            else if (style == Style.CLASSIC || classicOutline) {
                // Windows 2000/Me classic flag: saturated flat colors, dark outline.
                topColors = new int[]{0xFFF87C4D, 0xFF82D672, 0xFF5BA2E5, 0xFFFFD94D};
                bottomColors = new int[]{0xFFE55122, 0xFF56B248, 0xFF3480C7, 0xFFF5BC00};
                edgeColor = 0xFF1E1E1E;
                edgeWidth = 4.2f;
                glossy = false;
            }
            else {
                // Windows XP Luna flag: bright glossy red/green/blue/yellow.
                topColors = new int[]{0xFFF26B47, 0xFF8DC04E, 0xFF5BA3DF, 0xFFFFE04A};
                bottomColors = new int[]{0xFFD44122, 0xFF6E9F3C, 0xFF3377B4, 0xFFF2C518};
                edgeColor = 0x66FFFFFF;
                edgeWidth = 1.2f;
                glossy = true;
            }

            canvas.save();
            // Map the 170-wide flag box into the requested square size,
            // vertically centered (the flag's real height is ~135 units).
            float scale = size / 170f;
            canvas.translate(left, top + size * (10f / 170f));
            canvas.scale(scale, scale);

            // Clear any alpha left by previous highlight strokes; otherwise
            // shader fills inherit it and wash out the whole flag.
            paint.setAlpha(255);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(null);

            for (int i = 0; i < oldFlagPanes.length; i++) {
                Path pane = oldFlagPanes[i];
                RectF b = oldFlagBounds[i];
                paint.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                    topColors[i], bottomColors[i], Shader.TileMode.CLAMP));
                canvas.drawPath(pane, paint);
                paint.setShader(null);
                if (glossy) {
                    canvas.save();
                    canvas.clipPath(pane);
                    paint.setShader(new LinearGradient(0, b.top, 0, b.top + b.height() * 0.46f,
                        0x55FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
                    canvas.drawRect(b, paint);
                    canvas.restore();
                    paint.setShader(null);
                }
            }

            if (edgeWidth > 0f) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(edgeWidth);
                paint.setShader(null);
                paint.setColor(edgeColor);
                for (Path pane : oldFlagPanes) canvas.drawPath(pane, paint);
            }

            paint.setAlpha(255);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(null);
            canvas.restore();
        }

        // ---- system tray -------------------------------------------------

        private void drawClock(Canvas canvas, float right, float h, int color) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            paint.setTextAlign(Paint.Align.RIGHT);
            paint.setTypeface(Typeface.DEFAULT);
            Date now = new Date();
            String time = timeFormat().format(now);
            String date = dateFormat().format(now);
            paint.setTextSize(sp(9.5f));
            canvas.drawText(time, right, h * 0.43f, paint);
            paint.setTextSize(sp(8.5f));
            canvas.drawText(date, right, h * 0.78f, paint);
            paint.setTextAlign(Paint.Align.LEFT);
        }

        private void drawSystemTray(Canvas canvas, float w, float h, int color, int barBg) {
            float clockLeft = w - dp(8) - clockWidthPx();
            drawClock(canvas, w - dp(8), h, color);
            float x = clockLeft - dp(5);
            if (batteryPercent >= 0) {
                String pct = batteryPercent + "%";
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(color);
                paint.setTypeface(Typeface.DEFAULT);
                paint.setTextSize(sp(8));
                paint.setTextAlign(Paint.Align.LEFT);
                float pctW = batteryPctWidthPx();
                float pctX = x - pctW;
                canvas.drawText(pct, pctX, h * 0.63f, paint);
                float iconLeft = pctX - dp(2) - dp(16);
                drawBatteryIcon(canvas, iconLeft, (h - dp(16)) / 2f, dp(16), color, barBg);
                x = iconLeft - dp(5);
            }
            float volLeft = x - dp(16);
            drawVolumeIcon(canvas, volLeft, (h - dp(16)) / 2f, dp(16), color, barBg);
            x = volLeft - dp(5);
            float netLeft = x - dp(16);
            drawNetworkIcon(canvas, netLeft, (h - dp(16)) / 2f, dp(16), color, barBg);
        }

        private void drawBatteryIcon(Canvas canvas, float left, float top, float size,
                                     int color, int barBg) {
            canvas.save();
            canvas.translate(left, top);
            canvas.scale(size, size);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeCap(Paint.Cap.ROUND);
            // Fill proportional to percentage.
            if (batteryPercent > 0) {
                int fillColor;
                if (batteryPercent <= 15) fillColor = 0xFFE53935;
                else if (style == Style.CLASSIC || style == Style.XP) {
                    fillColor = batteryCharging ? 0xFF35C759 : 0xFF2EA043;
                }
                else fillColor = color;
                float innerL = 0.12f, innerR = 0.78f, innerT = 0.33f, innerB = 0.67f;
                float fillW = (innerR - innerL) * Math.max(0, Math.min(100, batteryPercent)) / 100f;
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(fillColor);
                canvas.drawRoundRect(innerL, innerT, innerL + fillW, innerB, 0.02f, 0.02f, paint);
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(0.08f);
            paint.setColor(color);
            canvas.drawRoundRect(0.06f, 0.24f, 0.84f, 0.76f, 0.07f, 0.07f, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawRoundRect(0.85f, 0.38f, 0.95f, 0.62f, 0.03f, 0.03f, paint);
            if (batteryCharging) {
                Path bolt = new Path();
                bolt.moveTo(0.52f, 0.06f);
                bolt.lineTo(0.31f, 0.53f);
                bolt.lineTo(0.47f, 0.53f);
                bolt.lineTo(0.42f, 0.94f);
                bolt.lineTo(0.71f, 0.43f);
                bolt.lineTo(0.54f, 0.43f);
                bolt.lineTo(0.62f, 0.06f);
                bolt.close();
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(style == Style.CLASSIC || style == Style.XP ? 0xFFFFFFFF : barBg);
                canvas.drawPath(bolt, paint);
            }
            canvas.restore();
            paint.setStyle(Paint.Style.FILL);
        }

        private void drawVolumeIcon(Canvas canvas, float left, float top, float size,
                                    int color, int barBg) {
            canvas.save();
            canvas.translate(left, top);
            canvas.scale(size, size);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            Path speaker = new Path();
            speaker.moveTo(0.08f, 0.38f);
            speaker.lineTo(0.25f, 0.38f);
            speaker.lineTo(0.46f, 0.18f);
            speaker.lineTo(0.46f, 0.82f);
            speaker.lineTo(0.25f, 0.62f);
            speaker.lineTo(0.08f, 0.62f);
            speaker.close();
            canvas.drawPath(speaker, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(0.085f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            if (volumeMuted || volumePercent <= 0) {
                canvas.drawLine(0.60f, 0.37f, 0.88f, 0.63f, paint);
                canvas.drawLine(0.88f, 0.37f, 0.60f, 0.63f, paint);
            }
            else {
                int arcs = volumePercent < 34 ? 1 : (volumePercent < 67 ? 2 : 3);
                for (int i = 0; i < arcs; i++) {
                    float r = 0.17f + i * 0.15f;
                    RectF rect = new RectF(0.30f - r, 0.5f - r, 0.30f + r, 0.5f + r);
                    canvas.drawArc(rect, -48, 96, false, paint);
                }
            }
            canvas.restore();
            paint.setStyle(Paint.Style.FILL);
            paint.setStrokeCap(Paint.Cap.BUTT);
        }

        private void drawNetworkIcon(Canvas canvas, float left, float top, float size,
                                     int color, int barBg) {
            if (networkType == NETWORK_WIFI) {
                if (style == Style.CLASSIC || style == Style.XP || style == Style.AERO) {
                    drawSignalBars(canvas, left, top, size, color, wifiSignalLevel);
                }
                else {
                    drawWifiArcs(canvas, left, top, size, color, wifiSignalLevel);
                }
            }
            else if (networkType == NETWORK_CELLULAR || networkType == NETWORK_ETHERNET) {
                drawEthernetIcon(canvas, left, top, size, color);
            }
            else {
                drawDisconnectedIcon(canvas, left, top, size, color);
            }
        }

        private void drawSignalBars(Canvas canvas, float left, float top, float size,
                                    int color, int level) {
            canvas.save();
            canvas.translate(left, top);
            canvas.scale(size, size);
            int lit = Math.max(1, Math.min(5, level + 1));
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < 5; i++) {
                float barW = 0.115f;
                float gap = 0.075f;
                float x = 0.09f + i * (barW + gap);
                float barH = 0.18f + i * 0.15f;
                float y = 0.88f - barH;
                paint.setColor(color);
                paint.setAlpha(i < lit ? 255 : 75);
                canvas.drawRoundRect(x, y, x + barW, 0.88f, 0.03f, 0.03f, paint);
            }
            paint.setAlpha(255);
            canvas.restore();
            paint.setStyle(Paint.Style.FILL);
        }

        private void drawWifiArcs(Canvas canvas, float left, float top, float size,
                                  int color, int level) {
            canvas.save();
            canvas.translate(left, top);
            canvas.scale(size, size);
            int lit = level <= 0 ? 0 : Math.min(4, Math.max(1, level));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(0.095f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            float cx = 0.5f, cy = 0.82f;
            float[] radii = {0.18f, 0.32f, 0.46f, 0.60f};
            for (int i = 0; i < radii.length; i++) {
                float r = radii[i];
                RectF rect = new RectF(cx - r, cy - r, cx + r, cy + r);
                paint.setColor(color);
                paint.setAlpha(i < lit ? 255 : 60);
                canvas.drawArc(rect, -138, 96, false, paint);
            }
            paint.setAlpha(255);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            paint.setAlpha(lit > 0 ? 255 : 120);
            canvas.drawCircle(cx, cy, 0.085f, paint);
            paint.setAlpha(255);
            canvas.restore();
            paint.setStyle(Paint.Style.FILL);
            paint.setStrokeCap(Paint.Cap.BUTT);
        }

        private void drawEthernetIcon(Canvas canvas, float left, float top, float size, int color) {
            canvas.save();
            canvas.translate(left, top);
            canvas.scale(size, size);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(0.085f);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(color);
            // Desktop monitor
            canvas.drawRoundRect(0.08f, 0.13f, 0.78f, 0.63f, 0.05f, 0.05f, paint);
            canvas.drawLine(0.43f, 0.64f, 0.43f, 0.79f, paint);
            canvas.drawLine(0.24f, 0.80f, 0.62f, 0.80f, paint);
            // Ethernet plug/cable at bottom-right
            paint.setStyle(Paint.Style.FILL);
            canvas.drawRoundRect(0.62f, 0.50f, 0.90f, 0.68f, 0.025f, 0.025f, paint);
            canvas.drawRect(0.68f, 0.44f, 0.74f, 0.52f, paint);
            canvas.drawRect(0.78f, 0.44f, 0.84f, 0.52f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(0.06f);
            canvas.drawLine(0.76f, 0.68f, 0.76f, 0.83f, paint);
            canvas.drawLine(0.76f, 0.83f, 0.94f, 0.83f, paint);
            canvas.restore();
            paint.setStyle(Paint.Style.FILL);
            paint.setStrokeCap(Paint.Cap.BUTT);
        }

        private void drawDisconnectedIcon(Canvas canvas, float left, float top, float size,
                                          int color) {
            canvas.save();
            canvas.translate(left, top);
            canvas.scale(size, size);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(0.075f);
            paint.setColor(color);
            paint.setAlpha(190);
            canvas.drawCircle(0.5f, 0.5f, 0.36f, paint);
            canvas.drawOval(new RectF(0.28f, 0.14f, 0.72f, 0.86f), paint);
            canvas.drawLine(0.14f, 0.5f, 0.86f, 0.5f, paint);
            canvas.drawLine(0.20f, 0.32f, 0.80f, 0.32f, paint);
            canvas.drawLine(0.20f, 0.68f, 0.80f, 0.68f, paint);
            paint.setColor(0xFFE53935);
            paint.setStrokeWidth(0.10f);
            canvas.drawLine(0.18f, 0.18f, 0.82f, 0.82f, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(255);
            canvas.restore();
        }

        // ---- task buttons ------------------------------------------------

        // Running-window buttons between the Start cluster and the tray:
        // icon-only on Vista/7-11 styles, icon + app name on Classic/XP.
        // Buttons still hidden after that get a Win7-style overflow
        // chevron («) whose click cycles the next page into view.
        private void drawTaskButtons(Canvas canvas, float w, float h, float left, float right) {
            boolean showNames = style == Style.CLASSIC || style == Style.XP;
            float btnH = h - dp(6);
            float gap = dp(4);
            float available = Math.max(0, right - left);
            if (showNames && !taskButtons.isEmpty()
                    && taskButtons.size() * (dp(150) + gap) - gap > available) {
                showNames = false;
            }
            float btnW = showNames ? dp(150) : btnH;
            int visible = (int)((available + gap) / (btnW + gap));
            boolean hasHidden = taskButtons.size() > visible;
            if (hasHidden) {
                visible = (int)((available - btnH + gap) / (btnW + gap));
            }
            if (visible < 0) visible = 0;
            int maxStart = Math.max(0, taskButtons.size() - visible);
            if (taskButtonScroll > maxStart) taskButtonScroll = maxStart;
            capturedTaskButtonStart = taskButtonScroll;
            capturedVisibleTaskCount = visible;
            boolean light11 = style == Style.WIN11 && isLight11();
            int textColor = style == Style.CLASSIC ? 0xFF000000
                : (light11 ? 0xFF1B1B1B : 0xFFFFFFFF);
            float x = left;
            for (int taskIndex = taskButtonScroll;
                 taskIndex < Math.min(taskButtonScroll + visible, taskButtons.size());
                 taskIndex++) {
                TaskButtonInfo task = taskButtons.get(taskIndex);
                RectF bounds = new RectF(x, dp(3), x + btnW, h - dp(3));
                capturedTaskBounds.add(bounds);
                drawTaskButtonBg(canvas, bounds, task);
                paint.setAlpha(task.minimized ? 150 : 255);
                float iconSide = Math.min(btnH - dp(8), showNames ? btnH - dp(8) : btnW - dp(14));
                float iconLeft = showNames ? bounds.left + dp(6) : bounds.centerX() - iconSide / 2f;
                float iconTop = (h - iconSide) / 2f;
                RectF iconRect = new RectF(iconLeft, iconTop, iconLeft + iconSide, iconTop + iconSide);
                if (task.icon != null) {
                    paint.setFilterBitmap(true);
                    int bw = task.icon.getWidth();
                    int bh = task.icon.getHeight();
                    if (bw > 0 && bh > 0) {
                        float scale = Math.min(iconRect.width() / bw, iconRect.height() / bh);
                        float dw = bw * scale, dh = bh * scale;
                        RectF dst = new RectF(iconRect.centerX() - dw / 2f,
                            iconRect.centerY() - dh / 2f,
                            iconRect.centerX() + dw / 2f,
                            iconRect.centerY() + dh / 2f);
                        canvas.drawBitmap(task.icon, null, dst, paint);
                    }
                    paint.setFilterBitmap(false);
                }
                else {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(style == Style.CLASSIC ? 0xFFDFDFDF : 0xFF3D6DB5);
                    canvas.drawRoundRect(iconRect, dp(3), dp(3), paint);
                    paint.setColor(style == Style.CLASSIC ? 0xFF000000 : 0xFFFFFFFF);
                    paint.setTextAlign(Paint.Align.CENTER);
                    paint.setTypeface(Typeface.DEFAULT_BOLD);
                    paint.setTextSize(sp(10));
                    String letter = task.title.isEmpty() ? "?" : task.title.substring(0, 1).toUpperCase(Locale.ROOT);
                    canvas.drawText(letter, iconRect.centerX(), iconRect.centerY() + dp(4), paint);
                    paint.setTextAlign(Paint.Align.LEFT);
                    paint.setTypeface(Typeface.DEFAULT);
                }
                if (showNames) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(textColor);
                    paint.setTextSize(sp(10));
                    String label = ellipsize(task.title, bounds.right - iconRect.right - dp(10));
                    canvas.drawText(label, iconRect.right + dp(5), h * 0.63f, paint);
                }
                paint.setAlpha(255);
                x += btnW + gap;
            }
            if (hasHidden && visible > 0) {
                float chevX = left + visible * (btnW + gap);
                RectF chevron = new RectF(chevX, dp(3), chevX + btnH, h - dp(3));
                capturedOverflowBounds.set(chevron);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(style == Style.CLASSIC ? 0xFFC0C0C0
                    : (light11 ? 0xFFDFDFDF : 0x33FFFFFF));
                canvas.drawRoundRect(chevron, dp(3), dp(3), paint);
                paint.setColor(style == Style.CLASSIC ? 0xFF000000
                    : (light11 ? 0xFF1B1B1B : 0xFFFFFFFF));
                paint.setTextAlign(Paint.Align.CENTER);
                paint.setTypeface(Typeface.DEFAULT_BOLD);
                paint.setTextSize(sp(14));
                canvas.drawText("«", chevron.centerX(), h * 0.66f, paint);
                paint.setTextAlign(Paint.Align.LEFT);
                paint.setTypeface(Typeface.DEFAULT);
            }
            paint.setStyle(Paint.Style.FILL);
        }

        private void drawTaskButtonBg(Canvas canvas, RectF bounds, TaskButtonInfo task) {
            paint.setStyle(Paint.Style.FILL);
            switch (style) {
                case CLASSIC:
                    paint.setColor(task.active ? 0xFFD6D6D6 : 0xFFC0C0C0);
                    canvas.drawRect(bounds, paint);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(dp(1));
                    paint.setColor(task.active ? 0xFF404040 : 0xFFFFFFFF);
                    canvas.drawLine(bounds.left, bounds.bottom, bounds.left, bounds.top, paint);
                    canvas.drawLine(bounds.left, bounds.top, bounds.right, bounds.top, paint);
                    paint.setColor(task.active ? 0xFFFFFFFF : 0xFF404040);
                    canvas.drawLine(bounds.right, bounds.top, bounds.right, bounds.bottom, paint);
                    canvas.drawLine(bounds.left, bounds.bottom, bounds.right, bounds.bottom, paint);
                    break;
                case XP:
                    if (task.active) {
                        paint.setColor(0xFF3C81F3);
                    }
                    else {
                        paint.setColor(0xFF245EDB);
                    }
                    canvas.drawRoundRect(bounds, dp(3), dp(3), paint);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setColor(task.active ? 0x99FFFFFF : 0x66FFFFFF);
                    canvas.drawRoundRect(bounds, dp(3), dp(3), paint);
                    break;
                case WIN11: {
                    boolean light = isLight11();
                    if (task.active) {
                        paint.setColor(light ? 0x1F000000 : 0x33FFFFFF);
                        canvas.drawRoundRect(bounds, dp(4), dp(4), paint);
                        float uw = bounds.width() * 0.4f;
                        paint.setColor(0xFF4CC2FF);
                        canvas.drawRoundRect(bounds.centerX() - uw / 2f, bounds.bottom - dp(2),
                            bounds.centerX() + uw / 2f, bounds.bottom, dp(1), dp(1), paint);
                    }
                    break;
                }
                case AERO:
                    if (task.active) {
                        paint.setColor(0x33FFFFFF);
                        canvas.drawRoundRect(bounds, dp(3), dp(3), paint);
                        paint.setStyle(Paint.Style.STROKE);
                        paint.setColor(0x66FFFFFF);
                        canvas.drawRoundRect(bounds, dp(3), dp(3), paint);
                        paint.setStyle(Paint.Style.FILL);
                        paint.setColor(0xFF7ED0FF);
                        canvas.drawRect(bounds.left, bounds.bottom - dp(2), bounds.right, bounds.bottom, paint);
                    }
                    break;
                case WIN8:
                    if (task.active) {
                        paint.setColor(0xFF2E2E2E);
                        canvas.drawRect(bounds, paint);
                        paint.setColor(0xFF8A8A8A);
                        canvas.drawRect(bounds.left, bounds.bottom - dp(2), bounds.right, bounds.bottom, paint);
                    }
                    break;
                case WIN10:
                default:
                    if (task.active) {
                        paint.setColor(0xFF2A2D34);
                        canvas.drawRect(bounds, paint);
                        paint.setColor(0xFFFFFFFF);
                        canvas.drawRect(bounds.left, bounds.bottom - dp(2), bounds.right, bounds.bottom, paint);
                    }
                    break;
            }
            paint.setStyle(Paint.Style.FILL);
        }

        private String ellipsize(String text, float maxWidth) {
            if (text == null || maxWidth <= 0 || paint.measureText(text) <= maxWidth) return text == null ? "" : text;
            while (!text.isEmpty() && paint.measureText(text + "…") > maxWidth) {
                text = text.substring(0, text.length() - 1);
            }
            return text + "…";
        }

        // ---- bars per version --------------------------------------------

        private void drawClassicBar(Canvas canvas, float w, float h) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFC0C0C0);
            canvas.drawRect(0, 0, w, h, paint);
            paint.setColor(0xFFFFFFFF);
            canvas.drawRect(0, 0, w, dp(1.5f), paint);
            paint.setColor(0xFF808080);
            canvas.drawRect(0, h - dp(1), w, h, paint);

            float bw = dp(82);
            startBounds.set(dp(2), dp(2.5f), bw, h - dp(2.5f));
            paint.setColor(panelVisible ? 0xFFD0D0D0 : 0xFFC0C0C0);
            canvas.drawRect(startBounds, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.5f));
            paint.setColor(panelVisible ? 0xFF404040 : 0xFFFFFFFF);
            canvas.drawLine(startBounds.left, startBounds.bottom, startBounds.left, startBounds.top, paint);
            canvas.drawLine(startBounds.left, startBounds.top, startBounds.right, startBounds.top, paint);
            paint.setColor(panelVisible ? 0xFFFFFFFF : 0xFF404040);
            canvas.drawLine(startBounds.right, startBounds.top, startBounds.right, startBounds.bottom, paint);
            canvas.drawLine(startBounds.left, startBounds.bottom, startBounds.right, startBounds.bottom, paint);
            paint.setStyle(Paint.Style.FILL);
            drawWindowsLogo(canvas, startBounds.left + dp(6), (h - dp(15)) / 2f, dp(15));
            paint.setColor(0xFF000000);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextSize(sp(11));
            canvas.drawText("Start", startBounds.left + dp(24), h * 0.69f, paint);
            paint.setTypeface(Typeface.DEFAULT);

            float trayEdge = trayLeftEdge(w);
            drawTaskButtons(canvas, w, h, startBounds.right + dp(3), trayEdge - dp(2));

            // Recessed tray
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(0xFF808080);
            canvas.drawLine(trayEdge, dp(2), trayEdge, h - dp(2), paint);
            canvas.drawLine(trayEdge, dp(2), w, dp(2), paint);
            paint.setColor(0xFFFFFFFF);
            canvas.drawLine(trayEdge + dp(1), dp(2), trayEdge + dp(1), h, paint);
            paint.setStyle(Paint.Style.FILL);
            drawSystemTray(canvas, w, h, 0xFF000000, 0xFFC0C0C0);
        }

        private void drawXpBar(Canvas canvas, float w, float h) {
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{0xFF4A8BF0, 0xFF245EDB, 0xFF1941A5},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
            // Luna glossy taskbar strip
            paint.setColor(0x33FFFFFF);
            canvas.drawRect(0, 0, w, h * 0.22f, paint);
            paint.setColor(0x66FFFFFF);
            canvas.drawRect(0, 0, w, dp(1.2f), paint);
            paint.setColor(0x33000000);
            canvas.drawRect(0, h - dp(1), w, h, paint);

            // Green Start pill
            float bw = dp(98);
            startBounds.set(0, 0, bw, h);
            Path pill = new Path();
            pill.moveTo(0, 0);
            pill.lineTo(bw - dp(15), 0);
            pill.quadTo(bw, 0, bw, h * 0.25f);
            pill.lineTo(bw, h * 0.75f);
            pill.quadTo(bw, h, bw - dp(15), h);
            pill.lineTo(0, h);
            pill.close();
            // Authentic Windows XP Luna green Start button. Reset alpha so
            // the green shader is not blended into the blue taskbar.
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(255);
            paint.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{0xFF7BD66C, 0xFF3F9F42, 0xFF226E2A},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawPath(pill, paint);
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x33FFFFFF);
            canvas.drawRect(0, 0, bw - dp(16), h * 0.20f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(0x88FFFFFF);
            canvas.drawPath(pill, paint);
            paint.setStyle(Paint.Style.FILL);
            drawWindowsLogo(canvas, dp(10), (h - dp(15)) / 2f, dp(15));
            paint.setColor(0x66000000);
            paint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC));
            paint.setTextSize(sp(13));
            canvas.drawText("start", dp(30), h * 0.71f, paint);
            paint.setColor(0xFFFFFFFF);
            canvas.drawText("start", dp(29), h * 0.70f, paint);
            paint.setTypeface(Typeface.DEFAULT);

            float trayEdge = trayLeftEdge(w);
            drawTaskButtons(canvas, w, h, startBounds.right - dp(2), trayEdge - dp(3));

            // Notification area
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(255);
            paint.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{0xFF20A3F5, 0xFF0D6AB8}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(trayEdge, 0, w, h, paint);
            paint.setShader(null);
            paint.setColor(0x44FFFFFF);
            canvas.drawRect(trayEdge, 0, w, h * 0.22f, paint);
            paint.setColor(0x88FFFFFF);
            canvas.drawRect(trayEdge, 0, trayEdge + dp(1.5f), h, paint);
            drawSystemTray(canvas, w, h, 0xFFFFFFFF, 0xFF0D6AB8);
        }

        private void drawAeroBar(Canvas canvas, float w, float h) {
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{0xF0202020, 0xD8101010, 0xF0161616},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
            paint.setColor(0x59FFFFFF);
            canvas.drawRect(0, 0, w, dp(1), paint);
            paint.setColor(0x33000000);
            canvas.drawRect(0, h - dp(1), w, h, paint);

            // Aero glass orb
            float r = h * 0.38f;
            float cx = r + dp(6);
            float cy = h / 2f;
            startBounds.set(cx - r, cy - r, cx + r, cy + r);
            paint.setAlpha(255);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(null);
            paint.setShader(new RadialGradient(cx, cy - r * 0.30f, r * 1.35f,
                new int[]{0xFF9BD7FF, 0xFF3E93E4, 0xFF15549B, 0xFF092B55},
                new float[]{0f, 0.38f, 0.76f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, r, paint);
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(0xCCFFFFFF);
            canvas.drawCircle(cx, cy, r - dp(0.5f), paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x2EFFFFFF);
            canvas.drawOval(new RectF(cx - r * 0.66f, cy - r * 0.86f,
                cx + r * 0.66f, cy - r * 0.24f), paint);
            // Larger, fully opaque flag so the Start orb logo stays clear.
            float flagSize = r * 1.30f;
            drawWindowsLogo(canvas, cx - flagSize / 2f, cy - flagSize / 2f + dp(0.5f), flagSize);

            float trayEdge = trayLeftEdge(w);
            drawTaskButtons(canvas, w, h, cx + r + dp(8), trayEdge - dp(2));
            drawSystemTray(canvas, w, h, 0xFFFFFFFF, 0xFF141414);
        }

        private void drawWin10Bar(Canvas canvas, float w, float h) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF1F1F1F);
            canvas.drawRect(0, 0, w, h, paint);
            paint.setColor(0xFF2F2F2F);
            canvas.drawRect(0, 0, w, dp(1), paint);
            float bw = dp(48);
            startBounds.set(0, 0, bw, h);
            if (panelVisible) {
                paint.setColor(0xFF2A2D34);
                canvas.drawRect(startBounds, paint);
                paint.setColor(0xFF76B9ED);
                canvas.drawRect(0, h - dp(2), bw, h, paint);
            }
            drawWindowsLogo(canvas, (bw - dp(16)) / 2f, (h - dp(16)) / 2f, dp(16));

            // Search box (Win10 style): opens the panel's live search field.
            // Shrink it on low resolutions so running-app buttons keep their
            // space instead of being pushed off the bar.
            float trayEdge = trayLeftEdge(w);
            float searchLeft = bw + dp(6);
            float btnH = h - dp(6);
            float btnGap = dp(4);
            float taskReserve = taskButtons.isEmpty() ? 0f
                : dp(2) + 2f * (btnH + btnGap);
            float availableForSearch = trayEdge - dp(6) - taskReserve - searchLeft;
            float minSearchW = dp(56);
            float searchW = Math.min(dp(190), Math.max(minSearchW, availableForSearch));
            if (searchW > availableForSearch) {
                searchW = Math.max(0f, Math.min(minSearchW,
                    trayEdge - dp(2) - searchLeft - dp(4)));
            }
            float searchRight = searchLeft + Math.max(0f, searchW);
            searchBounds.set(searchLeft, dp(5), searchRight, h - dp(5));
            paint.setColor(0xFF333333);
            if (searchRight > searchLeft) canvas.drawRect(searchBounds, paint);
            paint.setColor(0xFF767676);
            if (searchRight > searchLeft) {
                canvas.drawRect(searchLeft, h - dp(5), searchRight, h - dp(4), paint);
            }
            drawSearchGlyph(canvas, searchLeft + dp(9), (h - dp(11)) / 2f, dp(11), 0xFFB5B5B5);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFB5B5B5);
            paint.setTextSize(sp(10.5f));
            if (searchRight - searchLeft > dp(40)) {
                canvas.drawText(ellipsize("Search", searchRight - searchLeft - dp(30)),
                    searchLeft + dp(25), h * 0.64f, paint);
            }

            drawTaskButtons(canvas, w, h, searchRight + dp(6), trayEdge - dp(2));
            drawSystemTray(canvas, w, h, 0xFFFFFFFF, 0xFF1F1F1F);
        }

        private void drawWin8Bar(Canvas canvas, float w, float h) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF1D1D1D);
            canvas.drawRect(0, 0, w, h, paint);
            paint.setColor(0xFF2D2D2D);
            canvas.drawRect(0, 0, w, dp(1), paint);
            float bw = dp(48);
            startBounds.set(0, 0, bw, h);
            if (panelVisible) {
                paint.setColor(0xFF2E2E2E);
                canvas.drawRect(startBounds, paint);
            }
            drawWindowsLogo(canvas, (bw - dp(17)) / 2f, (h - dp(17)) / 2f, dp(17));
            float trayEdge = trayLeftEdge(w);
            drawTaskButtons(canvas, w, h, bw + dp(6), trayEdge - dp(2));
            drawSystemTray(canvas, w, h, 0xFFFFFFFF, 0xFF1D1D1D);
        }

        private void drawWin11Bar(Canvas canvas, float w, float h) {
            boolean light = isLight11();
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{light ? 0xFFF3F3F3 : 0xFF202020, light ? 0xFFE8E8E8 : 0xFF2A2A2A},
                null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
            paint.setColor(light ? 0xFFD8D8D8 : 0xFF3A3A3A);
            canvas.drawRect(0, 0, w, dp(1), paint);

            float trayEdge = trayLeftEdge(w);
            float btn = Math.min(dp(40), h - dp(5));
            float searchH = Math.min(dp(32), h - dp(8));
            float gap = dp(6);
            float maxSearchW = Math.min(dp(150), Math.max(dp(80), w * 0.17f));
            float minSearchW = dp(56);
            float clusterNoSearch = btn * 2f + gap * 2f;
            float taskReserve = taskButtons.isEmpty() ? 0f
                : dp(4) + 2f * (btn + gap);
            // Keep the centered cluster at normal resolutions, but shrink the
            // search pill and shift the cluster left when a low resolution
            // leaves no room for running-app buttons.
            float maxClusterRight = Math.max(clusterNoSearch + minSearchW,
                trayEdge - dp(2) - taskReserve);
            float maxSearchForSpace = maxClusterRight - dp(4) - clusterNoSearch;
            float searchW = Math.min(maxSearchW, Math.max(minSearchW, maxSearchForSpace));
            float clusterW = clusterNoSearch + searchW;
            float left = (w - clusterW) / 2f;
            if (left + clusterW > maxClusterRight) {
                left = Math.max(0f, maxClusterRight - clusterW);
            }
            startBounds.set(left, (h - btn) / 2f, left + btn, (h + btn) / 2f);
            float searchLeft = left + btn + gap;
            float searchTop = (h - searchH) / 2f;
            searchBounds.set(searchLeft, searchTop, searchLeft + searchW, searchTop + searchH);
            if (panelVisible) {
                paint.setColor(light ? 0xFFE0E0E0 : 0xFF383838);
                canvas.drawRoundRect(startBounds, dp(6), dp(6), paint);
            }
            float logoSize = btn * 0.52f;
            drawWindowsLogo(canvas, left + (btn - logoSize) / 2f,
                (h - logoSize) / 2f, logoSize);
            int iconColor = light ? 0xFF1B1B1B : 0xFFFFFFFF;
            // Centered Windows 11 search pill.
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(null);
            paint.setColor(light ? 0xFFFFFFFF : 0x33FFFFFF);
            canvas.drawRoundRect(searchBounds, searchH / 2f, searchH / 2f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(light ? 0xFFD0D0D0 : 0x33FFFFFF);
            canvas.drawRoundRect(searchBounds, searchH / 2f, searchH / 2f, paint);
            paint.setStyle(Paint.Style.FILL);
            float searchIconSize = searchH * 0.46f;
            drawSearchGlyph(canvas, searchLeft + dp(10), (h - searchIconSize) / 2f,
                searchIconSize, iconColor);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(iconColor);
            paint.setTypeface(Typeface.DEFAULT);
            paint.setTextSize(sp(10.5f));
            paint.setTextAlign(Paint.Align.LEFT);
            float searchTextRoom = searchW - searchIconSize - dp(24);
            if (searchTextRoom > dp(18)) {
                canvas.drawText(ellipsize("Search", searchTextRoom),
                    searchLeft + dp(10) + searchIconSize + dp(7), h * 0.63f, paint);
            }
            float taskLeft = searchLeft + searchW + gap;
            float taskIconSize = btn * 0.52f;
            drawTaskViewIcon(canvas, taskLeft + (btn - taskIconSize) / 2f,
                (h - taskIconSize) / 2f, taskIconSize, iconColor);
            drawTaskButtons(canvas, w, h, left + clusterW + dp(8), trayEdge - dp(2));
            drawSystemTray(canvas, w, h, iconColor,
                light ? 0xFFF3F3F3 : 0xFF202020);
        }

        private void drawSearchGlyph(Canvas canvas, float left, float top, float size, int color) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(dp(1.5f), size * 0.11f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(color);
            float r = size * 0.34f;
            canvas.drawCircle(left + r, top + r, r, paint);
            canvas.drawLine(left + r * 1.65f, top + r * 1.65f,
                left + size * 0.96f, top + size * 0.96f, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setStrokeCap(Paint.Cap.BUTT);
        }

        private void drawTaskViewIcon(Canvas canvas, float left, float top, float size, int color) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            float back = size * 0.62f;
            canvas.drawRoundRect(left + size * 0.38f, top, left + size * 0.38f + back,
                top + back, dp(2), dp(2), paint);
            canvas.drawRoundRect(left, top + size * 0.38f, left + back,
                top + size * 0.38f + back, dp(2), dp(2), paint);
        }
    }
}
