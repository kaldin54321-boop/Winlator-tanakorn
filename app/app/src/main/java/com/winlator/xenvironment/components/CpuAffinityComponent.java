package com.winlator.xenvironment.components;

import android.util.Log;

import com.winlator.container.Container;
import com.winlator.core.CpuAffinity;
import com.winlator.core.CpuPerformanceMode;
import com.winlator.core.GuestMemory;
import com.winlator.xenvironment.EnvironmentComponent;

import java.io.File;
import java.util.ArrayList;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Pins the whole guest (wine server, box64, wine helpers and every Windows
 * executable, including their threads) to the CPU set of the container's
 * performance mode.
 *
 * <p>The sweep keeps running for the whole session on purpose: when Wine
 * creates a thread it re-applies the process affinity it knows about (all
 * cores), which would put new threads of an otherwise pinned process back on
 * every CPU. Processes whose affinity was picked by hand in the Task Manager
 * are left alone. Manual mode is skipped entirely: its affinity lists are
 * applied per process by the existing window workarounds.
 */
public class CpuAffinityComponent extends EnvironmentComponent {
    private static final String TAG = "CpuAffinity";
    private static final long FIRST_SWEEP_MS = 500;
    private static final long SWEEP_INTERVAL_MS = 1000;

    private final Container container;
    private ScheduledExecutorService executor;

    public CpuAffinityComponent(Container container) {
        this.container = container;
    }

    @Override
    public void start() {
        CpuAffinity.clearProcessOverrides();

        String mode = container.getCpuPerformanceMode();
        if (CpuPerformanceMode.isManual(mode)) return;

        ArrayList<Integer> cpuIds = CpuPerformanceMode.resolveCpuIds(mode);
        if (cpuIds.isEmpty()) return;

        final Set<Integer> cpus = new TreeSet<>(cpuIds);
        Log.i(TAG, "Mode "+mode+": pinning guest to "+CpuPerformanceMode.describeCpuIds(cpuIds));

        executor = Executors.newSingleThreadScheduledExecutor();
        executor.scheduleWithFixedDelay(() -> sweep(cpus), FIRST_SWEEP_MS, SWEEP_INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    @Override
    public void stop() {
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    private void sweep(Set<Integer> cpus) {
        try {
            Set<Integer> target = new TreeSet<>(cpus);
            target.retainAll(CpuPerformanceMode.getAvailableCpuIds());
            if (target.isEmpty()) return;

            for (GuestMemory.ProcessStats process : GuestMemory.readGuestProcessInfo()) {
                if (CpuAffinity.isProcessOverridden(process.name)) continue;
                applyToProcess(process.pid, target);
            }
        }
        catch (Exception e) {
            Log.w(TAG, "Affinity sweep failed: "+e);
        }
    }

    private void applyToProcess(int pid, Set<Integer> cpus) {
        CpuAffinity.setAffinity(pid, cpus);

        String[] tasks = new File("/proc/"+pid+"/task").list();
        if (tasks == null) return;
        for (String task : tasks) {
            try {
                CpuAffinity.setAffinity(Integer.parseInt(task), cpus);
            }
            catch (NumberFormatException ignored) {}
        }
    }
}
