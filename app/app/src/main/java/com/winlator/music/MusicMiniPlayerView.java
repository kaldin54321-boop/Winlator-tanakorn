package com.winlator.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.preference.PreferenceManager;

import com.winlator.R;
import com.winlator.core.UnitUtils;
import com.winlator.math.Mathf;

/**
 * Small floating circle shown when the player is minimized without the
 * Quick HUD owning it. It keeps spinning while audio plays and freezes on
 * pause; tapping it brings the full player back.
 */
public class MusicMiniPlayerView extends FrameLayout {
    private static final long HIDE_HOLD_MS = 3000;
    private static final long IDLE_FADE_MS = 6000;
    private static final float IDLE_ALPHA = 0.35f;

    private final ImageView coverView;
    private final SharedPreferences preferences;
    private final Handler longPressHandler = new Handler(Looper.getMainLooper());
    private final Handler idleHandler = new Handler(Looper.getMainLooper());
    private final Runnable idleFadeRunnable = () -> {
        if (getVisibility() == VISIBLE) {
            animate().alpha(IDLE_ALPHA).setDuration(250).start();
        }
    };
    private Runnable openCallback;
    private Runnable hideCallback;
    private Runnable longPressRunnable;
    private boolean longPressTriggered;
    private final DiscSpinner spinner;
    private String coverKey;
    private boolean playing;
    private boolean spinEnabled = true;

    private boolean restoreSavedPosition = true;
    private float lastX;
    private float lastY;
    private float initialX;
    private float initialY;
    private float initialTouchX;
    private float initialTouchY;
    private boolean dragging;

    public MusicMiniPlayerView(Context context) {
        super(context);
        preferences = PreferenceManager.getDefaultSharedPreferences(context);
        LayoutInflater.from(context).inflate(R.layout.music_mini_player_view, this, true);
        coverView = findViewById(R.id.IVMiniCover);
        spinner = new DiscSpinner(coverView);
        setClickable(true);
        setFocusable(true);
    }

    public void setOpenCallback(Runnable openCallback) {
        this.openCallback = openCallback;
    }

    public void setHideCallback(Runnable hideCallback) {
        this.hideCallback = hideCallback;
    }

    public void update(Bitmap cover, boolean playing, String key) {
        this.playing = playing;

        boolean changed = key == null ? coverKey != null : !key.equals(coverKey);
        if (changed) {
            coverKey = key;
            if (cover != null) coverView.setImageBitmap(cover);
            else coverView.setImageResource(MusicArtwork.getDefaultDiscCoverResource());
            spinner.reset();
        }

        spinner.setSpinning(playing && spinEnabled && getVisibility() == VISIBLE);
    }

    public void setSpinEnabled(boolean enabled) {
        spinEnabled = enabled;
        spinner.setSpinning(playing && spinEnabled && getVisibility() == VISIBLE);
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);
        if (spinner != null) {
            spinner.setSpinning(playing && spinEnabled && visibility == VISIBLE);
        }
        if (visibility == VISIBLE) {
            animate().cancel();
            setAlpha(1f);
            scheduleIdleFade();
        }
        else {
            cancelIdleFade();
        }
    }

    private void scheduleIdleFade() {
        cancelIdleFade();
        if (getVisibility() == VISIBLE) {
            idleHandler.postDelayed(idleFadeRunnable, IDLE_FADE_MS);
        }
    }

    private void cancelIdleFade() {
        idleHandler.removeCallbacks(idleFadeRunnable);
    }

    private void makeOpaque() {
        cancelIdleFade();
        animate().cancel();
        setAlpha(1f);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (!restoreSavedPosition) return;
        restoreSavedPosition = false;
        float x = 1e6f;
        float y = 1e6f;
        String saved = preferences.getString("music_mini_layout", null);
        if (saved != null) {
            try {
                String[] parts = saved.split("\\|");
                x = Float.parseFloat(parts[0]);
                y = Float.parseFloat(parts[1]);
            }
            catch (Exception ignored) {}
        }
        moveTo(x, y);
    }

    private void moveTo(float x, float y) {
        ViewGroup parent = (ViewGroup)getParent();
        if (parent == null) return;
        int padding = (int)UnitUtils.dpToPx(8);
        int width = getWidth();
        int height = getHeight();
        if (width == 0 || height == 0) {
            final float pendingX = x;
            final float pendingY = y;
            post(() -> moveTo(pendingX, pendingY));
            return;
        }
        x = Mathf.clamp(x, padding, Math.max(padding, parent.getWidth() - padding - width));
        y = Mathf.clamp(y, padding, Math.max(padding, parent.getHeight() - padding - height));
        setX(x);
        setY(y);
        lastX = x;
        lastY = y;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                makeOpaque();
                initialX = getX();
                initialY = getY();
                initialTouchX = event.getRawX();
                initialTouchY = event.getRawY();
                dragging = false;
                longPressTriggered = false;
                scheduleHide();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (longPressTriggered) return true;
                float dx = event.getRawX() - initialTouchX;
                float dy = event.getRawY() - initialTouchY;
                if (Math.hypot(dx, dy) > 8) {
                    cancelHide();
                    dragging = true;
                }
                if (dragging) {
                    moveTo(initialX + dx, initialY + dy);
                    return true;
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                cancelHide();
                if (longPressTriggered) {
                    longPressTriggered = false;
                    return true;
                }
                if (dragging) {
                    dragging = false;
                    preferences.edit()
                        .putString("music_mini_layout", ((int)lastX) + "|" + ((int)lastY))
                        .apply();
                }
                else if (event.getAction() == MotionEvent.ACTION_UP) {
                    performClick();
                    if (openCallback != null) openCallback.run();
                }
                scheduleIdleFade();
                return true;
        }
        return super.onTouchEvent(event);
    }

    private void scheduleHide() {
        cancelHide();
        longPressRunnable = () -> {
            longPressTriggered = true;
            if (hideCallback != null) hideCallback.run();
        };
        longPressHandler.postDelayed(longPressRunnable, HIDE_HOLD_MS);
    }

    private void cancelHide() {
        if (longPressRunnable != null) {
            longPressHandler.removeCallbacks(longPressRunnable);
            longPressRunnable = null;
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (getVisibility() == VISIBLE) {
            setAlpha(1f);
            scheduleIdleFade();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelHide();
        cancelIdleFade();
        spinner.release();
        super.onDetachedFromWindow();
    }
}
