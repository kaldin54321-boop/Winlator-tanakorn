package com.winlator.core;

import android.content.Context;
import android.os.Process;
import android.system.Os;
import android.system.OsConstants;

import androidx.preference.PreferenceManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public abstract class GuestMemory {
    public static final long MB = 1024L * 1024L;

    public static class ProcessStats {
        public int pid;
        public String name = "";
        public long pss = 0;
        public long rss = 0;
    }

    public static long readPhysicalRamBytes() {
        return readMeminfoBytes("MemTotal:");
    }

    public static long readAvailableRamBytes() {
        return readMeminfoBytes("MemAvailable:");
    }

    public static long readSwapTotalBytes() {
        return readMeminfoBytes("SwapTotal:");
    }

    public static long readSwapFreeBytes() {
        return readMeminfoBytes("SwapFree:");
    }

    private static long readMeminfoBytes(String key) {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/meminfo"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith(key)) continue;
                String[] parts = line.trim().split("\\s+");
                if (parts.length >= 2) return Long.parseLong(parts[1]) * 1024L;
            }
        }
        catch (Exception ignored) {}
        return 0;
    }

    /**
     * All Wine/box64 processes of this app: box64, wineserver, wine loaders and
     * every Windows executable. The Android app process itself (the XServer and
     * renderer) is deliberately excluded so the limit only covers the guest.
     */
    public static List<ProcessStats> readGuestProcesses() {
        return scanGuestProcesses(true);
    }

    /**
     * Same process set as {@link #readGuestProcesses()} without the memory
     * stats, for callers that only need pids and names (affinity sweeps).
     */
    public static List<ProcessStats> readGuestProcessInfo() {
        return scanGuestProcesses(false);
    }

    private static List<ProcessStats> scanGuestProcesses(boolean withMemory) {
        File procDir = new File("/proc");
        String[] entries = procDir.list();
        if (entries == null) return Collections.emptyList();

        int myPid = Process.myPid();
        int myUid = Process.myUid();
        ArrayList<ProcessStats> result = new ArrayList<>();

        for (String entry : entries) {
            if (!isNumeric(entry)) continue;
            int pid = Integer.parseInt(entry);
            if (pid == myPid) continue;

            String name = readProcessName(pid);
            if (!isGuestProcessName(name)) continue;
            if (readUid(pid) != myUid) continue;

            ProcessStats stats = new ProcessStats();
            stats.pid = pid;
            stats.name = name;
            if (withMemory) {
                stats.rss = readRssBytes(pid);
                stats.pss = readPssBytes(pid);
            }
            result.add(stats);
        }
        return result;
    }

    public static long getGuestPssBytes() {
        long total = 0;
        for (ProcessStats stats : readGuestProcesses()) total += stats.pss;
        return total;
    }

    public static long getGuestRssBytes() {
        long total = 0;
        for (ProcessStats stats : readGuestProcesses()) total += stats.rss;
        return total;
    }

    public static long getProcessRssBytes(int pid) {
        return readRssBytes(pid);
    }

    public static long getAppRssBytes() {
        return readRssBytes(Process.myPid());
    }

    public static boolean isAdrenoGpu(Context context) {
        String renderer = PreferenceManager.getDefaultSharedPreferences(context).getString("gpu_renderer", "");
        if (renderer.isEmpty()) renderer = GPUHelper.glGetRenderer(context);
        return renderer != null && renderer.toLowerCase(Locale.ROOT).contains("adreno");
    }

    private static boolean isNumeric(String value) {
        if (value.isEmpty()) return false;
        for (int i = 0; i < value.length(); i++) {
            if (!Character.isDigit(value.charAt(i))) return false;
        }
        return true;
    }

    private static boolean isGuestProcessName(String name) {
        if (name.isEmpty()) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.contains("wine") || lower.contains("box64") || lower.endsWith(".exe");
    }

    private static String readProcessName(int pid) {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/"+pid+"/cmdline"))) {
            StringBuilder result = new StringBuilder();
            int chr;
            while ((chr = reader.read()) != -1 && chr != 0) result.append((char)chr);
            if (result.length() > 0) {
                String value = result.toString();
                int slash = value.lastIndexOf('/');
                return slash >= 0 ? value.substring(slash+1) : value;
            }
        }
        catch (Exception ignored) {}
        return "";
    }

    private static int readUid(int pid) {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/"+pid+"/status"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("Uid:")) {
                    String[] parts = line.trim().split("\\s+");
                    if (parts.length >= 2) return Integer.parseInt(parts[1]);
                    break;
                }
            }
        }
        catch (Exception ignored) {}
        return -1;
    }

    private static long readRssBytes(int pid) {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/"+pid+"/statm"))) {
            String line = reader.readLine();
            if (line == null) return 0;
            String[] parts = line.trim().split("\\s+");
            if (parts.length < 2) return 0;
            return Long.parseLong(parts[1]) * Os.sysconf(OsConstants._SC_PAGESIZE);
        }
        catch (Exception ignored) {
            return 0;
        }
    }

    private static long readPssBytes(int pid) {
        long pss = 0;
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/"+pid+"/smaps_rollup"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("Pss:")) continue;
                String[] parts = line.trim().split("\\s+");
                if (parts.length >= 2) pss = Long.parseLong(parts[1]) * 1024L;
                break;
            }
        }
        catch (Exception ignored) {}
        return pss > 0 ? pss : readRssBytes(pid);
    }
}
