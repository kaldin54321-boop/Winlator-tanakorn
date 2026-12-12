package com.winlator.xenvironment.components;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.winlator.R;
import com.winlator.container.Container;
import com.winlator.core.AppUtils;
import com.winlator.core.GuestMemory;
import com.winlator.xenvironment.EnvironmentComponent;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Soft watchdog around the Wine/box64 guest tree. Android does not let the app
 * write its own memory cgroup on the devices this build targets, so the limit is
 * enforced by measuring guest PSS and closing the session through the regular
 * exit path when it stays over the configured ceiling.
 */
public class RamLimiterComponent extends EnvironmentComponent {
    private static final String TAG = "RamLimiter";
    public static final int MIN_LIMIT_MB = 512;
    public static final int DEFAULT_LIMIT_MB = 4096;
    private static final int CHECK_INTERVAL_MS = 1000;
    private static final int CONSECUTIVE_BREACHES = 2;
    private static final long STARTUP_GRACE_MS = 10000;

    private final Container container;
    private final Runnable onLimitExceeded;
    private ScheduledExecutorService executor;
    private volatile boolean triggered = false;
    private long startedAt = 0;
    private int breachCount = 0;
    private int sampleCount = 0;
    private int limitMb = DEFAULT_LIMIT_MB;

    public RamLimiterComponent(Container container, Runnable onLimitExceeded) {
        this.container = container;
        this.onLimitExceeded = onLimitExceeded;
    }

    public static int getPhysicalRamMb() {
        long total = GuestMemory.readPhysicalRamBytes();
        return total > 0 ? (int)(total / GuestMemory.MB) : 0;
    }

    public static int clampLimitMb(int limitMb) {
        int physicalMb = getPhysicalRamMb();
        int max = physicalMb > 0 ? Math.max(MIN_LIMIT_MB, physicalMb) : DEFAULT_LIMIT_MB;
        return Math.max(MIN_LIMIT_MB, Math.min(limitMb, max));
    }

    @Override
    public void start() {
        if (!container.isRamLimiterEnabled()) return;

        limitMb = clampLimitMb(container.getRamLimiterLimitMB());
        startedAt = System.currentTimeMillis();
        executor = Executors.newSingleThreadScheduledExecutor();
        executor.scheduleWithFixedDelay(this::checkMemory, CHECK_INTERVAL_MS, CHECK_INTERVAL_MS, TimeUnit.MILLISECONDS);
        Log.i(TAG, "RAM Limiter started: "+limitMb+"MB (physical RAM only, swap excluded)");
    }

    @Override
    public void stop() {
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    private void checkMemory() {
        if (triggered) return;
        if (System.currentTimeMillis() - startedAt < STARTUP_GRACE_MS) return;

        long limitBytes = (long)limitMb * GuestMemory.MB;
        long usedBytes = GuestMemory.getGuestPssBytes();
        if (usedBytes <= 0) return;

        long usedMb = usedBytes / GuestMemory.MB;

        if (usedBytes <= limitBytes) {
            breachCount = 0;
            if ((++sampleCount % 10) == 0) {
                Log.d(TAG, "Guest PSS "+usedMb+"MB / limit "+limitMb+"MB");
            }
            return;
        }

        breachCount++;
        Log.w(TAG, "Guest PSS "+usedMb+"MB over limit "+limitMb+"MB ("+breachCount+"/"+CONSECUTIVE_BREACHES+")");
        if (breachCount < CONSECUTIVE_BREACHES) return;

        triggered = true;
        logGuestProcesses();
        closeSession(usedMb);
    }

    private void logGuestProcesses() {
        try {
            List<GuestMemory.ProcessStats> processes = GuestMemory.readGuestProcesses();
            for (GuestMemory.ProcessStats stats : processes) {
                Log.w(TAG, "  "+stats.pid+" "+stats.name+" pss="+(stats.pss / GuestMemory.MB)+"MB rss="+(stats.rss / GuestMemory.MB)+"MB");
            }
        }
        catch (Exception ignored) {}
    }

    private void closeSession(long usedMb) {
        Context context = environment.getContext();
        Log.e(TAG, "RAM limit exceeded ("+usedMb+"MB > "+limitMb+"MB), closing the guest session.");

        AppUtils.showToast(context, context.getString(R.string.ram_limiter_exceeded, usedMb, limitMb), android.widget.Toast.LENGTH_LONG);
        new Handler(Looper.getMainLooper()).post(onLimitExceeded);
    }
}
