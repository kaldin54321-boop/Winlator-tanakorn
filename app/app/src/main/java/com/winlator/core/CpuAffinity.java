package com.winlator.core;

import java.util.Collection;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * JNI bridge for per-process CPU affinity. The platform hides
 * sched_setaffinity from apps and /proc provides no writable affinity knob,
 * so the CPU performance modes pin guest processes through this class.
 *
 * <p>Also tracks processes whose affinity was set by hand in the Task Manager.
 * Those keep their user-chosen mask: the performance mode never pins them
 * again, no matter which mode is active.
 */
public abstract class CpuAffinity {
    private static final Set<String> processOverrides = ConcurrentHashMap.newKeySet();
    private static boolean loaded;

    private static synchronized boolean ensureLoaded() {
        if (loaded) return true;
        try {
            System.loadLibrary("winlator");
            loaded = true;
        }
        catch (Throwable ignored) {}
        return loaded;
    }

    private static native boolean nativeSetAffinity(int pid, int[] cpus);

    public static boolean setAffinity(int pid, Collection<Integer> cpus) {
        if (cpus == null || cpus.isEmpty() || !ensureLoaded()) return false;

        int[] ids = new int[cpus.size()];
        int index = 0;
        for (int cpu : cpus) ids[index++] = cpu;

        try {
            return nativeSetAffinity(pid, ids);
        }
        catch (Throwable ignored) {
            return false;
        }
    }

    /** Remembers that the user chose the affinity of this executable by hand. */
    public static void markProcessOverride(String processName) {
        String key = normalizeProcessName(processName);
        if (!key.isEmpty()) processOverrides.add(key);
    }

    public static boolean isProcessOverridden(String processName) {
        String key = normalizeProcessName(processName);
        return !key.isEmpty() && processOverrides.contains(key);
    }

    public static void clearProcessOverrides() {
        processOverrides.clear();
    }

    private static String normalizeProcessName(String processName) {
        if (processName == null) return "";
        int index = Math.max(processName.lastIndexOf('/'), processName.lastIndexOf('\\'));
        String name = index >= 0 ? processName.substring(index+1) : processName;
        return name.trim().toLowerCase(Locale.ROOT);
    }
}
