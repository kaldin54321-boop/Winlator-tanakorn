package com.winlator.music;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;

/**
 * Low-cost rotation driver for the minimized CD covers. A normal
 * ObjectAnimator runs at display refresh rate (often 60-120 fps); the
 * CD turns slowly, so 20 fps is visually sufficient and leaves far more
 * CPU for the game renderer when the device is under load.
 */
public final class DiscSpinner {
    private static final long FRAME_DELAY_MS = 50;
    private static final long ROTATION_MS = 9000;

    private final View target;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean spinning;
    private long startTime;
    private float startAngle;

    private final Runnable frame = new Runnable() {
        @Override
        public void run() {
            if (!spinning) return;
            long elapsed = SystemClock.uptimeMillis() - startTime;
            float angle = (startAngle + (elapsed % ROTATION_MS) * 360f / ROTATION_MS) % 360f;
            target.setRotation(angle);
            handler.postDelayed(this, FRAME_DELAY_MS);
        }
    };

    public DiscSpinner(View target) {
        this.target = target;
    }

    public void setSpinning(boolean spinning) {
        if (this.spinning == spinning) return;
        this.spinning = spinning;
        if (spinning) {
            startTime = SystemClock.uptimeMillis();
            startAngle = target.getRotation();
            handler.post(frame);
        }
        else {
            handler.removeCallbacks(frame);
        }
    }

    public void reset() {
        setSpinning(false);
        target.setRotation(0f);
    }

    public void release() {
        setSpinning(false);
        handler.removeCallbacksAndMessages(null);
    }
}
