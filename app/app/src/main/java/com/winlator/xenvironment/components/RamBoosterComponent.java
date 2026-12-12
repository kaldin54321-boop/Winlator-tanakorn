package com.winlator.xenvironment.components;

import android.app.ActivityManager;
import android.content.Context;
import android.util.Log;

import com.winlator.R;
import com.winlator.container.Container;
import com.winlator.core.AppUtils;
import com.winlator.core.GuestMemory;
import com.winlator.core.RamBooster;
import com.winlator.xenvironment.EnvironmentComponent;

import java.util.LinkedList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class RamBoosterComponent extends EnvironmentComponent {
    private static final String TAG = "RamBoosterComponent";
    private final Container container;
    private ScheduledExecutorService executor;
    private final AtomicBoolean isBoosting = new AtomicBoolean(false);
    private long lastBoostTick = 0;
    private long lastPreCrisisTick = 0;
    private int crisisStreak = 0;
    private long crisisBackoff = 0;

    private int smartCrisisThreshold = 90;
    private int smartPreCrisisThreshold = 83;
    private long lastBoostGain = 0;
    private long lastSmartCalcTime = 0;
    private boolean smartNeedHammer = false;

    private final LinkedList<Integer> usageHistory = new LinkedList<>();
    private static final int HISTORY_SIZE = 5;
    private int saturatedCounter = 0;
    private long saturationBackoff = 0;

    private static class SystemMemSnapshot {
        final long totalMem;
        final long availMem;
        final long swapTotal;
        final long swapFree;

        SystemMemSnapshot(long totalMem, long availMem, long swapTotal, long swapFree) {
            this.totalMem = totalMem;
            this.availMem = availMem;
            this.swapTotal = swapTotal;
            this.swapFree = swapFree;
        }
    }

    public RamBoosterComponent(Container container) {
        this.container = container;
    }

    private boolean isEnabled() {
        return container.isRamBoosterEnabled();
    }

    private boolean isToastEnabled() {
        return container.isRamBoosterToastEnabled();
    }

    private String getProfile() {
        return container.getRamBoosterProfile();
    }

    private int getCrisisThreshold() {
        String profile = getProfile();
        if (profile.equals("manual")) return container.getRamBoosterCrisisThreshold();

        boolean isAdreno = GuestMemory.isAdrenoGpu(environment.getContext());
        int hardCap = isAdreno ? 94 : 91;

        switch (profile) {
            case "low": return Math.min(94, hardCap);
            case "medium": return Math.min(90, hardCap);
            case "high": return Math.min(86, hardCap);
            case "aggressive": return Math.min(82, hardCap);
            case "max": return Math.min(78, hardCap);
            default: return Math.min(smartCrisisThreshold, hardCap);
        }
    }

    private int getPreCrisisThreshold() {
        String profile = getProfile();
        if (profile.equals("manual")) return container.getRamBoosterPreCrisisThreshold();

        boolean isAdreno = GuestMemory.isAdrenoGpu(environment.getContext());
        int hardCap = isAdreno ? 89 : 86;

        switch (profile) {
            case "low": return Math.min(88, hardCap);
            case "medium": return Math.min(83, hardCap);
            case "high": return Math.min(80, hardCap);
            case "aggressive": return Math.min(75, hardCap);
            case "max": return Math.min(70, hardCap);
            default: return Math.min(smartPreCrisisThreshold, hardCap);
        }
    }

    private double getCrisisIntensity() {
        return container.getRamBoosterCrisisIntensity();
    }

    private double getPreCrisisIntensity() {
        return container.getRamBoosterPreCrisisIntensity();
    }

    @Override
    public void start() {
        if (!isEnabled()) return;

        executor = Executors.newSingleThreadScheduledExecutor();
        executor.scheduleWithFixedDelay(this::checkMemory, 5, 2, TimeUnit.SECONDS);
        Log.i(TAG, "RamBooster started. Profile: " + getProfile());

        if (getProfile().equals("smart")) {
            Log.i(TAG, "Smart Auto: executing startup pre-flush to vacate background apps.");
            triggerBoost(35.0, 2000);
        }
        else {
            double initialIntensity = getProfile().equals("manual") ? getCrisisIntensity() : 35.0;
            triggerBoost(initialIntensity, -1);
        }
    }

    @Override
    public void stop() {
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    private static SystemMemSnapshot readMemInfo(Context context) {
        long total = GuestMemory.readPhysicalRamBytes();
        long avail = GuestMemory.readAvailableRamBytes();
        long swapTotal = GuestMemory.readSwapTotalBytes();
        long swapFree = GuestMemory.readSwapFreeBytes();

        if (total <= 0 || avail <= 0) {
            ActivityManager am = (ActivityManager)context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                if (total <= 0) total = mi.totalMem;
                if (avail <= 0) avail = mi.availMem;
            }
        }
        return new SystemMemSnapshot(total, avail, swapTotal, swapFree);
    }

    private void updateSmartThresholds(long totalMem) {
        long now = System.currentTimeMillis();
        if (now - lastSmartCalcTime < 60000) return;
        lastSmartCalcTime = now;

        long totalGB = totalMem / (1024 * 1024 * 1024);
        boolean isAdreno = GuestMemory.isAdrenoGpu(environment.getContext());

        if (totalGB <= 4) {
            smartCrisisThreshold = isAdreno ? 86 : 84;
            smartPreCrisisThreshold = 78;
        }
        else if (totalGB <= 8) {
            smartCrisisThreshold = isAdreno ? 90 : 86;
            smartPreCrisisThreshold = 82;
        }
        else {
            smartCrisisThreshold = isAdreno ? 93 : 89;
            smartPreCrisisThreshold = 84;
        }

        if (lastBoostGain > 0 && lastBoostGain < (300 * GuestMemory.MB)) {
            smartCrisisThreshold -= 1;
            smartPreCrisisThreshold -= 2;
            smartNeedHammer = true;
            Log.d(TAG, "Smart Auto: escalating to hammer profile for next boost.");
        }
        else {
            smartNeedHammer = false;
        }
    }

    private void checkMemory() {
        if (isBoosting.get()) return;

        Context context = environment.getContext();
        SystemMemSnapshot mem = readMemInfo(context);
        if (mem.totalMem <= 0) return;

        int currentUsage = (int)((mem.totalMem - mem.availMem) * 100 / mem.totalMem);
        long now = System.currentTimeMillis();

        usageHistory.add(currentUsage);
        if (usageHistory.size() > HISTORY_SIZE) usageHistory.removeFirst();

        boolean isSmart = getProfile().equals("smart");
        if (isSmart) updateSmartThresholds(mem.totalMem);

        if (now <= saturationBackoff) return;

        int thresholdCrisis = getCrisisThreshold();
        int preCrisisLevel = getPreCrisisThreshold();

        long gameAndAppRss = 0;
        long reclaimableBloat = 0;
        boolean gameDominates = false;
        boolean hasLargeSwapCushion = false;

        if (isSmart) {
            gameAndAppRss = GuestMemory.getAppRssBytes() + GuestMemory.getGuestRssBytes();
            long totalUsed = mem.totalMem - mem.availMem;
            long backgroundRam = Math.max(0, totalUsed - gameAndAppRss);
            long essentialOs = 700 * GuestMemory.MB;
            reclaimableBloat = Math.max(0, backgroundRam - essentialOs);
            gameDominates = (gameAndAppRss > (mem.totalMem * 0.65)) || (reclaimableBloat < 350 * GuestMemory.MB);
            hasLargeSwapCushion = (mem.swapFree > 1500 * GuestMemory.MB);
        }

        if (usageHistory.size() >= 2) {
            int recentDelta = currentUsage - usageHistory.get(usageHistory.size() - 2);
            if (recentDelta >= 3 && currentUsage > (preCrisisLevel - 8)) {
                if (isSmart && gameDominates) {
                    Log.d(TAG, "Smart Auto: spike (+"+recentDelta+"%) from game asset streaming, suppressing boost.");
                }
                else {
                    Log.i(TAG, "Rapid usage growth detected (+"+recentDelta+"%), proactively trimming background bloat.");
                    triggerBoost(30.0, 2000);
                    return;
                }
            }
        }

        if (currentUsage < thresholdCrisis) crisisStreak = 0;

        if (currentUsage >= thresholdCrisis && (now - lastBoostTick > 30000) && (now > crisisBackoff)) {
            if (isSmart && gameDominates) {
                if (hasLargeSwapCushion) {
                    Log.d(TAG, "Smart Auto: RAM is "+currentUsage+"% but game owns "+(gameAndAppRss / GuestMemory.MB)+"MB with "+(mem.swapFree / GuestMemory.MB)+"MB free swap cushion, suppressing boost.");
                    return;
                }

                boolean swapCriticallyLow = (mem.swapTotal > 0 && mem.swapFree < 400 * GuestMemory.MB);
                if (mem.availMem < 250 * GuestMemory.MB && swapCriticallyLow) {
                    Log.w(TAG, "Smart Auto: emergency survival pulse.");
                    lastBoostTick = now;
                    triggerBoost(15.0, 1200);
                    return;
                }
                else {
                    Log.d(TAG, "Smart Auto: high RAM usage owned by the game, suppressing boost.");
                    return;
                }
            }

            crisisStreak++;
            if (crisisStreak >= 2) {
                crisisBackoff = now + 120000;
                crisisStreak = 0;
                Log.w(TAG, "CRISIS 2x consecutive, backing off.");
                return;
            }

            Log.w(TAG, "CRISIS! RAM "+currentUsage+"%, triggering aggressive boost.");
            lastBoostTick = now;
            triggerBoost(getCrisisIntensity(), -1);
            return;
        }

        if (now <= crisisBackoff) return;

        if (preCrisisLevel > 0 && currentUsage >= preCrisisLevel && currentUsage < thresholdCrisis && (now - lastPreCrisisTick > 60000)) {
            if (isSmart && gameDominates) {
                Log.d(TAG, "Smart Auto: pre-crisis reached but game owns memory, suppressing trim.");
                return;
            }
            lastPreCrisisTick = now;
            lastBoostTick = now;
            Log.i(TAG, "Pre-crisis! RAM "+currentUsage+"%, triggering background trim.");
            triggerBoost(getPreCrisisIntensity(), 2500);
        }
    }

    private void triggerBoost(double percentage, int holdMsOverride) {
        if (!isBoosting.compareAndSet(false, true)) return;

        if (isToastEnabled()) {
            Context context = environment.getContext();
            String message = getProfile().equals("manual")
                ? context.getString(R.string.ram_booster_manual_pulse, percentage)
                : context.getString(R.string.ram_booster_boosting);
            AppUtils.showToast(context, message);
        }

        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                Context context = environment.getContext();
                SystemMemSnapshot mem = readMemInfo(context);
                if (mem.totalMem <= 0) return;

                long totalMem = mem.totalMem;
                long availBefore = mem.availMem;
                boolean isManual = getProfile().equals("manual");
                double floorPct = isManual ? 0.05 : (GuestMemory.isAdrenoGpu(context) ? 0.10 : 0.13);
                long safetyFloor = (long)(totalMem * floorPct);

                long targetBytes = (long)(totalMem * (percentage / 100.0));
                long maxSafe = availBefore - safetyFloor;

                if (maxSafe < (50 * GuestMemory.MB)) {
                    targetBytes = Math.min(80 * GuestMemory.MB, Math.max(25 * GuestMemory.MB, availBefore / 3));
                }
                else if (targetBytes > maxSafe) {
                    targetBytes = maxSafe;
                }

                long absoluteCap = isManual ? 6144 * GuestMemory.MB : 1536 * GuestMemory.MB;
                if (targetBytes > absoluteCap) targetBytes = absoluteCap;

                int chunkSleep = GuestMemory.isAdrenoGpu(context) ? 25 : 35;

                int holdMs;
                if (holdMsOverride > 0) {
                    holdMs = holdMsOverride;
                }
                else {
                    holdMs = (isManual || getProfile().equals("max") || (getProfile().equals("smart") && smartNeedHammer)) ? 7000 : 3500;
                }

                Log.d(TAG, "Native pressure: "+(targetBytes / GuestMemory.MB)+"MB for "+holdMs+"ms");
                RamBooster.pressure(targetBytes, chunkSleep, holdMs);

                Thread.sleep(2500);

                SystemMemSnapshot memAfter = readMemInfo(context);
                lastBoostGain = memAfter.availMem - availBefore;
                long gainMB = lastBoostGain / GuestMemory.MB;
                int currentUsage = (int)((memAfter.totalMem - memAfter.availMem) * 100 / memAfter.totalMem);

                if (gainMB > 15) {
                    saturatedCounter = 0;
                    Log.i(TAG, "Boost result: freed "+gainMB+"MB");
                    if (isToastEnabled()) AppUtils.showToast(context, context.getString(R.string.ram_booster_freed, gainMB));
                }
                else {
                    saturatedCounter++;
                    if (saturatedCounter >= 4 || (currentUsage >= 88 && saturatedCounter >= 2)) {
                        saturationBackoff = System.currentTimeMillis() + 300000;
                        if (isToastEnabled()) AppUtils.showToast(context, R.string.ram_booster_saturated);
                    }
                }
            }
            catch (Exception e) {
                Log.e(TAG, "Boost failed", e);
            }
            finally {
                isBoosting.set(false);
            }
        });
    }
}
