package com.winlator.widget;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;

import com.winlator.R;
import com.winlator.XServerDisplayActivity;
import com.winlator.core.AppUtils;
import com.winlator.core.UnitUtils;
import com.winlator.music.DiscSpinner;

public class QuickHUDView extends FrameLayout {
    private static final long MUSIC_IDLE_FADE_MS = 6000;
    private static final float MUSIC_IDLE_ALPHA = 0.35f;

    private XServerDisplayActivity activity;
    private View floatingBar;
    private ImageButton ballButton;
    private DiscSpinner ballSpinner;
    private String musicCoverKey;
    private boolean musicPlaying;
    private boolean musicCoverActive;
    private boolean musicSpinEnabled = true;
    private final Handler musicIdleHandler = new Handler(Looper.getMainLooper());
    private Runnable musicIdleFadeRunnable;
    private float initialX;
    private float initialY;
    private float initialTouchX;
    private float initialTouchY;
    private boolean isDragging;

    public QuickHUDView(Context context) {
        this(context, null);
    }

    public QuickHUDView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public QuickHUDView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);

        if (context instanceof XServerDisplayActivity) {
            this.activity = (XServerDisplayActivity) context;
        }

        View view = LayoutInflater.from(context).inflate(R.layout.quick_hud_view, this, true);
        floatingBar = view.findViewById(R.id.LLFloatingBar);
        ballButton = view.findViewById(R.id.IBBall);
        ballSpinner = new DiscSpinner(ballButton);

        ballButton.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    makeMusicCoverOpaque();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    scheduleMusicIdleFade();
                    break;
            }
            return false;
        });

        view.findViewById(R.id.IBKeyboard).setOnClickListener(v -> {
            if (activity != null) AppUtils.showKeyboard(activity);
        });

        view.findViewById(R.id.IBMusic).setOnClickListener(v -> {
            if (activity != null) activity.showMusicPlayer(true);
        });

        view.findViewById(R.id.IBInputControls).setOnClickListener(v -> {
            if (activity != null) activity.showInputControlsDialog();
        });

        view.findViewById(R.id.IBExit).setOnClickListener(v -> {
            if (activity != null) activity.exit();
        });

        ballButton.setOnClickListener(v -> {
            if (floatingBar.getVisibility() == VISIBLE) {
                floatingBar.setVisibility(GONE);
            } else {
                floatingBar.setVisibility(VISIBLE);
            }
        });
    }

    public void updateMusicCover(Bitmap cover, boolean playing, boolean active, String key) {
        if (!active || key == null) {
            clearMusicCover();
            return;
        }

        musicPlaying = playing;
        boolean wasActive = musicCoverActive;
        musicCoverActive = true;

        boolean changed = !key.equals(musicCoverKey);
        if (changed) {
            musicCoverKey = key;
            if (cover != null) ballButton.setImageBitmap(cover);
            else ballButton.setImageResource(R.drawable.music_default_disc);
            int padding = (int)UnitUtils.dpToPx(3);
            ballButton.setPadding(padding, padding, padding, padding);
            ballSpinner.reset();
        }

        if (!wasActive) {
            makeMusicCoverOpaque();
            scheduleMusicIdleFade();
        }
        ballSpinner.setSpinning(playing && musicSpinEnabled);
    }

    public void setMusicSpinEnabled(boolean enabled) {
        musicSpinEnabled = enabled;
        ballSpinner.setSpinning(musicPlaying && musicSpinEnabled);
    }

    public void clearMusicCover() {
        musicCoverKey = null;
        musicPlaying = false;
        musicCoverActive = false;
        cancelMusicIdleFade();
        ballButton.animate().cancel();
        ballButton.setAlpha(1f);
        ballSpinner.reset();
        ballButton.setImageDrawable(null);
        ballButton.setPadding(0, 0, 0, 0);
    }

    private void scheduleMusicIdleFade() {
        cancelMusicIdleFade();
        if (!musicCoverActive) return;
        musicIdleFadeRunnable = () -> {
            if (musicCoverActive) {
                ballButton.animate().alpha(MUSIC_IDLE_ALPHA).setDuration(250).start();
            }
        };
        musicIdleHandler.postDelayed(musicIdleFadeRunnable, MUSIC_IDLE_FADE_MS);
    }

    private void cancelMusicIdleFade() {
        if (musicIdleFadeRunnable != null) {
            musicIdleHandler.removeCallbacks(musicIdleFadeRunnable);
            musicIdleFadeRunnable = null;
        }
    }

    private void makeMusicCoverOpaque() {
        if (!musicCoverActive) return;
        cancelMusicIdleFade();
        ballButton.animate().cancel();
        ballButton.setAlpha(1f);
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelMusicIdleFade();
        if (ballSpinner != null) ballSpinner.release();
        super.onDetachedFromWindow();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        switch (ev.getAction()) {
            case MotionEvent.ACTION_DOWN:
                initialX = getX();
                initialY = getY();
                initialTouchX = ev.getRawX();
                initialTouchY = ev.getRawY();
                isDragging = false;
                break;
            case MotionEvent.ACTION_MOVE:
                float dx = ev.getRawX() - initialTouchX;
                float dy = ev.getRawY() - initialTouchY;
                if (Math.hypot(dx, dy) > 8) {
                    isDragging = true;
                    return true;
                }
                break;
        }
        return super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getAction()) {
            case MotionEvent.ACTION_MOVE:
                if (isDragging) {
                    float dx = event.getRawX() - initialTouchX;
                    float dy = event.getRawY() - initialTouchY;
                    ViewGroup parent = (ViewGroup) getParent();
                    if (parent != null) {
                        int parentWidth = parent.getWidth();
                        int parentHeight = parent.getHeight();
                        int viewWidth = getWidth();
                        int viewHeight = getHeight();

                        float maxX = Math.max(0, parentWidth - viewWidth);
                        float maxY = Math.max(0, parentHeight - viewHeight);

                        setX(Math.max(0, Math.min(maxX, initialX + dx)));
                        setY(Math.max(0, Math.min(maxY, initialY + dy)));
                    }
                    return true;
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (isDragging) {
                    isDragging = false;
                    performClick();
                    return true;
                }
                break;
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
