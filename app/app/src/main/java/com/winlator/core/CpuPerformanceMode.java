package com.winlator.core;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Device CPU performance modes for a container. Turbo/Normal/Power saving each
 * resolve to a CPU affinity list for the wine server, its helper processes and
 * the game; Manual leaves the affinity to the per-container CPU lists.
 *
 * <p>Cores are clustered by their maximum clock:
 * <ul>
 *   <li>Turbo uses every core (maximum throughput, the hottest and thirstiest).</li>
 *   <li>Normal caps the guest at the fastest {@value #NORMAL_MAX_CORES} cores and
 *       skips a "prime" cluster (one or two cores that clock far above an
 *       already fast second cluster, like the Oryon 4.32 GHz pair) because those
 *       cores burst hot without helping sustained game loads.</li>
 *   <li>Power saving sticks to a few of the slowest cores.</li>
 * </ul>
 * Devices with more than 8 cores, or with a frequency table that cannot be
 * read, fall back to the plain affinity set of the process, so no core is ever
 * silently dropped.
 */
public abstract class CpuPerformanceMode {
    public static final String TURBO = "turbo";
    public static final String NORMAL = "normal";
    public static final String POWER_SAVING = "power_saving";
    public static final String MANUAL = "manual";
    public static final String DEFAULT = NORMAL;

    private static final int NORMAL_MAX_CORES = 6;
    private static final int POWER_SAVING_MAX_CORES = 3;
    private static final int MIN_CORES_PER_MODE = 2;
    private static final int PRIME_MAX_CORES = 2;
    private static final long PRIME_MIN_FREQUENCY_KHZ = 3_000_000;
    private static final long PERFORMANCE_MIN_FREQUENCY_KHZ = 2_500_000;

    private static ArrayList<Cluster> clusters;

    /** Cores sharing one maximum clock, fastest cluster first. */
    public static class Cluster {
        public final ArrayList<Integer> cpuIds;
        public final long maxFrequencyKHz;

        Cluster(long maxFrequencyKHz) {
            this.maxFrequencyKHz = maxFrequencyKHz;
            this.cpuIds = new ArrayList<>();
        }
    }

    public static String normalize(String mode) {
        if (mode == null) return DEFAULT;
        switch (mode) {
            case TURBO:
            case NORMAL:
            case POWER_SAVING:
            case MANUAL:
                return mode;
            default:
                return DEFAULT;
        }
    }

    public static boolean isManual(String mode) {
        return MANUAL.equals(normalize(mode));
    }

    /** CPU ids this process (and therefore the whole guest) is allowed to run on. */
    public static ArrayList<Integer> getAvailableCpuIds() {
        ArrayList<Integer> ids = readAllowedCpuIds();
        if (ids.isEmpty()) {
            int count = Runtime.getRuntime().availableProcessors();
            for (int i = 0; i < count; i++) ids.add(i);
        }
        return ids;
    }

    /** Parses "Cpus_allowed_list" of /proc/self/status, e.g. "0-3,6-7". */
    private static ArrayList<Integer> readAllowedCpuIds() {
        ArrayList<Integer> ids = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/self/status"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("Cpus_allowed_list:")) continue;
                String value = line.substring(line.indexOf(':')+1).trim();
                for (String part : value.split(",")) {
                    part = part.trim();
                    int dash = part.indexOf('-');
                    try {
                        if (dash > 0) {
                            int from = Integer.parseInt(part.substring(0, dash).trim());
                            int to = Integer.parseInt(part.substring(dash+1).trim());
                            for (int cpu = from; cpu <= to; cpu++) ids.add(cpu);
                        }
                        else if (!part.isEmpty()) {
                            ids.add(Integer.parseInt(part));
                        }
                    }
                    catch (NumberFormatException ignored) {}
                }
                break;
            }
        }
        catch (Exception ignored) {}
        return ids;
    }

    public static ArrayList<Integer> resolveCpuIds(String mode) {
        switch (normalize(mode)) {
            case TURBO:
                return getTurboCpuIds(getClusters());
            case POWER_SAVING:
                return getPowerSavingCpuIds(getClusters());
            case NORMAL:
            default:
                return getNormalCpuIds(getClusters());
        }
    }

    public static String getCPUList(String mode) {
        String cpuList = "";
        for (int cpu : resolveCpuIds(mode)) cpuList += (!cpuList.isEmpty() ? "," : "")+cpu;
        return cpuList;
    }

    /**
     * Clusters of online CPUs sorted by maximum clock, fastest first. A core
     * whose clock cannot be read joins the fastest cluster so that neither the
     * battery mode nor the prime-core skip can mistake it for a slow core.
     */
    public static synchronized ArrayList<Cluster> getClusters() {
        if (clusters != null) return clusters;

        ArrayList<Integer> cpuIds = getAvailableCpuIds();
        ArrayList<Integer> unknownFrequency = new ArrayList<>();
        TreeMap<Long, Cluster> byFrequency = new TreeMap<>(Collections.reverseOrder());

        for (int cpu : cpuIds) {
            long maxFrequency = getMaxFrequencyKHz(cpu);
            if (maxFrequency <= 0) {
                unknownFrequency.add(cpu);
                continue;
            }
            Cluster cluster = byFrequency.get(maxFrequency);
            if (cluster == null) {
                cluster = new Cluster(maxFrequency);
                byFrequency.put(maxFrequency, cluster);
            }
            cluster.cpuIds.add(cpu);
        }

        clusters = new ArrayList<>();
        if (byFrequency.isEmpty()) {
            Cluster all = new Cluster(0);
            all.cpuIds.addAll(cpuIds);
            clusters.add(all);
            return clusters;
        }
        for (Map.Entry<Long, Cluster> entry : byFrequency.entrySet()) clusters.add(entry.getValue());

        if (!unknownFrequency.isEmpty()) {
            Cluster fastest = clusters.get(0);
            fastest.cpuIds.addAll(unknownFrequency);
            Collections.sort(fastest.cpuIds);
        }
        for (Cluster cluster : clusters) Collections.sort(cluster.cpuIds);
        return clusters;
    }

    private static ArrayList<Integer> getTurboCpuIds(ArrayList<Cluster> cpuClusters) {
        ArrayList<Integer> result = new ArrayList<>();
        for (Cluster cluster : cpuClusters) result.addAll(cluster.cpuIds);
        return result;
    }

    private static ArrayList<Integer> getNormalCpuIds(ArrayList<Cluster> cpuClusters) {
        ArrayList<Integer> result = new ArrayList<>();
        int start = shouldSkipPrimeCluster(cpuClusters) ? 1 : 0;

        for (int i = start; i < cpuClusters.size(); i++) {
            for (int cpu : cpuClusters.get(i).cpuIds) {
                if (result.size() >= NORMAL_MAX_CORES) break;
                result.add(cpu);
            }
            if (result.size() >= NORMAL_MAX_CORES) break;
        }

        if (result.size() < MIN_CORES_PER_MODE) return getTurboCpuIds(cpuClusters);
        Collections.sort(result);
        return result;
    }

    /**
     * A prime cluster is a tiny cluster that clocks well above an already fast
     * second cluster. Dropping it costs little sustained performance while
     * removing the hottest cores; on SoCs whose second cluster is only
     * efficiency cores (or that have a single cluster) it is kept.
     */
    private static boolean shouldSkipPrimeCluster(ArrayList<Cluster> cpuClusters) {
        if (cpuClusters.size() < 2) return false;

        Cluster prime = cpuClusters.get(0);
        if (prime.cpuIds.size() > PRIME_MAX_CORES) return false;
        if (prime.maxFrequencyKHz < PRIME_MIN_FREQUENCY_KHZ) return false;
        if (cpuClusters.get(1).maxFrequencyKHz < PERFORMANCE_MIN_FREQUENCY_KHZ) return false;

        int remainingCores = 0;
        for (int i = 1; i < cpuClusters.size(); i++) remainingCores += cpuClusters.get(i).cpuIds.size();
        return remainingCores >= 4;
    }

    private static ArrayList<Integer> getPowerSavingCpuIds(ArrayList<Cluster> cpuClusters) {
        Cluster slowest = cpuClusters.get(cpuClusters.size()-1);
        ArrayList<Integer> result = new ArrayList<>(slowest.cpuIds);
        if (result.size() > POWER_SAVING_MAX_CORES) result = new ArrayList<>(result.subList(0, POWER_SAVING_MAX_CORES));

        int index = cpuClusters.size()-2;
        while (result.size() < MIN_CORES_PER_MODE && index >= 0) {
            result.add(cpuClusters.get(index).cpuIds.get(0));
            index--;
        }
        Collections.sort(result);
        return result;
    }

    private static long getMaxFrequencyKHz(int cpu) {
        String base = "/sys/devices/system/cpu/cpu"+cpu+"/cpufreq/";
        long value = FileUtils.readInt(base+"cpuinfo_max_freq");
        if (value <= 0) value = FileUtils.readInt(base+"scaling_max_freq");
        return value;
    }

    public static String describeCpuIds(List<Integer> cpuIds) {
        String description = "";
        for (int cpu : cpuIds) description += (!description.isEmpty() ? "," : "")+"CPU"+cpu;
        return description;
    }
}
